package com.studiobing.retake.copy;

import com.studiobing.retake.Retake;

import java.util.function.Supplier;

/**
 * Copying goes from one thing into the next, and every step takes a bit of the thread's stack. How much of it there is
 * depends on the computer: Windows and older Macs have half of what a new Mac has. So once something is nested this deeply,
 * the rest of it is done by a thread with plenty of room, while the one that was at it waits.
 */
final class Deep {
    /** How many steps down. Every thread has room for a lot more than this. */
    static final int FAR = 200;
    /** Only what's really used of it takes any memory. */
    private static final long STACK_BYTES = 512L << 20;
    private static volatile boolean told;

    static <T> T go(Object at, Supplier<T> rest) {
        if (!told) {
            told = true;
            Retake.LOG.info("A {} is nested very deeply", at.getClass().getName());
        }
        Object[] out = new Object[1];
        Throwable[] failed = new Throwable[1];
        Thread thread = new Thread(null, () -> {
            try {
                out[0] = rest.get();
            } catch (Throwable t) {
                failed[0] = t;
            }
        }, "Retake deep", STACK_BYTES);
        thread.setDaemon(true);
        thread.start();
        boolean interrupted = false;
        while (true) {
            try {
                thread.join();
                break;
            } catch (InterruptedException e) {
                // Half a copy is no use to anyone.
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (failed[0] != null) throw new IllegalStateException("Couldn't go through a " + at.getClass().getName(), failed[0]);
        @SuppressWarnings("unchecked") T done = (T) out[0];
        return done;
    }

    private Deep() {
    }
}
