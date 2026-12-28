package com.studiobing.retake;

import com.studiobing.retake.copy.Copier;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Makes every new save share what it can with the one before it (see {@link Copier.Thrift}), right after it was made and
 * without the game waiting for that. Keeps an eye on how full the memory is, too.
 */
final class Tidy {
    /** Copies can go deep, like the links of a chain, and this thread follows them down. */
    private static final int STACK_BYTES = 16 << 20;
    private static final ExecutorService THREAD = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(null, r, "Retake tidy", STACK_BYTES);
        t.setDaemon(true);
        return t;
    });

    /** The world and your game each have their own, because one is copied before the other. */
    private static Copier.Thrift world = new Copier.Thrift(), game = new Copier.Thrift();

    /** The world's half of a save, on the thread that made it. */
    static void world(List<Copier.Node> copies) {
        THREAD.execute(() -> {
            tidy(world, copies);
            look();
        });
    }

    /** Your game's half. */
    static void game(List<Copier.Node> copies) {
        THREAD.execute(() -> {
            tidy(game, copies);
            look();
        });
    }

    /** Nothing was made, but the memory may still be fuller than before. */
    static void watch() {
        THREAD.execute(Tidy::look);
    }

    private static void look() {
        try {
            Memory.look();
        } catch (LinkageError e) {
            // A Java that can't tell. Saves are only given up for time then, and not for memory.
        }
    }

    /** If this goes wrong the save only takes up more room: whatever was swapped already is the same as what it replaced. */
    private static void tidy(Copier.Thrift thrift, List<Copier.Node> copies) {
        try {
            thrift.next(copies);
        } catch (RuntimeException | LinkageError | VirtualMachineError e) {
            Retake.LOG.warn("Couldn't tidy a save", e);
        }
    }

    /** Waits until nothing is being tidied. Before a save is put back, because its copies mustn't change halfway through. */
    static void finish() {
        CompletableFuture.runAsync(() -> { }, THREAD).join();
    }

    /** Leaving the world: the last save isn't needed to compare with anymore, and holds on to all of it. */
    static void forget() {
        THREAD.execute(() -> {
            world = new Copier.Thrift();
            game = new Copier.Thrift();
        });
    }

    private Tidy() {
    }
}
