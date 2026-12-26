package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import com.studiobing.retake.Saves;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.fluid.Fluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.LightType;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateManager;
import net.minecraft.world.PersistentStateType;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkNibbleArray;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.chunk.light.LightingProvider;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.tick.OrderedTick;
import net.minecraft.world.tick.Tick;
import net.minecraft.world.tick.TickPriority;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * The hooks that keep every save's copy-on-write journal up to date. Each one runs on the thread that owns the world
 * being changed (server worlds on the server thread, the drawn world on the render thread), so a journal is only ever
 * touched by one thread.
 *
 * <p>Dozens of saves can be recording at once, and most of them miss the same thing. So whatever has to be copied is
 * copied once and handed to all of them. That's fine because a rewind makes its own from it, and the only thing that ever
 * changes a copy is meant for all of them (see {@link #finish}).
 */
public final class Journals {
    /** Set while a rewind is writing blocks back, so its own writes still get journaled for the other saves. */
    static @Nullable Save restoring;

    private static @Nullable WorldJournal journal(Save save, World world) {
        return save.journals.get(world);
    }

    /** A chunk section that knows which saves have a copy of it. */
    public interface Copied {
        /** What {@link #saves} was when they all got one. */
        int retake$copiedFor();

        void retake$copiedFor(int saves);
    }

    /** Goes up whenever there's another save that needs copies, on either side. */
    private static final AtomicInteger saves = new AtomicInteger();

    /** A save's journals just started recording. */
    public static void started() {
        saves.incrementAndGet();
    }

    /** Before any block in a chunk changes, to {@code after}. */
    public static void beforeBlockChange(WorldChunk chunk, BlockPos pos, BlockState after) {
        World world = chunk.getWorld();
        if (world instanceof ServerWorld sw) StoredSaves.beforeChange(sw, chunk);
        if (Saves.active.isEmpty()) return;
        int index = chunk.getSectionIndex(pos.getY());
        ChunkSection[] all = chunk.getSectionArray();
        if (index < 0 || index >= all.length) return;
        if (finishing != null && world instanceof ServerWorld) {
            whileFinishing(chunk, pos, after, index);
            return;
        }
        // Asked for first: a save that comes in between only means looking once more.
        int now = saves.get();
        boolean copied = ((Copied) all[index]).retake$copiedFor() == now;
        // Most blocks have nothing to them but what they are.
        boolean more = after.hasBlockEntity() || chunk.getBlockEntities().containsKey(pos)
                || all[index].getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15).hasBlockEntity();
        if (copied && !more) return;
        ChunkSection section = null;
        Object blockEntity = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null) continue;
            if (wj.client && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            section = copySection(wj, chunk, index, section);
            if (more) blockEntity = copyBlockEntity(wj, chunk, pos, blockEntity);
        }
        ((Copied) all[index]).retake$copiedFor(now);
    }

    /** The game just wrote a chunk to the world's files. */
    public static void onServerChunkWritten(ServerWorld world, ChunkPos pos) {
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj != null) wj.writtenSince.add(pos.toLong());
        }
    }

    /** Before a block entity's data, presence or ticker changes. */
    public static void beforeBlockEntityChange(World world, BlockPos pos) {
        if (Saves.active.isEmpty() || world == null) return;
        if (reading && world instanceof ServerWorld) return;
        WorldChunk chunk = loadedChunk(world, pos);
        // While a chunk is finished, everything about it was settled when the block there changed.
        if (chunk == null || chunk == finishing) return;
        Object blockEntity = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null) continue;
            if (wj.client && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            blockEntity = copyBlockEntity(wj, chunk, pos, blockEntity);
        }
    }

    /** Before a command changes what grows somewhere in a chunk, and what color it has. */
    public static void beforeBiomeChange(WorldChunk chunk) {
        World world = chunk.getWorld();
        if (world instanceof ServerWorld sw) StoredSaves.beforeChange(sw, chunk);
        ChunkSection[] sections = new ChunkSection[chunk.getSectionArray().length];
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null || wj.client && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            for (int i = 0; i < sections.length; i++) sections[i] = copySection(wj, chunk, i, sections[i]);
        }
    }

    /** The client is about to overwrite a whole chunk it already had with fresh data from the server. */
    public static void beforeChunkReload(WorldChunk chunk) {
        if (Saves.active.isEmpty()) return;
        ChunkSection[] sections = new ChunkSection[chunk.getSectionArray().length];
        BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
        Object[] blockEntities = new Object[positions.length];
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getWorld());
            if (wj == null || !wj.client || wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            for (int i = 0; i < sections.length; i++) sections[i] = copySection(wj, chunk, i, sections[i]);
            copyBlockEntities(wj, chunk, positions, blockEntities);
        }
    }

    /** The client is about to drop a chunk. Keep what's needed to put it back: its light and block entities. */
    public static void beforeClientChunkDrop(WorldChunk chunk) {
        if (Saves.active.isEmpty()) return;
        BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
        Object[] blockEntities = new Object[positions.length];
        WorldJournal.Unloaded light = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getWorld());
            if (wj == null || !wj.client) continue;
            if (wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk || wj.unloaded.containsKey(chunk)) continue;
            copyBlockEntities(wj, chunk, positions, blockEntities);
            if (light == null) light = captureLight(chunk);
            wj.unloaded.put(chunk, light);
        }
    }

    /**
     * A server chunk finished loading. If it wasn't loaded at the save, it has sat untouched on disk since before the
     * save, so its scheduled ticks and block entities are remembered as they are now.
     */
    public static void onServerChunkLoaded(WorldChunk chunk) {
        if (Saves.active.isEmpty() || !(chunk.getWorld() instanceof ServerWorld)) return;
        long key = chunk.getPos().toLong();
        BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
        Object[] blockEntities = new Object[positions.length];
        WorldJournal.Ticks ticks = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getWorld());
            if (wj == null || wj.loadedAtSave.contains(key) || !wj.loadedSince.add(key)) continue;
            if (ticks == null) ticks = ServerState.captureTicks(chunk);
            wj.ticks.put(key, ticks);
            wj.inhabited.put(key, chunk.getInhabitedTime());
            copyBlockEntities(wj, chunk, positions, blockEntities);
        }
    }

    /** The chunk that's being finished, and whether a block entity is being read. Server thread. */
    private static @Nullable WorldChunk finishing;
    private static boolean reading;
    /** What starts to happen while it's finished, by chunk. */
    private static final Long2ObjectMap<Begun> begun = new Long2ObjectOpenHashMap<>();

    private static final class Begun {
        final List<Tick<Block>> blocks = new ArrayList<>();
        final List<Tick<Fluid>> fluids = new ArrayList<>();
    }

    private static Begun begun(BlockPos pos) {
        return begun.computeIfAbsent(ChunkPos.toLong(pos), k -> new Begun());
    }

    /**
     * The game loads a chunk and only finishes it once it comes to life: water in caves starts to flow, fences connect, and
     * chests that were still written down become real. It does that once, before anyone gets to see the chunk. So for every
     * save the chunk has always been like that. If a rewind undid it, nothing would ever do it again.
     */
    public static void finish(WorldChunk chunk, Runnable finish) {
        // One that was still on its way when a save was made is in neither of its lists.
        onServerChunkLoaded(chunk);
        WorldChunk before = finishing;
        finishing = chunk;
        try {
            finish.run();
        } finally {
            finishing = before;
        }
        if (!Saves.active.isEmpty()) {
            BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
            Object[] blockEntities = new Object[positions.length];
            for (Save save : Saves.active) {
                WorldJournal wj = journal(save, chunk.getWorld());
                if (wj == null) continue;
                copyBlockEntities(wj, chunk, positions, blockEntities);
                for (Long2ObjectMap.Entry<Begun> more : begun.long2ObjectEntrySet()) {
                    long at = more.getLongKey();
                    WorldJournal.Ticks then = wj.ticks.get(at);
                    // What it did to a chunk that was there at the save is undone, so nothing is about to happen in there either.
                    if (then == null || at != chunk.getPos().toLong() && wj.loadedAtSave.contains(at)) continue;
                    wj.ticks.put(at, then.and(more.getValue().blocks, more.getValue().fluids));
                }
            }
        }
        begun.clear();
    }

    /** Something is about to happen to a block a bit later. */
    public static void onScheduled(OrderedTick<?> tick) {
        WorldChunk chunk = finishing;
        if (chunk == null || !chunk.getWorld().getServer().isOnThread()) return;
        // Counted from the save, like everything else that waits for the chunk.
        int delay = (int) (tick.triggerTick() - chunk.getWorld().getTime());
        if (tick.type() instanceof Block block) begun(tick.pos()).blocks.add(new Tick<>(block, tick.pos(), delay, tick.priority()));
        else if (tick.type() instanceof Fluid fluid) begun(tick.pos()).fluids.add(new Tick<>(fluid, tick.pos(), delay, tick.priority()));
    }

    /** A block changes because a chunk is being finished. Water can flow out of it, into one that was already there at a save. */
    private static void whileFinishing(WorldChunk chunk, BlockPos pos, BlockState after, int index) {
        int x = pos.getX() & 15, y = pos.getY() & 15, z = pos.getZ() & 15;
        BlockState before = chunk.getSectionArray()[index].getBlockState(x, y, z);
        BlockEntity live = chunk.getBlockEntities().get(pos);
        boolean more = after.hasBlockEntity() || live != null || before.hasBlockEntity();
        long key = chunk.getPos().toLong();
        ChunkSection section = null;
        Object blockEntity = null;
        List<ChunkSection> along = new ArrayList<>(), apart = new ArrayList<>();
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getWorld());
            if (wj == null) continue;
            ChunkSection[] saved = wj.sections.get(key);
            ChunkSection copy = saved == null ? null : saved[index];
            Object there = wj.blockEntities.get(pos);
            boolean unseen = chunk == finishing || !more && !wj.loadedAtSave.contains(key);
            boolean same = (copy == null || copy.getBlockState(x, y, z) == before)
                    && (there == null || (there instanceof WorldJournal.BeRecord r ? r.be() == live : live == null));
            if (unseen && same) {
                // It has always been that way, so an older copy gets it too. Several saves may have the same one.
                if (copy != null) along.add(copy);
                wj.blockEntities.remove(pos);
            } else {
                section = copySection(wj, chunk, index, section);
                if (more) blockEntity = copyBlockEntity(wj, chunk, pos, blockEntity);
                if (copy != null) apart.add(copy);
            }
        }
        for (ChunkSection copy : along) if (!apart.contains(copy)) copy.setBlockState(x, y, z, after);
        if (chunk == finishing || after.getFluidState().isEmpty()) return;
        // A rewind takes that water out of the other chunk again, so it has to flow there once more.
        for (Direction side : Direction.values()) {
            BlockPos from = pos.offset(side);
            if (ChunkPos.toLong(from) != finishing.getPos().toLong()) continue;
            FluidState fluid = finishing.getFluidState(from);
            if (!fluid.isEmpty()) begun(from).fluids.add(new Tick<>(fluid.getFluid(), from, 1, TickPriority.NORMAL));
        }
    }

    /** The game keeps some block entities written down until somebody asks for them. One of those was there all along. */
    public static @Nullable BlockEntity read(WorldChunk chunk, BlockPos pos, Supplier<BlockEntity> read) {
        if (!(chunk.getWorld() instanceof ServerWorld)) return read.get();
        boolean before = reading;
        BlockEntity be;
        reading = true;
        try {
            be = read.get();
        } finally {
            reading = before;
        }
        if (be == null || chunk.getBlockEntities().get(pos) != be) return be;
        Object made = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getWorld());
            if (wj != null) made = copyBlockEntity(wj, chunk, pos, made);
        }
        return be;
    }

    /** Saved data was read for the first time ({@code state}), or is about to be made ({@code null}). */
    public static void onStateRead(PersistentStateManager manager, PersistentStateType<?> type, @Nullable PersistentState state) {
        Object copy = state == null ? WorldJournal.NONE : null;
        for (Save save : Saves.active) {
            for (WorldJournal wj : save.journals.values()) {
                if (!(wj.world instanceof ServerWorld sw) || sw.getPersistentStateManager() != manager) continue;
                if (wj.statesAtSave.containsKey(type) || wj.statesSince.containsKey(type)) continue;
                if (copy == null) copy = new Copier.Capture().root(state);
                wj.statesSince.put(type, copy);
            }
        }
    }

    /** The beds and workstations of a chunk were read. They sat there untouched since before the save. */
    public static void onPlacesRead(PointOfInterestStorage storage, ChunkPos pos) {
        if (!(WorldAccess.worldOf(storage) instanceof ServerWorld world)) return;
        Map<BlockPos, Integer> taken = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null || !wj.placesKnown.add(pos.toLong())) continue;
            if (taken == null) WorldAccess.placesTaken(storage, pos, world, taken = new HashMap<>());
            wj.placesTaken.putAll(taken);
        }
    }

    /** The entities of a chunk are about to be read, so a rewind has to bring that chunk back too. */
    public static void onEntitiesReading(ServerEntityManager<?> manager, long chunk) {
        for (Save save : Saves.active) {
            for (WorldJournal wj : save.journals.values()) {
                if (WorldAccess.isManagerOf(manager, wj.world)) wj.entitiesReadSince.add(chunk);
            }
        }
    }

    /** An entity came to be: a mob spawned, an item dropped, or something arrived from another dimension. */
    public static void onServerEntityMade(Entity entity) {
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, entity.getEntityWorld());
            if (wj == null || wj.client || wj.entities.containsKey(entity.getUuid())) continue;
            wj.madeSince.add(entity.getUuid());
        }
    }

    /**
     * An entity was read from disk, or came with newly made land. If it wasn't made after the save, it hasn't been
     * touched since, so this is how it has to be after a rewind.
     */
    public static void onServerEntityRead(Entity entity) {
        if (Saves.active.isEmpty()) return;
        WorldJournal.EntityRecord record = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, entity.getEntityWorld());
            if (wj == null || wj.client || wj.entities.containsKey(entity.getUuid())) continue;
            wj.entitiesReadSince.add(entity.getChunkPos().toLong());
            // Dying does this: what you dropped is written to disk once you respawn far away, and read again later.
            if (wj.madeSince.contains(entity.getUuid())) continue;
            if (record == null) record = new WorldJournal.EntityRecord(entity, entity.getUuid(), new Copier.Capture().root(entity), null);
            wj.entities.put(entity.getUuid(), record);
        }
    }

    // ---------------------------------------------------------------- copying

    /**
     * @param made the copy an earlier save got of the same thing just now, if there was one
     * @return the one to hand to the next save
     */
    static @Nullable ChunkSection copySection(WorldJournal wj, WorldChunk chunk, int index, @Nullable ChunkSection made) {
        ChunkSection[] live = chunk.getSectionArray();
        if (index < 0 || index >= live.length) return null;
        long key = chunk.getPos().toLong();
        ChunkSection[] saved = wj.sections.get(key);
        if (saved == null) {
            saved = new ChunkSection[live.length];
            wj.sections.put(key, saved);
        }
        if (saved[index] != null) return made;
        return saved[index] = made != null ? made : live[index].copy();
    }

    /** Every block entity in these chunks, for a brand new journal. Returns the copies. */
    static List<Copier.Node> copyBlockEntities(WorldJournal wj, List<WorldChunk> chunks) {
        List<BlockPos> positions = new ArrayList<>();
        List<BlockEntity> found = new ArrayList<>();
        for (WorldChunk chunk : chunks) {
            for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
                if (e.getValue().isRemoved()) {
                    wj.blockEntities.put(e.getKey().toImmutable(), WorldJournal.NONE);
                } else {
                    positions.add(e.getKey().toImmutable());
                    found.add(e.getValue());
                }
            }
        }
        Copier.Node[] nodes = Together.capture(found, true);
        for (int i = 0; i < nodes.length; i++) wj.blockEntities.put(positions.get(i), new WorldJournal.BeRecord(found.get(i), nodes[i]));
        return List.of(nodes);
    }

    /** The ones of a chunk. {@code made} keeps the copies from one save to the next. */
    private static void copyBlockEntities(WorldJournal wj, WorldChunk chunk, BlockPos[] positions, Object[] made) {
        for (int i = 0; i < positions.length; i++) made[i] = copyBlockEntity(wj, chunk, positions[i], made[i]);
    }

    /** Goes like {@link #copySection}. */
    static @Nullable Object copyBlockEntity(WorldJournal wj, WorldChunk chunk, BlockPos pos, @Nullable Object made) {
        if (wj.blockEntities.containsKey(pos)) return made;
        if (made == null) {
            BlockEntity be = chunk.getBlockEntities().get(pos);
            if (be == null && !wj.client) be = chunk.getBlockEntity(pos, WorldChunk.CreationType.CHECK);
            made = be == null || be.isRemoved() ? WorldJournal.NONE : new WorldJournal.BeRecord(be, new Copier.Capture().root(be));
        }
        wj.blockEntities.put(pos.toImmutable(), made);
        return made;
    }

    static WorldJournal.Unloaded captureLight(WorldChunk chunk) {
        LightingProvider light = chunk.getWorld().getLightingProvider();
        int bottom = light.getBottomY();
        int height = light.getTopY() - bottom;
        ChunkNibbleArray[] block = new ChunkNibbleArray[height];
        ChunkNibbleArray[] sky = new ChunkNibbleArray[height];
        ChunkPos pos = chunk.getPos();
        for (int i = 0; i < height; i++) {
            ChunkSectionPos sp = ChunkSectionPos.from(pos, bottom + i);
            ChunkNibbleArray b = light.get(LightType.BLOCK).getLightSection(sp);
            ChunkNibbleArray s = light.get(LightType.SKY).getLightSection(sp);
            block[i] = b == null ? null : b.copy();
            sky[i] = s == null ? null : s.copy();
        }
        return new WorldJournal.Unloaded(block, sky, java.util.List.of());
    }

    static @Nullable WorldChunk loadedChunk(World world, BlockPos pos) {
        if (world instanceof ServerWorld sw) {
            return sw.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4);
        }
        return world.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4, false);
    }

    private Journals() {
    }
}
