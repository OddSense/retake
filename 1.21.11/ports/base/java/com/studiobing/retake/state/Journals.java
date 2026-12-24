package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import com.studiobing.retake.Saves;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.DimensionDataStorage;

/**
 * The hooks that keep every save's copy-on-write journal up to date. Each one runs on the thread that owns the world
 * being changed (server worlds on the server thread, the drawn world on the render thread), so a journal is only ever
 * touched by one thread.
 *
 * <p>Dozens of saves can be recording at once, and most of them miss the same thing. So whatever has to be copied is
 * copied once and handed to all of them. That's fine because nobody ever changes a copy: a rewind makes its own from it.
 */
public final class Journals {
    /** Set while a rewind is writing blocks back, so its own writes still get journaled for the other saves. */
    static @Nullable Save restoring;

    private static @Nullable WorldJournal journal(Save save, Level world) {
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
    public static void beforeBlockChange(LevelChunk chunk, BlockPos pos, BlockState after) {
        Level world = chunk.getLevel();
        if (world instanceof ServerLevel sw) StoredSaves.beforeChange(sw, chunk);
        if (Saves.active.isEmpty()) return;
        int index = chunk.getSectionIndex(pos.getY());
        LevelChunkSection[] all = chunk.getSections();
        if (index < 0 || index >= all.length) return;
        // Asked for first: a save that comes in between only means looking once more.
        int now = saves.get();
        boolean copied = ((Copied) all[index]).retake$copiedFor() == now;
        // Most blocks have nothing to them but what they are.
        boolean more = after.hasBlockEntity() || chunk.getBlockEntities().containsKey(pos)
                || all[index].getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15).hasBlockEntity();
        if (copied && !more) return;
        LevelChunkSection section = null;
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
    public static void onServerChunkWritten(ServerLevel world, ChunkPos pos) {
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj != null) wj.writtenSince.add(pos.toLong());
        }
    }

    /** Before a block entity's data, presence or ticker changes. */
    public static void beforeBlockEntityChange(Level world, BlockPos pos) {
        if (Saves.active.isEmpty() || world == null) return;
        LevelChunk chunk = loadedChunk(world, pos);
        if (chunk == null) return;
        Object blockEntity = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null) continue;
            if (wj.client && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            blockEntity = copyBlockEntity(wj, chunk, pos, blockEntity);
        }
    }

    /** The client is about to overwrite a whole chunk it already had with fresh data from the server. */
    public static void beforeChunkReload(LevelChunk chunk) {
        if (Saves.active.isEmpty()) return;
        LevelChunkSection[] sections = new LevelChunkSection[chunk.getSections().length];
        BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
        Object[] blockEntities = new Object[positions.length];
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getLevel());
            if (wj == null || !wj.client || wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            for (int i = 0; i < sections.length; i++) sections[i] = copySection(wj, chunk, i, sections[i]);
            copyBlockEntities(wj, chunk, positions, blockEntities);
        }
    }

    /** The client is about to drop a chunk. Keep what's needed to put it back: its light and block entities. */
    public static void beforeClientChunkDrop(LevelChunk chunk) {
        if (Saves.active.isEmpty()) return;
        BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
        Object[] blockEntities = new Object[positions.length];
        WorldJournal.Unloaded light = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getLevel());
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
    public static void onServerChunkLoaded(LevelChunk chunk) {
        if (Saves.active.isEmpty() || !(chunk.getLevel() instanceof ServerLevel)) return;
        long key = chunk.getPos().toLong();
        BlockPos[] positions = chunk.getBlockEntities().keySet().toArray(BlockPos[]::new);
        Object[] blockEntities = new Object[positions.length];
        WorldJournal.Ticks ticks = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getLevel());
            if (wj == null || wj.loadedAtSave.contains(key) || !wj.loadedSince.add(key)) continue;
            if (ticks == null) ticks = ServerState.captureTicks(chunk);
            wj.ticks.put(key, ticks);
            wj.inhabited.put(key, chunk.getInhabitedTime());
            copyBlockEntities(wj, chunk, positions, blockEntities);
        }
    }

    /** Saved data was read for the first time ({@code state}), or is about to be made ({@code null}). */
    public static void onStateRead(DimensionDataStorage manager, SavedDataType<?> type, @Nullable SavedData state) {
        Object copy = state == null ? WorldJournal.NONE : null;
        for (Save save : Saves.active) {
            for (WorldJournal wj : save.journals.values()) {
                if (!(wj.world instanceof ServerLevel sw) || sw.getDataStorage() != manager) continue;
                if (wj.statesAtSave.containsKey(type) || wj.statesSince.containsKey(type)) continue;
                if (copy == null) copy = new Copier.Capture().root(state);
                wj.statesSince.put(type, copy);
            }
        }
    }

    /** The beds and workstations of a chunk were read. They sat there untouched since before the save. */
    public static void onPlacesRead(PoiManager storage, ChunkPos pos) {
        if (!(Access.worldOf(storage) instanceof ServerLevel world)) return;
        Map<BlockPos, Integer> taken = null;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null || !wj.placesKnown.add(pos.toLong())) continue;
            if (taken == null) Access.placesTaken(storage, pos, world, taken = new HashMap<>());
            wj.placesTaken.putAll(taken);
        }
    }

    /** The entities of a chunk are about to be read, so a rewind has to bring that chunk back too. */
    public static void onEntitiesReading(PersistentEntitySectionManager<?> manager, long chunk) {
        for (Save save : Saves.active) {
            for (WorldJournal wj : save.journals.values()) {
                if (Access.isManagerOf(manager, wj.world)) wj.entitiesReadSince.add(chunk);
            }
        }
    }

    /** An entity came to be: a mob spawned, an item dropped, or something arrived from another dimension. */
    public static void onServerEntityMade(Entity entity) {
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, entity.level());
            if (wj == null || wj.client || wj.entities.containsKey(entity.getUUID())) continue;
            wj.madeSince.add(entity.getUUID());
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
            WorldJournal wj = journal(save, entity.level());
            if (wj == null || wj.client || wj.entities.containsKey(entity.getUUID())) continue;
            wj.entitiesReadSince.add(entity.chunkPosition().toLong());
            // Dying does this: what you dropped is written to disk once you respawn far away, and read again later.
            if (wj.madeSince.contains(entity.getUUID())) continue;
            if (record == null) record = new WorldJournal.EntityRecord(entity, entity.getUUID(), new Copier.Capture().root(entity), null);
            wj.entities.put(entity.getUUID(), record);
        }
    }

    // ---------------------------------------------------------------- copying

    /**
     * @param made the copy an earlier save got of the same thing just now, if there was one
     * @return the one to hand to the next save
     */
    static @Nullable LevelChunkSection copySection(WorldJournal wj, LevelChunk chunk, int index, @Nullable LevelChunkSection made) {
        LevelChunkSection[] live = chunk.getSections();
        if (index < 0 || index >= live.length) return null;
        long key = chunk.getPos().toLong();
        LevelChunkSection[] saved = wj.sections.get(key);
        if (saved == null) {
            saved = new LevelChunkSection[live.length];
            wj.sections.put(key, saved);
        }
        if (saved[index] != null) return made;
        return saved[index] = made != null ? made : live[index].copy();
    }

    /** Every block entity in these chunks, for a brand new journal. Returns the copies. */
    static List<Copier.Node> copyBlockEntities(WorldJournal wj, List<LevelChunk> chunks) {
        List<BlockPos> positions = new ArrayList<>();
        List<BlockEntity> found = new ArrayList<>();
        for (LevelChunk chunk : chunks) {
            for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
                if (e.getValue().isRemoved()) {
                    wj.blockEntities.put(e.getKey().immutable(), WorldJournal.NONE);
                } else {
                    positions.add(e.getKey().immutable());
                    found.add(e.getValue());
                }
            }
        }
        Copier.Node[] nodes = Together.capture(found, true);
        for (int i = 0; i < nodes.length; i++) wj.blockEntities.put(positions.get(i), new WorldJournal.BeRecord(found.get(i), nodes[i]));
        return List.of(nodes);
    }

    /** The ones of a chunk. {@code made} keeps the copies from one save to the next. */
    private static void copyBlockEntities(WorldJournal wj, LevelChunk chunk, BlockPos[] positions, Object[] made) {
        for (int i = 0; i < positions.length; i++) made[i] = copyBlockEntity(wj, chunk, positions[i], made[i]);
    }

    /** Goes like {@link #copySection}. */
    static @Nullable Object copyBlockEntity(WorldJournal wj, LevelChunk chunk, BlockPos pos, @Nullable Object made) {
        if (wj.blockEntities.containsKey(pos)) return made;
        if (made == null) {
            BlockEntity be = chunk.getBlockEntities().get(pos);
            if (be == null && !wj.client) be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
            made = be == null || be.isRemoved() ? WorldJournal.NONE : new WorldJournal.BeRecord(be, new Copier.Capture().root(be));
        }
        wj.blockEntities.put(pos.immutable(), made);
        return made;
    }

    static WorldJournal.Unloaded captureLight(LevelChunk chunk) {
        LevelLightEngine light = chunk.getLevel().getLightEngine();
        int bottom = light.getMinLightSection();
        int height = light.getMaxLightSection() - bottom;
        DataLayer[] block = new DataLayer[height];
        DataLayer[] sky = new DataLayer[height];
        ChunkPos pos = chunk.getPos();
        for (int i = 0; i < height; i++) {
            SectionPos sp = SectionPos.of(pos, bottom + i);
            DataLayer b = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(sp);
            DataLayer s = light.getLayerListener(LightLayer.SKY).getDataLayerData(sp);
            block[i] = b == null ? null : b.copy();
            sky[i] = s == null ? null : s.copy();
        }
        return new WorldJournal.Unloaded(block, sky, java.util.List.of());
    }

    static @Nullable LevelChunk loadedChunk(Level world, BlockPos pos) {
        if (world instanceof ServerLevel sw) {
            return sw.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        }
        return world.getChunkSource().getChunk(pos.getX() >> 4, pos.getZ() >> 4, false);
    }

    private Journals() {
    }
}
