package com.studiobing.retake.state;

import net.minecraft.storage.ReadView;
import net.minecraft.util.Uuids;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Every new mob, dropped item and arrow gets its own luck, which the game bases on the computer's clock. So after a
 * rewind, things that appeared would behave differently than the first time. Here that luck comes from a counter
 * instead, which is saved and put back like everything else.
 *
 * <p>The counter starts somewhere random every time the game starts. Otherwise a reopened world would hand out ids that
 * are already in use. The world and the screen each have their own, because they run at the same time.
 */
public final class Luck {
    private static final long STEP = 0x9E3779B97F4A7C15L;

    private static volatile @Nullable Thread serverThread;
    private static volatile @Nullable Thread renderThread;
    private static long server = System.nanoTime() * STEP;
    private static long client = ~System.nanoTime() * STEP;

    public static void onServerThread() {
        serverThread = Thread.currentThread();
    }

    public static void onRenderThread() {
        renderThread = Thread.currentThread();
    }

    /** The counter of the entity this thread is reading from the world's files, see {@link #from}. */
    private static final ThreadLocal<long[]> READING = new ThreadLocal<>();
    /** Numbers for entities that aren't made by the running world, like the ones your screen shows. */
    private static final AtomicInteger OTHER_NUMBERS = new AtomicInteger(1 << 28);
    /** Numbers for entities read from the world's files start here. Above them are ServerState's spare ones. */
    private static final int READ_NUMBERS = 1 << 29;
    /**
     * Numbers for players, above all of those. Their own game knows them by it, so it can never change. Friends keep
     * theirs through every rewind, and by then the counter would hand it out to something else.
     */
    private static final AtomicInteger PLAYER_NUMBERS = new AtomicInteger(3 << 29);

    /** Whether the running thread has its own counter. World generation, for one, doesn't and keeps the game's own. */
    public static boolean counted() {
        Thread now = Thread.currentThread();
        return now == serverThread || now == renderThread || READING.get() != null;
    }

    public static long next() {
        long[] reading = READING.get();
        if (reading != null) return mix(reading[0] += STEP);
        return mix(Thread.currentThread() == serverThread ? server += STEP : (client += STEP));
    }

    public static int nextInt(int bound) {
        return (int) Long.remainderUnsigned(next(), bound);
    }

    private static final RandomGenerator DICE = Luck::next;

    /** The game mostly has dice of its own, but shuffles with Java's. */
    public static void shuffle(List<?> list) {
        if (counted()) Collections.shuffle(list, DICE);
        else Collections.shuffle(list);
    }

    /** Runs {@code make} with all its luck coming from {@code seed}. */
    public static <T> T from(long seed, Supplier<T> make) {
        long[] before = READING.get();
        READING.set(new long[]{mix(seed)});
        try {
            return make.get();
        } finally {
            if (before == null) READING.remove();
            else READING.set(before);
        }
    }

    /**
     * What an entity's luck is made from when it's read from the world's files: which one it is, and where it is. Null
     * if it has no id yet, like a bee in a hive. Those need new luck, or they'd all end up with the same id.
     */
    public static @Nullable Long seedOf(ReadView view) {
        UUID id = view.read("UUID", Uuids.INT_STREAM_CODEC).orElse(null);
        if (id == null) return null;
        Vec3d pos = view.read("Pos", Vec3d.CODEC).orElse(Vec3d.ZERO);
        long seed = mix(id.getMostSignificantBits()) ^ id.getLeastSignificantBits();
        seed = mix(seed) ^ Double.doubleToLongBits(pos.x);
        seed = mix(seed) ^ Double.doubleToLongBits(pos.y);
        return mix(seed) ^ Double.doubleToLongBits(pos.z);
    }

    /**
     * The number of a new entity. The game has one counter for everything, and your screen and the threads that read
     * the world take from it whenever they happen to run. Only what the world itself makes may count there.
     */
    public static int entityNumber(boolean player, IntSupplier counter) {
        if (player) return PLAYER_NUMBERS.incrementAndGet();
        if (READING.get() != null) return READ_NUMBERS | (int) (next() & READ_NUMBERS - 1);
        return Thread.currentThread() == serverThread ? counter.getAsInt() : OTHER_NUMBERS.incrementAndGet();
    }

    static long server() {
        return server;
    }

    static void setServer(long at) {
        server = at;
    }

    static long client() {
        return client;
    }

    static void setClient(long at) {
        client = at;
    }

    /** Spreads neighboring counts far apart (the finishing step of SplitMix64). */
    private static long mix(long z) {
        z = (z ^ z >>> 30) * 0xBF58476D1CE4E5B9L;
        z = (z ^ z >>> 27) * 0x94D049BB133111EBL;
        return z ^ z >>> 31;
    }

    private Luck() {
    }
}
