package com.studiobing.retake;

import com.google.gson.JsonArray;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Notes which way the camera pointed in every frame around the start and end of slow motion. The Retake Cutter finds the
 * same movement in the picture, and then knows to the frame where in a recording the game got slower. In one with rewinds
 * it can tell from those, but without any there's nothing else to go by.
 */
final class Turns {
    private static final long BEFORE = 1_000_000_000L, AFTER = 3_000_000_000L;
    private static final int FRAMES_A_LINE = 60;

    /** When a frame was made, and where the camera pointed in it, in degrees. */
    private record Look(long real, float yaw, float pitch) {
    }

    /** Frames from the last second that aren't written down yet. */
    private static final ArrayDeque<Look> LAST = new ArrayDeque<>();
    private static long frame;
    private static long writeUntil;

    /**
     * Start of every frame.
     *
     * @param changed whether the game just got slower or faster
     * @param held    whether the picture is one that gets cut out
     */
    static void onFrame(MinecraftClient client, long now, boolean changed, boolean held) {
        if (client.world == null) {
            LAST.clear();
            frame = 0;
            writeUntil = 0;
            return;
        }
        // The camera still is where the frame before this one was drawn from.
        Camera camera = client.gameRenderer.getCamera();
        if (frame != 0 && !held) LAST.add(new Look(frame, camera.getYaw(), camera.getPitch()));
        frame = held ? 0 : now;
        if (changed) writeUntil = now + AFTER;
        if (now < writeUntil) {
            if (LAST.size() >= FRAMES_A_LINE) write();
        } else if (writeUntil != 0) {
            writeUntil = 0;
            write();
        } else {
            while (!LAST.isEmpty() && LAST.getFirst().real < now - BEFORE) LAST.removeFirst();
        }
    }

    private static void write() {
        if (LAST.isEmpty()) return;
        List<Look> looks = new ArrayList<>(LAST);
        LAST.clear();
        long start = looks.getFirst().real;
        JsonArray turns = new JsonArray();
        for (Look look : looks) {
            // Microseconds, and thousandths of a degree.
            turns.add((look.real - start) / 1000);
            turns.add(Math.round(look.yaw * 1000));
            turns.add(Math.round(look.pitch * 1000));
        }
        TakeLog.turned(start, turns);
    }

    private Turns() {
    }
}
