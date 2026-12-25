package com.studiobing.retake;

import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.ServerState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.integrated.IntegratedServer;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Java runs code many times slower the first times it's used, so the first save and rewind used to be the worst ones.
 * Shortly after joining, this practices on a background thread: it copies the real game over and over and throws the
 * copies away. It only reads; putting values back is practiced on made-up objects.
 */
final class WarmUp {
    private static final int WAIT_TICKS = 40;
    private static final long PRACTICE_NANOS = 2_000_000_000L;
    private static int ticksLeft = -1;
    /** Once is enough: what the game learned stays until it's closed. */
    private static volatile boolean done;

    static boolean done() {
        return done;
    }

    static void joined() {
        ticksLeft = WAIT_TICKS;
    }

    static void tick(MinecraftClient client) {
        if (ticksLeft < 0 || ticksLeft-- > 0) return;
        IntegratedServer server = client.getServer();
        if (server == null && !Follower.on()) return;
        List<Consumer<Copier.Capture>> targets = new ArrayList<>(ClientState.everything(client));
        if (server == null) {
            start(targets);
            return;
        }
        Thumbnails.practice(client);
        server.execute(() -> {
            targets.addAll(ServerState.everything(server));
            start(targets);
        });
    }

    private static void start(List<Consumer<Copier.Capture>> targets) {
        Thread t = new Thread(() -> practice(targets), "Retake warm-up");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void practice(List<Consumer<Copier.Capture>> targets) {
        Hitches.warmUp();
        long end = System.nanoTime() + PRACTICE_NANOS;
        do {
            Copier.Capture capture = new Copier.Capture(8192);
            for (Consumer<Copier.Capture> target : targets) {
                try {
                    target.accept(capture);
                } catch (RuntimeException | StackOverflowError ignored) {
                    // The game keeps running meanwhile, so a list can change mid-read. The copy is thrown away anyway.
                }
                if (System.nanoTime() > end) break;
            }
            try {
                Thread.sleep(20); // leave the game some room
            } catch (InterruptedException e) {
                return;
            }
        } while (System.nanoTime() < end);

        for (int i = 0; i < 3000; i++) {
            Dummy d = new Dummy(8);
            Copier.Node node = new Copier.Capture().root(d);
            d.scramble();
            new Copier.Restore().root(node);
        }
        List<Dummy> many = new ArrayList<>();
        for (int i = 0; i < 100; i++) many.add(new Dummy(4));
        for (int i = 0; i < 100; i++) Together.capture(many, i % 2 == 0);
        done = true;
    }

    /** One of everything the copier can put back. */
    private static final class Dummy {
        boolean z = true;
        byte b = 1;
        short s = 2;
        char c = 'c';
        int i = 3;
        long j = 4;
        float f = 5;
        double d = 6;
        final int[] numbers = {1, 2, 3};
        final List<Object> list = new ArrayList<>();
        final Map<Object, Object> map = new HashMap<>();
        final Object[] array = new Object[4];
        @Nullable Dummy child;

        Dummy(int depth) {
            for (int k = 0; k < 4; k++) {
                list.add("a" + k);
                map.put("k" + k, k);
                array[k] = k;
            }
            if (depth > 0) child = new Dummy(depth - 1);
        }

        void scramble() {
            i = 0;
            d = 0;
            numbers[0] = 9;
            list.removeLast();
            map.clear();
            array[1] = null;
            if (child != null) child.scramble();
            child = null;
        }
    }

    private WarmUp() {
    }
}
