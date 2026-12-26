package com.studiobing.retake.state;
import com.studiobing.retake.*;
import java.lang.reflect.*; import java.util.*;
import net.minecraft.core.*; import net.minecraft.server.level.*; import net.minecraft.util.Util; import net.minecraft.util.thread.*;
import net.minecraft.world.level.*; import net.minecraft.world.level.biome.Biome; import net.minecraft.world.level.block.Blocks; import net.minecraft.world.level.block.state.BlockState; import net.minecraft.world.level.chunk.*; import net.minecraft.world.level.lighting.*;
/**
 * A big building is blown up and comes back with a rewind, on the game's own light. A server works light out on another thread, which begins
 * as soon as there's enough to do. So by the time the first block's light is asked for, every surface has to be the one from the save.
 */
public class LightTest {
    static int early;
    /** Notices if a block's light is asked for while its column still has the surface of the take that was thrown away. */
    static class Strict extends ThreadedLevelLightEngine {
        Map<LevelChunk, ChunkSkyLightSources> right;
        Strict(LightChunkGetter chunks, ChunkMap map, ConsecutiveExecutor on, ChunkTaskDispatcher tasks) { super(chunks, map, true, on, tasks); }
        @Override public void checkBlock(BlockPos p) {
            if (right != null) {
                LevelChunk c = chunk(p.getX() >> 4, p.getZ() >> 4); ChunkSkyLightSources is = right.computeIfAbsent(c, k -> { ChunkSkyLightSources all = new ChunkSkyLightSources(tall); all.fillFrom(k); return all; });
                if (is.getLowestSourceY(p.getX() & 15, p.getZ() & 15) != c.getSkyLightSources().getLowestSourceY(p.getX() & 15, p.getZ() & 15)) early++;
            }
            super.checkBlock(p);
        }
    }
    static Object get(Object o, String name) { try { Class<?> c = o.getClass(); while (true) try { Field f = c.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException e) { c = c.getSuperclass(); if (c == null) throw e; } } catch (ReflectiveOperationException e) { throw new RuntimeException(e); } }
    static boolean busy() { return ((java.util.concurrent.atomic.AtomicBoolean) get(light, "scheduled")).get() || !((Collection<?>) get(light, "lightTasks")).isEmpty() || light.hasLightWork(); }
    static final sun.misc.Unsafe U; static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static void set(Object o, String name, Object v) throws Exception {
        for (Class<?> c = o.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (f.getName().equals(name) && !Modifier.isStatic(f.getModifiers())) {
            if (v instanceof Boolean b) U.putBoolean(o, U.objectFieldOffset(f), b); else U.putObject(o, U.objectFieldOffset(f), v); return; }
        throw new NoSuchFieldException(o.getClass() + "." + name);
    }
    static final int TALL = 8, W = 6; static ServerLevel world; static LevelChunk[] chunks = new LevelChunk[W * W]; static Strict light; static LevelHeightAccessor tall = LevelHeightAccessor.create(0, TALL * 16);
    static LevelChunk chunk(int x, int z) { return x < 0 || z < 0 || x >= W || z >= W ? null : chunks[x + z * W]; }
    static BlockState at(int x, int y, int z) { return chunk(x >> 4, z >> 4).getSections()[y >> 4].getBlockState(x & 15, y & 15, z & 15); }
    static void put(int x, int y, int z, BlockState to, boolean check) {
        LevelChunk c = chunk(x >> 4, z >> 4); LevelChunkSection s = c.getSections()[y >> 4]; boolean e = s.hasOnlyAir(); BlockState from = s.setBlockState(x & 15, y & 15, z & 15, to); if (from == to || !check) return;
        if (e != s.hasOnlyAir()) light.updateSectionStatus(SectionPos.of(x >> 4, y >> 4, z >> 4), s.hasOnlyAir());
        if (LightEngine.hasDifferentLightProperties(from, to)) { c.getSkyLightSources().update(c, x & 15, y, z & 15); light.checkBlock(new BlockPos(x, y, z)); }
    }
    static void settle() throws Exception { for (int i = 0; i < 3; i++) { long until = System.nanoTime() + 20_000_000_000L; do { light.tryScheduleUpdate(); Thread.sleep(2); } while (System.nanoTime() < until && (busy())); Thread.sleep(10); } }
    static byte[] picture() { byte[] a = new byte[W * 16 * W * 16 * TALL * 16]; int n = 0; var l = light.getLayerListener(LightLayer.SKY); BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(); for (int y = 0; y < TALL * 16; y++) for (int z = 0; z < W * 16; z++) for (int x = 0; x < W * 16; x++) a[n++] = (byte) l.getLightValue(p.set(x, y, z)); return a; }
    public static void run() throws Exception {
        world = (ServerLevel) U.allocateInstance(ServerLevel.class); ServerChunkCache cache = (ServerChunkCache) U.allocateInstance(ServerChunkCache.class); set(world, "chunkSource", cache);
        IdMapper<Holder<Biome>> one = new IdMapper<>(); Holder<Biome> plains = Holder.Reference.createStandAlone(new HolderOwner<>() { }, net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace("b"))); one.add(plains);
        Strategy<BlockState> blocks = Strategy.createForBlockStates(net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY); Strategy<Holder<Biome>> biomes = Strategy.createForBiomes(one);
        for (int i = 0; i < chunks.length; i++) {
            LevelChunk c = (LevelChunk) U.allocateInstance(LevelChunk.class); set(c, "level", world); set(c, "chunkPos", new ChunkPos(i % W, i / W)); set(c, "loaded", true); set(c, "unsaved", true); set(c, "blockEntities", new HashMap<>()); set(c, "pendingBlockEntities", new HashMap<>()); set(c, "tickersInLevel", new HashMap<>()); set(c, "levelHeightAccessor", tall); set(c, "heightmaps", new HashMap<>()); set(c, "skyLightSources", new ChunkSkyLightSources(tall));
            LevelChunkSection[] s = new LevelChunkSection[TALL]; for (int k = 0; k < TALL; k++) s[k] = new LevelChunkSection(new PalettedContainer<>(Blocks.AIR.defaultBlockState(), blocks), new PalettedContainer<>(plains, biomes)); set(c, "sections", s); chunks[i] = c;
        }
        LightChunkGetter getter = new LightChunkGetter() { public LightChunk getChunkForLighting(int x, int z) { return chunk(x, z); } public BlockGetter getLevel() { return world2; } };
        ChunkMap map = (ChunkMap) U.allocateInstance(ChunkMap.class); set(map, "visibleChunkMap", new it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<>());
        ConsecutiveExecutor ex = new ConsecutiveExecutor(Util.backgroundExecutor(), "light"); light = new Strict(getter, map, ex, new ChunkTaskDispatcher(ex, Util.backgroundExecutor())); set(cache, "lightEngine", light);
        // ground up to 60, and a big flat building on it: walls, a roof at 72, nothing but air inside
        int half = 20, lo = 48 - half, hi = 47 + half; BlockState stone = Blocks.STONE.defaultBlockState(), planks = Blocks.OAK_PLANKS.defaultBlockState(), air = Blocks.AIR.defaultBlockState();
        for (int x = 0; x < W * 16; x++) for (int z = 0; z < W * 16; z++) for (int y = 0; y < 60; y++) put(x, y, z, stone, false);
        for (int x = lo; x <= hi; x++) for (int z = lo; z <= hi; z++) for (int y = 60; y <= 72; y++) if (y == 72 || x == lo || x == hi || z == lo || z == hi) put(x, y, z, planks, false);
        for (LevelChunk c : chunks) { c.getSkyLightSources().fillFrom(c); for (int k = 0; k < TALL; k++) if (!c.getSections()[k].hasOnlyAir()) light.updateSectionStatus(SectionPos.of(c.getPos(), k), false); light.setLightEnabled(c.getPos(), true); light.propagateLightSources(c.getPos()); }
        settle(); byte[] was = picture(); int put = 0, rounds = 8;
        for (int round = 0; round < rounds; round++) {
            LevelChunkSection[][] saved = new LevelChunkSection[chunks.length][TALL]; for (int i = 0; i < chunks.length; i++) for (int k = 0; k < TALL; k++) saved[i][k] = chunks[i].getSections()[k].copy();
            // An explosion takes the roof, the walls and some of the ground.
            int deep = 1 + round % 4; for (int y = 72; y >= 60 - deep; y--) for (int x = lo; x <= hi; x++) for (int z = lo; z <= hi; z++) if (at(x, y, z) != air) { put(x, y, z, air, true); put++; }
            settle(); JournalTest.check(!Arrays.equals(was, picture()), "the explosion didn't let any light in");
            for (int i = 0; i < chunks.length; i++) for (int k = 0; k < TALL; k++) com.studiobing.retake.state.Blocks.writeSection(chunks[i], k, saved[i][k], false);
            light.right = new IdentityHashMap<>(); com.studiobing.retake.state.Blocks.finishServer(world); light.right = null; settle(); settle();
            byte[] now = picture(); int wrong = 0; for (int i = 0; i < was.length; i++) if (was[i] != now[i]) wrong++;
            JournalTest.check(wrong == 0, "light at " + wrong + " places after a rewind");
        }
        JournalTest.check(early == 0, "light of " + early + " blocks was asked for before the surface was right");
        System.out.println("DRYLIGHT " + rounds + " buildings back, " + put + " blocks, " + early + " asked for too early");
    }
    static final BlockGetter world2 = new BlockGetter() { public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos p) { return null; } public BlockState getBlockState(BlockPos p) { return Blocks.AIR.defaultBlockState(); } public net.minecraft.world.level.material.FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); } public int getHeight() { return TALL * 16; } public int getMinY() { return 0; } };
}
