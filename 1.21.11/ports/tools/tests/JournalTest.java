package com.studiobing.retake.state;

import com.studiobing.retake.*;
import com.studiobing.retake.copy.Copier;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Real chunks in a world with nothing else in it. Blocks and block entities change at random, dozens of saves write down
 * what they'd miss and share the copies, and a rewind to any of them has to give exactly what a full picture of it says.
 */
public class JournalTest {
    static final sun.misc.Unsafe U; static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    public static int wrong;
    static void check(boolean right, String what) { if (!right && wrong++ < 20) System.out.println("WRONG " + what); }
    static void set(Object o, String name, Object v) throws Exception {
        for (Class<?> c = o.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (f.getName().equals(name) && !Modifier.isStatic(f.getModifiers())) {
            if (v instanceof Boolean b) U.putBoolean(o, U.objectFieldOffset(f), b); else U.putObject(o, U.objectFieldOffset(f), v); return;
        }
        throw new NoSuchFieldException(o.getClass() + "." + name);
    }
    static final int TALL = 3;
    static ServerLevel world; static final List<LevelChunk> chunks = new ArrayList<>(); static final BlockState[] KINDS = {Blocks.STONE.defaultBlockState(), Blocks.DIRT.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.COMPARATOR.defaultBlockState()};

    static void build() throws Exception {
        world = (ServerLevel) U.allocateInstance(ServerLevel.class); ServerChunkCache cache = (ServerChunkCache) U.allocateInstance(ServerChunkCache.class); set(world, "chunkSource", cache);
        for (Field f : ServerLevel.class.getDeclaredFields()) if (f.getType().getSimpleName().equals("LevelDebugSynchronizers")) { Object d = U.allocateInstance(f.getType()); for (Field g : f.getType().getDeclaredFields()) if (Map.class.isAssignableFrom(g.getType()) && !Modifier.isStatic(g.getModifiers())) U.putObject(d, U.objectFieldOffset(g), g.getType() == Map.class ? new HashMap<>() : U.allocateInstance(g.getType())); U.putObject(world, U.objectFieldOffset(f), d); }
        long[] at = new long[4]; ChunkAccess[] last = new ChunkAccess[4]; ChunkStatus[] full = new ChunkStatus[4]; Arrays.fill(full, ChunkStatus.FULL);
        for (int i = 0; i < 3; i++) GROWS.add(Holder.Reference.createStandAlone(new HolderOwner<>() { }, net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace("b" + i)))); Holder<Biome> plains = GROWS.get(0); IdMap<Holder<Biome>> one = new IdMapper<>(); GROWS.forEach(((IdMapper<Holder<Biome>>) one)::add);
        Strategy<BlockState> blocks = Strategy.createForBlockStates(net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY); Strategy<Holder<Biome>> biomes = kinds = Strategy.createForBiomes(one);
        for (int i = 0; i < 4; i++) {
            LevelChunk c = (LevelChunk) U.allocateInstance(LevelChunk.class); ChunkPos pos = new ChunkPos(i % 2, i / 2); set(c, "level", world); set(c, "chunkPos", pos); set(c, "loaded", true); set(c, "unsaved", true);
            set(c, "blockEntities", new it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap<>()); set(c, "pendingBlockEntities", new HashMap<>()); set(c, "tickersInLevel", new HashMap<>()); set(c, "levelHeightAccessor", LevelHeightAccessor.create(0, TALL * 16)); set(c, "heightmaps", new HashMap<>());
            LevelChunkSection[] s = new LevelChunkSection[TALL]; for (int k = 0; k < TALL; k++) { s[k] = new LevelChunkSection(new PalettedContainer<>(KINDS[0], blocks), new PalettedContainer<>(plains, biomes)); } set(c, "sections", s);
            chunks.add(c); at[i] = pos.pack(); last[i] = c;
        }
        set(cache, "lastChunkPos", at); set(cache, "lastChunk", last); set(cache, "lastChunkStatus", full); set(cache, "mainThread", Thread.currentThread());
        check(Journals.loadedChunk(world, new BlockPos(17, 5, 3)) == chunks.get(1), "finds its chunks");
    }

    static final List<Holder<Biome>> GROWS = new ArrayList<>(); static Strategy<Holder<Biome>> kinds; static int regrown;
    /** What /fillbiome does to one chunk. */
    static void grow(LevelChunk c, Random r) throws Exception {
        Journals.beforeBiomeChange(c); regrown++; int part = r.nextInt(TALL); Holder<Biome> to = GROWS.get(r.nextInt(GROWS.size()));
        for (int k = 0; k < TALL; k++) {
            LevelChunkSection s = c.getSections()[k]; PalettedContainer<Holder<Biome>> fresh = new PalettedContainer<>(GROWS.get(0), kinds);
            for (int i = 0; i < 64; i++) fresh.getAndSetUnchecked(i & 3, i >> 4, i >> 2 & 3, k == part && r.nextInt(3) > 0 ? to : s.getBiomes().get(i & 3, i >> 4, i >> 2 & 3));
            set(s, "biomes", fresh);
        }
    }
    static Object[] grown() { Object[] all = new Object[4 * TALL * 64]; int n = 0; for (LevelChunk c : chunks) for (LevelChunkSection s : c.getSections()) for (int i = 0; i < 64; i++) all[n++] = s.getBiomes().get(i & 3, i >> 4, i >> 2 & 3); return all; }

    static BlockPos somewhere(Random r) { return new BlockPos(r.nextInt(32), r.nextInt(TALL * 16), r.nextInt(32)); }
    static LevelChunk at(BlockPos p) { return chunks.get((p.getX() >> 4) + (p.getZ() >> 4) * 2); }
    static BlockState block(BlockPos p) { return at(p).getSections()[p.getY() >> 4].getBlockState(p.getX() & 15, p.getY() & 15, p.getZ() & 15); }

    /** What LevelChunk.setBlockState does, without light, neighbors and players. */
    static void place(BlockPos p, BlockState to) {
        LevelChunk c = at(p); BlockState from = block(p); if (from == to) return;
        Journals.beforeBlockChange(c, p, to); c.getSections()[p.getY() >> 4].setBlockState(p.getX() & 15, p.getY() & 15, p.getZ() & 15, to);
        if (from.hasBlockEntity()) c.removeBlockEntity(p);
        if (to.hasBlockEntity()) c.addAndRegisterBlockEntity(new ComparatorBlockEntity(p, to));
    }

    /** One save, and everything as it was then. */
    record Moment(Save save, BlockState[] blocks, Map<BlockPos, BlockEntity> entities, Map<BlockPos, Integer> signals, Object[] grown) { }
    static BlockState[] picture() { BlockState[] all = new BlockState[4 * TALL * 4096]; int n = 0; for (LevelChunk c : chunks) for (LevelChunkSection s : c.getSections()) for (int i = 0; i < 4096; i++) all[n++] = s.getBlockState(i & 15, i >> 8, i >> 4 & 15); return all; }
    static Map<BlockPos, BlockEntity> entities() { Map<BlockPos, BlockEntity> all = new HashMap<>(); for (LevelChunk c : chunks) all.putAll(c.getBlockEntities()); return all; }
    static int made; static Copier.Thrift thrift = new Copier.Thrift();
    static Moment save() {
        Save save = new Save(++made); WorldJournal wj = new WorldJournal(world, false); for (LevelChunk c : chunks) wj.loadedAtSave.add(c.getPos().pack());
        thrift.next(Journals.copyBlockEntities(wj, chunks)); save.journals.put(world, wj); Saves.active.add(save); Journals.started();
        Map<BlockPos, BlockEntity> be = entities(); Map<BlockPos, Integer> signals = new HashMap<>(); be.forEach((p, e) -> signals.put(p, ((ComparatorBlockEntity) e).getOutputSignal()));
        return new Moment(save, picture(), be, signals, grown());
    }
    static final Field CHANGED; static { try { CHANGED = com.studiobing.retake.state.Blocks.class.getDeclaredField("changed"); CHANGED.setAccessible(true); } catch (Exception e) { throw new RuntimeException(e); } }
    static void rewind(Moment to) throws Exception {
        WorldJournal wj = to.save.journals.get(world); Journals.restoring = to.save; Copier.Restore restore = new Copier.Restore();
        for (var e : wj.sections.long2ObjectEntrySet()) { LevelChunk c = world.getChunkSource().getChunkNow(ChunkPos.getX(e.getLongKey()), ChunkPos.getZ(e.getLongKey())); for (int i = 0; i < TALL; i++) if (e.getValue()[i] != null) com.studiobing.retake.state.Blocks.writeSection(c, i, e.getValue()[i], false); }
        for (var e : new ArrayList<>(wj.blockEntities.entrySet())) com.studiobing.retake.state.Blocks.restoreBlockEntity(at(e.getKey()), e.getKey(), e.getValue(), restore);
        Journals.restoring = null; ((List<?>) CHANGED.get(null)).clear();
        BlockState[] is = picture(); int off = 0; for (int i = 0; i < is.length; i++) if (is[i] != to.blocks[i]) off++; check(off == 0, off + " blocks wrong back at save " + to.save.number);
        check(Arrays.equals(grown(), to.grown), "other biomes back at save " + to.save.number);
        Map<BlockPos, BlockEntity> be = entities(); check(be.keySet().equals(to.entities.keySet()), "block entities: " + be.size() + " instead of " + to.entities.size());
        for (var e : to.entities.entrySet()) { BlockEntity b = be.get(e.getKey()); check(b == e.getValue() && !b.isRemoved() && ((ComparatorBlockEntity) b).getOutputSignal() == to.signals.get(e.getKey()), "a block entity isn't what it was"); }
    }

    public static void run() throws Exception {
        build(); Random r = new Random(3); List<Moment> all = new ArrayList<>(); int back = 0; List<BlockPos> chests = new ArrayList<>();
        for (int step = 0; step < 5000; step++) {
            // Most of it in one corner, like a machine, and some of it anywhere.
            BlockPos corner = somewhere(r);
            for (int i = r.nextInt(12); i > 0; i--) place(r.nextInt(3) > 0 ? new BlockPos(corner.getX() & 24 | r.nextInt(8), corner.getY() & 40 | r.nextInt(8), corner.getZ() & 24 | r.nextInt(8)) : somewhere(r), KINDS[r.nextInt(KINDS.length)]);
            List<BlockEntity> here = new ArrayList<>(entities().values()); for (int i = r.nextInt(6); i > 0 && !here.isEmpty(); i--) { BlockEntity be = here.get(r.nextInt(here.size())); Journals.beforeBlockEntityChange(world, be.getBlockPos()); ((ComparatorBlockEntity) be).setOutputSignal(r.nextInt(16)); }
            if (r.nextInt(10) == 0) grow(chunks.get(r.nextInt(4)), r);
            if (r.nextInt(3) == 0) all.add(save());
            if (r.nextInt(12) == 0 && !all.isEmpty()) {
                Moment to = all.get(r.nextInt(all.size())); if (r.nextBoolean()) { // the quiet ones of a take that's thrown away are gone, real ones stay
                    for (Moment m : List.copyOf(all.subList(all.indexOf(to) + 1, all.size()))) if (r.nextInt(3) > 0) { all.remove(m); Saves.active.remove(m.save); m.save.journals.clear(); }
                }
                rewind(to); back++;
            }
            while (all.size() > 45) { Moment m = all.remove(r.nextInt(10)); Saves.active.remove(m.save); m.save.journals.clear(); }
        }
        Collections.shuffle(all, r); for (Moment m : all) { rewind(m); back++; }
        Set<Object> copies = Collections.newSetFromMap(new IdentityHashMap<>()); int held = 0; for (Moment m : all) for (LevelChunkSection[] s : m.save.journals.get(world).sections.values()) for (LevelChunkSection x : s) if (x != null) { held++; copies.add(x); }
        System.out.println("DRYBLOCKS " + back + " times back, " + all.size() + " saves hold " + held + " sections, " + copies.size() + " different ones, biomes changed " + regrown + " times");
        check(back > 300 && copies.size() < held * 0.75, "too little tried or shared");
        // What a flood of changes costs with this many saves.
        for (int many : new int[]{1, 20, 50}) for (int round = 0; round < 6; round++) {
            Saves.active.clear(); all.clear(); for (int i = 0; i < many; i++) all.add(save());
            BlockPos[] where = new BlockPos[10000]; for (int i = 0; i < where.length; i++) where[i] = somewhere(r);
            long t = System.nanoTime(); for (BlockPos p : where) Journals.beforeBlockChange(at(p), p, KINDS[1]); long first = System.nanoTime() - t;
            t = System.nanoTime(); for (BlockPos p : where) Journals.beforeBlockChange(at(p), p, KINDS[1]); long again = System.nanoTime() - t;
            if (round == 5) System.out.printf(Locale.US, "10000 blocks changed with %d saves: %.1f ms, and %.1f ms for the same ones again%n", many, first / 1e6, again / 1e6);
        }
        Saves.active.clear();
    }
}
