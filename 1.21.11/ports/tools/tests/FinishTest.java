package com.studiobing.retake.state;

import com.studiobing.retake.*;
import com.studiobing.retake.copy.Copier;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.material.*;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.ticks.*;

/**
 * Chunks that come to life between saves. The game finishes each of them once: water flows out of walls, chests that were
 * written down become real, and only then it starts to count down what's about to happen. Whatever save a rewind goes to, all
 * of that has to be there, with the water still flowing, while everything else is as it was.
 */
public class FinishTest {
    static int wrong; static long time;
    static void check(boolean right, String what) { if (!right && wrong++ < 20) System.out.println("WRONG " + what); }
    static final BlockState WATER = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), STONE = JournalTest.KINDS[0], CHEST = JournalTest.KINDS[4];
    static final int TALL = JournalTest.TALL;
    static ServerLevel world; static List<LevelChunk> chunks;
    static LevelTicks<Block> blocks; static LevelTicks<Fluid> fluids;

    /** What's about to happen somewhere: absolute, or counted from when the chunk comes to life. */
    record Due(Object what, BlockPos pos, long when) { }
    record Moment(Save save, long time, BlockState[] picture, Map<Integer, Set<Due>> inLine, Map<Integer, List<Due>> waiting, Set<Integer> loaded, Set<Integer> alive) { }

    static LevelChunkTicks<Block> b(LevelChunk c) { return (LevelChunkTicks<Block>) c.getBlockTicks(); }
    static LevelChunkTicks<Fluid> f(LevelChunk c) { return (LevelChunkTicks<Fluid>) c.getFluidTicks(); }
    static BlockPos in(int chunk, Random r) { return new BlockPos((chunk & 1) * 16 + r.nextInt(16), r.nextInt(TALL * 16), (chunk >> 1) * 16 + r.nextInt(16)); }
    static int chunkOf(BlockPos p) { return (p.getX() >> 4) + (p.getZ() >> 4) * 2; }
    static int index(BlockPos p) { return (chunkOf(p) * TALL + (p.getY() >> 4)) * 4096 + ((p.getY() & 15) << 8 | (p.getZ() & 15) << 4 | p.getX() & 15); }
    static void soon(BlockPos p, boolean fluid, int delay) {
        if (fluid) fluids.schedule(new ScheduledTick<>(Fluids.WATER, p, time + delay, TickPriority.NORMAL, 0)); else blocks.schedule(new ScheduledTick<>(STONE.getBlock(), p, time + delay, TickPriority.NORMAL, 0));
    }

    static Set<Due> inLine(LevelChunk c) { Set<Due> all = new HashSet<>(); b(c).getAll().forEach(t -> all.add(new Due(t.type(), t.pos(), t.triggerTick()))); f(c).getAll().forEach(t -> all.add(new Due(t.type(), t.pos(), t.triggerTick()))); return all; }
    static List<Due> waiting(LevelChunk c) { List<Due> all = new ArrayList<>(); if (b(c).pendingTicks != null) for (var t : b(c).pendingTicks) all.add(new Due(t.type(), t.pos(), t.delay())); if (f(c).pendingTicks != null) for (var t : f(c).pendingTicks) all.add(new Due(t.type(), t.pos(), t.delay())); return all; }

    static Moment save(Set<Integer> loaded, Set<Integer> alive) {
        Save save = new Save(++JournalTest.made); WorldJournal wj = new WorldJournal(world, false); wj.time = time; List<LevelChunk> here = new ArrayList<>();
        Map<Integer, Set<Due>> inLine = new HashMap<>(); Map<Integer, List<Due>> waiting = new HashMap<>();
        for (int i : loaded) { LevelChunk c = chunks.get(i); long key = c.getPos().pack(); here.add(c); wj.loadedAtSave.add(key); wj.ticks.put(key, ServerState.captureTicks(c)); inLine.put(i, inLine(c)); waiting.put(i, waiting(c)); }
        Journals.copyBlockEntities(wj, here); save.journals.put(world, wj); Saves.active.add(save); Journals.started();
        return new Moment(save, time, JournalTest.picture(), inLine, waiting, new HashSet<>(loaded), new HashSet<>(alive));
    }

    static void rewind(Moment to, Set<Integer> loaded, Set<Integer> alive) throws Exception {
        WorldJournal wj = to.save.journals.get(world); Journals.restoring = to.save; Copier.Restore restore = new Copier.Restore();
        for (var e : wj.sections.long2ObjectEntrySet()) { LevelChunk c = world.getChunkSource().getChunkNow(net.minecraft.world.level.ChunkPos.getX(e.getLongKey()), net.minecraft.world.level.ChunkPos.getZ(e.getLongKey())); for (int i = 0; i < TALL; i++) if (e.getValue()[i] != null) Blocks.writeSection(c, i, e.getValue()[i], false); }
        for (var e : new ArrayList<>(wj.blockEntities.entrySet())) Blocks.restoreBlockEntity(JournalTest.at(e.getKey()), e.getKey(), e.getValue(), restore);
        Journals.restoring = null; ((List<?>) JournalTest.CHANGED.get(null)).clear(); time = to.time;
        for (int i : loaded) ServerState.restoreTicks(world, chunks.get(i), wj.ticks.get(chunks.get(i).getPos().pack()), wj.time);

        BlockState[] is = JournalTest.picture(); int off = 0; for (int i = 0; i < is.length; i++) if (is[i] != to.picture[i]) off++;
        check(off == 0, off + " blocks wrong back at save " + to.save.number);
        for (int i : loaded) {
            LevelChunk c = chunks.get(i); List<Due> later = to.waiting.get(i); Set<Due> now = new HashSet<>(to.inLine.get(i));
            if (alive.contains(i)) { for (Due d : later) if (now.stream().noneMatch(x -> x.what == d.what && x.pos.equals(d.pos))) now.add(new Due(d.what, d.pos, to.time + d.when)); check(waiting(c).isEmpty(), "still waiting in a living chunk"); }
            else check(new HashSet<>(waiting(c)).equals(new HashSet<>(later)), "chunk " + i + " waits for " + waiting(c).size() + " instead of " + later.size());
            Set<Due> has = inLine(c);
            check(has.equals(now), "chunk " + i + " has " + has.size() + " in line instead of " + now.size() + " back at save " + to.save.number);
            for (var e : c.getBlockEntities().entrySet()) check(!e.getValue().isRemoved() && JournalTest.block(e.getKey()) == CHEST, "a block entity without its block");
        }
        // Every chest of a finished chunk is there.
        for (int i : alive) for (int k = 0; k < TALL; k++) for (int n = 0; n < 4096; n++) if (chunks.get(i).getSections()[k].getBlockState(n & 15, n >> 8, n >> 4 & 15) == CHEST) {
            BlockPos p = new BlockPos((i & 1) * 16 + (n & 15), k * 16 + (n >> 8), (i >> 1) * 16 + (n >> 4 & 15)); check(chunks.get(i).getBlockEntities().containsKey(p), "an empty chest at save " + to.save.number);
        }
    }

    public static void run() throws Exception {
        world = JournalTest.world; chunks = JournalTest.chunks; Random r = new Random(8); int back = 0, finished = 0, over = 0, chests = 0;
        Object server = JournalTest.U.allocateInstance(Class.forName("net.minecraft.server.dedicated.DedicatedServer")); JournalTest.set(server, "serverThread", Thread.currentThread()); JournalTest.set(world, "server", server);
        JournalTest.set(world, "levelData", Proxy.newProxyInstance(FinishTest.class.getClassLoader(), new Class<?>[]{WritableLevelData.class}, (p, m, args) -> m.getReturnType() == long.class ? (Object) time : null));
        for (int round = 0; round < 500; round++) {
            Saves.active.clear(); time = 1000 + r.nextInt(100000); List<Moment> all = new ArrayList<>(); Set<Integer> loaded = new TreeSet<>(), alive = new TreeSet<>(); Set<BlockPos> written = new HashSet<>();
            blocks = new LevelTicks<>(l -> true); fluids = new LevelTicks<>(l -> true); JournalTest.set(world, "blockTicks", blocks); JournalTest.set(world, "fluidTicks", fluids);
            for (int i = 0; i < 4; i++) {
                LevelChunk c = chunks.get(i); for (BlockPos p : new ArrayList<>(c.getBlockEntities().keySet())) c.removeBlockEntity(p);
                for (LevelChunkSection s : c.getSections()) for (int n = 0; n < 4096; n++) if (s.getBlockState(n & 15, n >> 8, n >> 4 & 15) != STONE) s.setBlockState(n & 15, n >> 8, n >> 4 & 15, STONE);
                List<SavedTick<Block>> pb = new ArrayList<>(); List<SavedTick<Fluid>> pf = new ArrayList<>(); Set<BlockPos> used = new HashSet<>();
                for (int k = r.nextInt(4); k > 0; k--) { BlockPos p = in(i, r); if (used.add(p)) pb.add(new SavedTick<>(STONE.getBlock(), p, r.nextInt(40), TickPriority.NORMAL)); }
                for (int k = r.nextInt(4); k > 0; k--) { BlockPos p = in(i, r); if (used.add(p)) pf.add(new SavedTick<>(Fluids.WATER, p, r.nextInt(40), TickPriority.NORMAL)); }
                JournalTest.set(c, "blockTicks", new LevelChunkTicks<>(pb)); JournalTest.set(c, "fluidTicks", new LevelChunkTicks<>(pf));
                for (int k = r.nextInt(3); k > 0; k--) { BlockPos p = in(i, r); c.getSections()[p.getY() >> 4].setBlockState(p.getX() & 15, p.getY() & 15, p.getZ() & 15, CHEST); written.add(p); }
            }
            for (int step = 0; step < 40; step++) {
                int i = r.nextInt(4); LevelChunk c = chunks.get(i);
                switch (r.nextInt(8)) {
                    case 0, 1 -> { if (loaded.add(i)) { c.registerTickContainerInLevel(world); for (Moment m : all) if (!m.loaded.contains(i) && !m.waiting.containsKey(i)) { m.inLine.put(i, inLine(c)); m.waiting.put(i, waiting(c)); } } }
                    case 2 -> {
                        if (!loaded.contains(i) || !alive.add(i)) break;
                        finished++; List<Object[]> did = new ArrayList<>();
                        Journals.finish(c, () -> {
                            for (int k = r.nextInt(6); k > 0; k--) {
                                BlockPos from = in(i, r), to = from.relative(Direction.Plane.HORIZONTAL.getRandomDirection(net.minecraft.util.RandomSource.create(r.nextLong()))); if (written.contains(from) || written.contains(to)) continue;
                                if (to.getX() < 0 || to.getX() > 31 || to.getZ() < 0 || to.getZ() > 31 || !loaded.contains(chunkOf(to))) to = from;
                                BlockState was = JournalTest.block(to); if (JournalTest.block(from) != STONE || was != STONE) continue;
                                JournalTest.place(from, WATER); soon(from, true, 5); did.add(new Object[]{from, STONE}); if (to != from) { JournalTest.place(to, WATER); soon(to, true, 5); did.add(new Object[]{to, was, from}); }
                            }
                            for (BlockPos p : written) if (chunkOf(p) == i && JournalTest.block(p) == CHEST) { Journals.read(c, p, () -> { BlockEntity be = new ComparatorBlockEntity(p, CHEST); c.addAndRegisterBlockEntity(be); return be; }); }
                        });
                        for (Moment m : all) for (Object[] d : did) {
                            BlockPos p = (BlockPos) d[0]; int at = chunkOf(p); boolean unseen = at == i || !m.loaded.contains(at);
                            if (unseen) { if (m.picture[index(p)] == d[1]) m.picture[index(p)] = WATER; m.waiting.get(at).add(new Due(Fluids.WATER, p, 5)); }
                        }
                        // The way back for water that ran into a chunk that was there at the save. It's looked at once more in every save.
                        for (Object[] d : did) if (d.length > 2 && chunkOf((BlockPos) d[0]) != i) for (Direction side : Direction.values()) { BlockPos q = ((BlockPos) d[0]).relative(side); if (inside(q) && chunkOf(q) == i && q.equals(d[2])) for (Moment m : all) m.waiting.get(i).add(new Due(Fluids.WATER, q, 1)); }
                        for (Object[] d : did) if (chunkOf((BlockPos) d[0]) != i) overs++;
                        c.unpackTicks(time);
                    }
                    case 3 -> { if (all.size() < 12) all.add(save(loaded, alive)); }
                    case 4, 5 -> { if (!alive.contains(i)) break; for (int k = r.nextInt(8); k > 0; k--) { BlockPos p = in(i, r); if (written.contains(p)) continue; JournalTest.place(p, JournalTest.KINDS[r.nextInt(5)]); if (r.nextBoolean()) soon(p, r.nextBoolean(), 1 + r.nextInt(30)); } if (r.nextInt(3) == 0) for (BlockPos p : written) if (chunkOf(p) == i) { JournalTest.place(p, STONE); chests++; } }
                    case 6 -> { time += r.nextInt(30); for (int j : alive) { while (b(chunks.get(j)).peek() != null && b(chunks.get(j)).peek().triggerTick() <= time) b(chunks.get(j)).poll(); while (f(chunks.get(j)).peek() != null && f(chunks.get(j)).peek().triggerTick() <= time) f(chunks.get(j)).poll(); } }
                    default -> { if (!all.isEmpty()) { rewind(all.get(r.nextInt(all.size())), loaded, alive); back++; } }
                }
            }
            for (Moment m : all) { rewind(m, loaded, alive); back++; }
        }
        Saves.active.clear();
        System.out.println("DRYFINISH " + back + " times back, " + finished + " chunks came to life, water ran into another chunk " + overs + " times, " + chests + " chests broken, " + wrong + " wrong");
        check(back > 1000 && finished > 500 && overs > 5, "too little tried"); JournalTest.wrong += wrong;
    }
    static int overs;
    static boolean inside(BlockPos p) { return p.getX() >= 0 && p.getX() < 32 && p.getZ() >= 0 && p.getZ() < 32 && p.getY() >= 0 && p.getY() < TALL * 16; }
}
