package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.Packet;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

/**
 * Your game in a friend's world. Time in there is theirs (see {@link Party}): this copies your game whenever they save,
 * goes back when they rewind, and stands still or slows down when theirs does. None of the keys do anything.
 *
 * <p>A save here is only your game's half of one. The world's half is in the host's game, which also remembers what you
 * were doing at that moment.
 *
 * <p>Render thread.
 */
public final class Follower {
    private static final int FULL = 20;
    /** Quiet saves are given up when the memory is this full. The host doesn't know about yours. */
    private static final double CROWDED = 0.85, FULL_UP = 0.95;

    /** The host has this mod too, and it speaks the same language. */
    private static boolean on;
    /** The host has the saves menu open. */
    private static boolean held;
    private static int rate = FULL;
    /** Everything the host could go back to, oldest first. */
    private static final Map<Integer, Save> saves = new LinkedHashMap<>();
    /** The request your game was last copied for. It stays in line until everything before it is handled. */
    private static @Nullable Packet<?> copied;
    /** The save your game is going back to, until the host carries on from it. */
    private static @Nullable Save goingBack;
    private static boolean said;

    /** What this does to your game. The tests have one that's a lot simpler. */
    static class Game {
        boolean hosting() {
            return MinecraftClient.getInstance().getServer() != null;
        }

        void answer(Packet<?> packet) {
            ClientPlayNetworkHandler handler = MinecraftClient.getInstance().getNetworkHandler();
            if (handler != null) handler.sendPacket(packet);
        }

        /** Between two worlds there's no moment to go back to. */
        boolean ready(MinecraftClient client) {
            return client.player != null && !(client.currentScreen instanceof LevelLoadingScreen) && Memory.full() < FULL_UP;
        }

        void copy(MinecraftClient client, Save save, List<Save.Pending> before) {
            Timeline.copyGame(client, save, before);
        }

        void copied(MinecraftClient client, Save save) {
            Timeline.afterCopy(client, save);
        }

        void goBack(MinecraftClient client, Save save) {
            Timeline.goBackWithHost(client, save);
        }

        void letGo(MinecraftClient client) {
            Timeline.letGo(client);
        }

        void hold() {
            MenuHold.start(MinecraftClient.getInstance());
        }
    }

    static Game game = new Game();

    static boolean on() {
        return on;
    }

    /** Whether everything stands still because the host has the saves menu open. */
    public static boolean held() {
        return held;
    }

    /** Whether what's in the open chest or bag has to stay as it is for now. */
    public static boolean handsOff(MinecraftClient client) {
        return held && client.currentScreen instanceof HandledScreen<?>;
    }

    static int rate() {
        return rate;
    }

    // ================================================================ messages, in order

    /** Whether the game has to stop here and leave the rest for the next frame, where games are copied and put back. */
    public static boolean stopsAt(Packet<?> packet) {
        if (!on) return false;
        Signal signal = Signal.of(packet);
        if (goingBack != null) return signal == Signal.GO;
        return signal == Signal.SAVE && packet != copied || signal == Signal.REWIND;
    }

    /** Whether this message is dealt with here, or thrown away because it's from before a rewind. */
    public static boolean takes(Packet<?> packet) {
        Signal signal = Signal.of(packet);
        if (signal == Signal.HELLO && Signal.value(packet) == Signal.VERSION && !game.hosting()) {
            on = true;
            answer(Signal.HI, Signal.VERSION);
            return true;
        }
        if (!on) return false;
        if (signal == null) return goingBack != null;
        int value = Signal.value(packet);
        switch (signal) {
            case BEAT, SYNC -> answer(signal, value);
            case HOLD -> {
                held = value != 0;
                if (held) game.hold();
            }
            case PACE -> rate = Math.clamp(value, 1, FULL);
            case FORGET -> forget(value);
            // Neither ever comes in the middle of a rewind, but if it did, the host would be waiting for an answer.
            case SAVE -> {
                if (goingBack != null) answer(Signal.DROPPED, value);
            }
            case REWIND -> answer(Signal.CANT, value);
            default -> { }
        }
        return true;
    }

    private static void answer(Signal signal, int value) {
        game.answer(signal.pong(value));
    }

    /** Start of every frame. */
    static void onFrame(MinecraftClient client) {
        if (!on || goingBack != null) return;
        Queue<?> waiting = Access.entries(client.getPacketApplyBatcher());
        List<Save.Pending> before = new ArrayList<>();
        for (Object entry : waiting) {
            Packet<?> packet = Access.entryPacket(entry);
            Signal signal = Signal.of(packet);
            if (signal == Signal.SAVE && packet != copied) {
                copied = packet;
                copy(client, Signal.value(packet), before);
                return;
            }
            if (signal == Signal.REWIND) {
                // Whatever came before it is handled first. If there's no way back, your game has to know all of it.
                if (!before.isEmpty() || waiting.peek() != entry) return;
                waiting.poll();
                goBack(client, Signal.value(packet));
                return;
            }
            if (signal == null) before.add(new Save.Pending(Access.entryListener(entry), packet));
        }
    }

    // ================================================================ saving

    private static void copy(MinecraftClient client, int number, List<Save.Pending> before) {
        forget(number);
        if (!game.ready(client)) {
            answer(Signal.DROPPED, number);
            return;
        }
        Save save = new Save(number, (number & Trail.QUIET) != 0);
        Saves.active.add(save);
        try {
            game.copy(client, save, before);
        } catch (RuntimeException | StackOverflowError e) {
            Retake.LOG.warn("Couldn't copy the game for the host's {}", save, e);
            drop(save);
            answer(Signal.DROPPED, number);
            return;
        }
        saves.put(number, save);
        answer(Signal.SAVED, number);
        game.copied(client, save);
        if (Memory.full() > CROWDED) makeRoom();
    }

    /** The oldest quiet one goes. The host only finds out that it's gone, and then tells your game what's different instead. */
    static void makeRoom() {
        for (Save save : saves.values()) {
            if (!save.quiet || save == goingBack) continue;
            forget(save.number);
            answer(Signal.DROPPED, save.number);
            return;
        }
    }

    private static void forget(int number) {
        Save save = saves.remove(number);
        // The one your game is going back to is still needed until it's there.
        if (save != null && save != goingBack) drop(save);
    }

    private static void drop(Save save) {
        Saves.active.remove(save);
        save.release();
    }

    // ================================================================ rewinding

    private static void goBack(MinecraftClient client, int number) {
        Save save = saves.get(number);
        if (save == null) {
            answer(Signal.CANT, number);
            return;
        }
        goingBack = save;
        said = false;
        try {
            game.goBack(client, save);
        } catch (RuntimeException | StackOverflowError e) {
            Retake.LOG.warn("Couldn't go back to the host's {}", save, e);
            goingBack = null;
            game.letGo(client);
            answer(Signal.CANT, number);
        }
    }

    static boolean goingBack() {
        return goingBack != null;
    }

    /** The saved moment is there, all drawn. Returns whether it has to stay on screen because the host isn't ready yet. */
    static boolean waits(MinecraftClient client) {
        if (goingBack == null) return false;
        if (!said) answer(Signal.BACK, goingBack.number);
        said = true;
        Object first = Access.entries(client.getPacketApplyBatcher()).peek();
        return first == null || Signal.of(Access.entryPacket(first)) != Signal.GO;
    }

    /** The host carries on. First comes what was on its way to your game at the save, and then everything new. */
    static void carryOn(MinecraftClient client, Save save) {
        Queue<?> waiting = Access.entries(client.getPacketApplyBatcher());
        waiting.poll();
        List<Object> since = new ArrayList<>(waiting);
        for (int i = 0; i < since.size(); i++) waiting.poll();
        for (Save.Pending p : save.toClient) Access.add(client.getPacketApplyBatcher(), p.listener(), p.packet());
        for (Object entry : since) Access.add(client.getPacketApplyBatcher(), Access.entryListener(entry), Access.entryPacket(entry));
        goingBack = null;
        if (!saves.containsValue(save)) drop(save);
    }

    // ================================================================ leaving

    /** While your game stands still it doesn't notice by itself that the connection is gone. */
    public static boolean hostGone(MinecraftClient client) {
        ClientPlayNetworkHandler handler = client.getNetworkHandler();
        if (!on || handler != null && handler.getConnection().isOpen()) return false;
        boolean frozen = goingBack != null;
        reset();
        if (frozen) game.letGo(client);
        return true;
    }

    static void reset() {
        on = false;
        held = false;
        rate = FULL;
        copied = null;
        if (goingBack != null) drop(goingBack);
        goingBack = null;
        for (Save save : saves.values()) drop(save);
        saves.clear();
    }

    private Follower() {
    }
}
