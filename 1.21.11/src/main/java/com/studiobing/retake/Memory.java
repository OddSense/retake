package com.studiobing.retake;

import com.sun.management.GarbageCollectorMXBean;
import com.sun.management.GcInfo;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * How full the game's memory is. Looked at right after Java last cleaned it up, because before that it's full of things
 * nobody needs anymore and says nothing.
 */
final class Memory {
    private static final Set<String> HEAP = new HashSet<>();
    private static long looked = -1;
    /** Between 0 and 1. */
    private static volatile double full;
    /** How often there was something new to see. */
    private static volatile int news;
    /** From here on the game is in danger of standing still or running out. */
    static final double NEARLY_FULL = 0.9;

    static {
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) if (pool.getType() == MemoryType.HEAP) HEAP.add(pool.getName());
    }

    static double full() {
        return full;
    }

    /** How many bytes there's room for until then. */
    static double room() {
        return (NEARLY_FULL - full) * Runtime.getRuntime().maxMemory();
    }

    /** Whatever is let go of only shows the next time Java cleans up, so there's no use in letting go of more before that. */
    static int news() {
        return news;
    }

    /** Always the same thread, and not one the game waits for. */
    static void look() {
        GcInfo last = null;
        for (java.lang.management.GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            // Some of these only count how long the game was stopped for and don't know about memory.
            if (!(bean instanceof GarbageCollectorMXBean gc) || gc.getMemoryPoolNames().length == 0) continue;
            GcInfo info = gc.getLastGcInfo();
            if (info != null && (last == null || info.getEndTime() > last.getEndTime())) last = info;
        }
        if (last == null || last.getEndTime() == looked) return;
        looked = last.getEndTime();
        long used = 0;
        for (Map.Entry<String, MemoryUsage> pool : last.getMemoryUsageAfterGc().entrySet()) {
            if (HEAP.contains(pool.getKey())) used += pool.getValue().getUsed();
        }
        full = used / (double) Runtime.getRuntime().maxMemory();
        news++;
    }

    private Memory() {
    }
}
