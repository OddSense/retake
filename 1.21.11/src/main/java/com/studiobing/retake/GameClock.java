package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.util.Util;

/**
 * Keeps the game's own clock and the real one side by side, because a video shows both. An empty saturation bar makes the
 * hunger icons shake in a pattern that gives away how many ticks the game has been open for, down to a single one.
 * "Jolt crackers" read that off a video, and wherever the game has run for longer or shorter than the video has, they
 * know that something was cut out.
 *
 * <p>So no time may get lost or added. A rewind sets the clock back to exactly what it was at the save, and says when that
 * was. Copying the game for a save holds it still for a moment, and it catches up on that by running a little faster,
 * so little that nobody sees it. A copy that takes long is left out in whole {@link #STEP}s instead, which the Retake
 * Cutter takes out of the video.
 */
final class GameClock {
    /**
     * Whatever the cutter takes out lasts a whole number of these, in milliseconds. It's two frames of a video with 60 a
     * second and one with 30, so the frames after a cut fall right in with the ones before it.
     */
    static final double STEP = 100 / 3.0;
    private static final long TICK_MILLIS = 50;
    /** Catching up takes this many times as long as what there is to catch up on. */
    private static final long GENTLY = 8;

    /** How far the game is behind the real clock, in milliseconds. Render thread. */
    private static long behind;
    private static long lastStep;

    static long behind() {
        return behind;
    }

    static void setBehind(long millis) {
        behind = millis;
        lastStep = Util.getMeasuringTimeMs();
    }

    /** The longest time in whole steps that fits into {@code millis}. */
    static long wholeSteps(long millis) {
        // Rounded, so that adding them up never drifts away from the real length by more than half a millisecond.
        long steps = (long) ((millis + 0.5) / STEP);
        return Math.round(steps * STEP);
    }

    /** Start of every frame, before the game looks at its clock. */
    static void onFrame(MinecraftClient client) {
        if (behind == 0) return;
        long now = Util.getMeasuringTimeMs(), step = Math.min(behind, (now - lastStep) / GENTLY);
        if (Timeline.clientFrozen || client.isPaused()) {
            lastStep = now;
            return;
        }
        if (step <= 0) return;
        lastStep = now;
        behind -= step;
        FrameTimer.leaveOut(client.getRenderTickCounter(), -step);
        RealClock.shift(client, -step);
        RealClock.movePatterns(step);
    }

    /** Ticks since the game was opened, with the part of the next one that has passed. */
    static double read(MinecraftClient client) {
        RenderTickCounter.Dynamic d = (RenderTickCounter.Dynamic) client.getRenderTickCounter();
        double ticks = Access.hudTicks(client.inGameHud);
        if (Access.counterPaused(d)) return ticks + Access.tickProgressBeforePause(d);
        return ticks + Access.tickProgress(d) + (Util.getMeasuringTimeMs() - Access.lastTimeMillis(d)) / (double) TICK_MILLIS;
    }

    /** Has the game go on from {@code ticks} right now. For a save from before it was opened, when it counted from another start. */
    static void set(MinecraftClient client, double ticks) {
        RenderTickCounter.Dynamic d = (RenderTickCounter.Dynamic) client.getRenderTickCounter();
        long now = Util.getMeasuringTimeMs();
        Access.setHudTicks(client.inGameHud, (int) ticks);
        Access.setTickProgress(d, (float) (ticks - (int) ticks));
        Access.setTickProgressBeforePause(d, (float) (ticks - (int) ticks));
        Access.setLastTimeMillis(d, now);
        Access.setTimeMillis(d, now);
        behind = 0;
    }

    private GameClock() {
    }
}
