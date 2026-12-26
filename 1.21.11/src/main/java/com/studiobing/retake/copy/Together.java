package com.studiobing.retake.copy;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Copies many objects at once on a few threads, so the game stands still for a fraction of the time. The thread that
 * owns the objects waits here (and helps) until all of them are copied, so nothing can change underneath.
 */
public final class Together {
    private static final int HELPERS = Math.max(0, Math.min(3, Runtime.getRuntime().availableProcessors() / 2 - 1));
    private static final int BATCH = 4;
    /** Fewer than this and waking the helpers costs more than it saves. */
    private static final int WORTH_IT = 24;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(Math.max(1, HELPERS * 2), r -> {
        Thread t = new Thread(r, "Retake copier");
        t.setDaemon(true);
        return t;
    });

    /**
     * One node per target, in the same order. Every thread makes its own {@link Copier.Capture}; with {@code separate}
     * every target gets its own.
     */
    public static Copier.Node[] capture(List<?> targets, boolean separate) {
        return run(targets.size(), BATCH, separate ? null : () -> new Copier.Capture(8192), (capture, i) -> capture.root(targets.get(i)));
    }

    /** Any mix of copies, each asked for in its own way. */
    public static Copier.Node[] each(List<Function<Copier.Capture, Copier.Node>> copies) {
        return run(copies.size(), 1, () -> new Copier.Capture(8192), (capture, i) -> copies.get(i).apply(capture));
    }

    private interface One {
        Copier.Node copy(Copier.Capture capture, int index);
    }

    private static Copier.Node[] run(int n, int batch, @Nullable Supplier<Copier.Capture> perThread, One one) {
        Copier.Node[] out = new Copier.Node[n];
        AtomicInteger next = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        Throwable[] failed = new Throwable[1];
        Runnable work = () -> {
            Copier.Capture mine = null;
            int from;
            while ((from = next.getAndAdd(batch)) < n) {
                int to = Math.min(n, from + batch);
                try {
                    for (int i = from; i < to; i++) {
                        if (perThread == null) mine = new Copier.Capture(64);
                        else if (mine == null) mine = perThread.get();
                        out[i] = one.copy(mine, i);
                    }
                } catch (Throwable t) {
                    synchronized (failed) {
                        failed[0] = t;
                    }
                } finally {
                    done.addAndGet(to - from);
                }
            }
        };
        if (n >= WORTH_IT || batch == 1 && n > 1) for (int i = 0; i < HELPERS; i++) POOL.execute(work);
        work.run();
        // Only batches a helper already started are left, so this is a very short wait.
        while (done.get() < n) Thread.onSpinWait();
        synchronized (failed) {
            if (failed[0] != null) throw new IllegalStateException("Couldn't copy the game", failed[0]);
        }
        return out;
    }

    private Together() {
    }
}
