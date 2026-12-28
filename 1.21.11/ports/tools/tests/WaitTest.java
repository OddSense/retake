package com.studiobing.retake.state;

import com.studiobing.retake.*;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.*;
import net.minecraft.server.level.*;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.*;
import net.minecraft.world.level.chunk.storage.*;
import net.minecraft.world.level.entity.*;

/**
 * A rewind waits for mobs that are read from the disk and for chunks that come to life. Both only happen if the server works off its
 * queue meanwhile. In a hosted world the rewind is a task itself, on a server it isn't, and no time is left of the tick.
 */
public class WaitTest {
    static final sun.misc.Unsafe U;
    static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static MinecraftServer server; static ServerLevel world; static int folders;

    static Field field(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (f.getName().equals(name) && !Modifier.isStatic(f.getModifiers())) return f;
        throw new NoSuchFieldException(o.getClass() + "." + name);
    }
    static void set(Object o, String name, Object v) throws Exception { U.putObject(o, U.objectFieldOffset(field(o, name)), v); }

    @SuppressWarnings("unchecked")
    static void go(Path dir, boolean asTask) throws Exception {
        set(server, "pendingRunnables", new ConcurrentLinkedQueue<>());
        U.putLong(server, U.objectFieldOffset(field(server, "nextTickTimeNanos")), Util.getNanos() + 50_000_000L);
        U.putBoolean(server, U.objectFieldOffset(field(server, "mayHaveDelayedTasks")), false);
        var storage = new SimpleRegionStorage(new RegionStorageInfo("x", Level.OVERWORLD, "entities"), dir.resolve("entities" + folders++), net.minecraft.util.datafix.DataFixers.getDataFixer(), false, net.minecraft.util.datafix.DataFixTypes.ENTITY_CHUNK);
        LevelCallback<Entity> none = (LevelCallback<Entity>) Proxy.newProxyInstance(WaitTest.class.getClassLoader(), new Class[]{LevelCallback.class}, (p, m, a) -> null);
        PersistentEntitySectionManager<Entity> mobs = new PersistentEntitySectionManager<>(Entity.class, none, new EntityStorage(storage, world, server)); set(world, "entityManager", mobs);
        ChunkPos pos = new ChunkPos(3, 4); LongSet chunks = LongSet.of(pos.pack()); long[] took = {-1, -1}; boolean[] right = new boolean[2];
        Runnable rewind = () -> {
            // The chunk is in use again, so its mobs are asked for, and after every chunk the server hears that all is well.
            mobs.updateChunkStatus(pos, Visibility.TRACKED); Side.here.stillBusy();
            long t = System.nanoTime(); WorldAccess.waitForEntities(world, chunks); took[0] = (System.nanoTime() - t) / 1_000_000; right[0] = mobs.areEntitiesLoaded(pos.pack());
            CompletableFuture.runAsync(() -> server.execute(() -> mobs.updateChunkStatus(pos, Visibility.TICKING))).join(); Side.here.stillBusy();
            t = System.nanoTime(); WorldAccess.waitForTicking(world, chunks); took[1] = (System.nanoTime() - t) / 1_000_000; right[1] = mobs.canPositionTick(pos);
        };
        if (asTask) { CompletableFuture.runAsync(() -> server.execute(rewind)).join(); long until = System.nanoTime() + 20_000_000_000L;
            // The server only does this while it has time left before its next tick. On a busy computer that time is over before it started.
            while (took[1] < 0 && System.nanoTime() < until) { U.putLong(server, U.objectFieldOffset(field(server, "nextTickTimeNanos")), Util.getNanos() + 50_000_000L); server.pollTask(); } } else rewind.run();
        String where = asTask ? "in a hosted world" : "on a server";
        JournalTest.check(right[0] && took[0] < 2000, "mobs of a chunk " + where + ": read " + right[0] + " after " + took[0] + " ms");
        JournalTest.check(right[1], "a chunk " + where + " didn't come to life in " + took[1] + " ms");
        System.out.println("DRYWAIT " + where + ": mobs read after " + took[0] + " ms, chunk alive after " + took[1] + " ms");
        storage.close();
    }

    public static void run() throws Exception {
        server = (MinecraftServer) U.allocateInstance(Class.forName("net.minecraft.client.server.IntegratedServer"));
        set(server, "serverThread", Thread.currentThread()); set(server, "levels", new LinkedHashMap<>()); set(server, "tickRateManager", U.allocateInstance(ServerTickRateManager.class)); set(server, "name", "Server");
        for (Class<?> c = server.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && f.getType() == java.util.concurrent.atomic.AtomicReference.class) U.putObject(server, U.objectFieldOffset(f), new java.util.concurrent.atomic.AtomicReference<>());
        world = (ServerLevel) U.allocateInstance(ServerLevel.class); set(world, "server", server);
        Side before = Side.here; Field its = OnServer.class.getDeclaredField("server"); its.setAccessible(true); Path dir = Files.createTempDirectory("retake-wait");
        try { Side.here = new OnServer(); its.set(null, server); for (int i = 0; i < 3; i++) { go(dir, true); go(dir, false); } }
        finally { its.set(null, null); Side.here = before; try (var all = Files.walk(dir)) { for (Path p : all.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); } }
    }
}
