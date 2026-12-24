package com.studiobing.retake;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

/**
 * Notes in the log whenever the picture stands still shortly after a save or a rewind, and what kept it. The mod's own
 * work is timed where it's done, but what follows from it a few frames later went unnoticed for a long time.
 */
final class Hitches {
    private static final long WATCH_NANOS = 2_000_000_000L;
    /** About four frames at 60 a second. */
    private static final long LONG_NANOS = 60_000_000L;

    private static String after = "";
    private static long since, until, lastFrame, tickStart, inTicks, cleaning;

    /** Looking at Java's own numbers takes a moment the first time. */
    static void warmUp() {
        cleaned();
    }

    /** Render thread: from the next frame on, for two seconds. */
    static void watch(String what) {
        after = what;
        since = System.nanoTime();
        until = since + WATCH_NANOS;
        lastFrame = 0;
        inTicks = 0;
        cleaning = cleaned();
    }

    static void tickStarts() {
        tickStart = System.nanoTime();
    }

    static void tickEnds() {
        if (until != 0) inTicks += System.nanoTime() - tickStart;
    }

    /** Start of every frame. */
    static void onFrame() {
        if (until == 0) return;
        long now = System.nanoTime();
        if (Timeline.clientFrozen || now > until) {
            until = 0;
            return;
        }
        if (lastFrame != 0 && now - lastFrame > LONG_NANOS) {
            long cleaned = cleaned();
            Retake.LOG.info("{}: {} ms later the picture stood still for {} ms (game {} ms, freeing memory {} ms)", after,
                    (lastFrame - since) / 1_000_000, (now - lastFrame) / 1_000_000, inTicks / 1_000_000, cleaned - cleaning);
            cleaning = cleaned;
        }
        lastFrame = now;
        inTicks = 0;
    }

    /** How long Java has stopped the game to free memory so far, in milliseconds. */
    private static long cleaned() {
        long all = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) all += Math.max(0, bean.getCollectionTime());
        return all;
    }

    private Hitches() {
    }
}
