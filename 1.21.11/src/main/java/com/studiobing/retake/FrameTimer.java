package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.render.RenderTickCounter;

/**
 * The frame timer (how far between two ticks each frame is drawn). Saved so that the frozen frame is drawn at exactly
 * the in-between point of the saved frame, and so that the first frame after resuming is spaced from it the way the
 * next frame would have been.
 */
public final class FrameTimer {
    private final float dynamicDeltaTicks, tickProgress, fixedDeltaTicks, tickProgressBeforePause;
    private final long lastTimeMillis, timeMillis;
    private final boolean paused;

    FrameTimer(RenderTickCounter counter) {
        RenderTickCounter.Dynamic d = (RenderTickCounter.Dynamic) counter;
        dynamicDeltaTicks = Access.dynamicDeltaTicks(d);
        tickProgress = Access.tickProgress(d);
        fixedDeltaTicks = Access.fixedDeltaTicks(d);
        tickProgressBeforePause = Access.tickProgressBeforePause(d);
        lastTimeMillis = Access.lastTimeMillis(d);
        timeMillis = Access.timeMillis(d);
        paused = Access.counterPaused(d);
    }

    /** Leaves out the last {@code millis}, so the next frame follows the last one as if they had never passed. */
    static void leaveOut(RenderTickCounter counter, long millis) {
        RenderTickCounter.Dynamic d = (RenderTickCounter.Dynamic) counter;
        Access.setLastTimeMillis(d, Access.lastTimeMillis(d) + millis);
        Access.setTimeMillis(d, Access.timeMillis(d) + millis);
    }

    /** Holds the timer on the saved frame's in-between point for as long as the game stays frozen. */
    void freezeOn(RenderTickCounter counter) {
        RenderTickCounter.Dynamic d = (RenderTickCounter.Dynamic) counter;
        Access.setTickProgressBeforePause(d, paused ? tickProgressBeforePause : tickProgress);
        Access.setCounterPaused(d, true);
    }

    /** Puts the timer back as it was at the save, moved forward in time by how long the game was frozen. */
    void resumeOn(RenderTickCounter counter, long shiftMillis) {
        RenderTickCounter.Dynamic d = (RenderTickCounter.Dynamic) counter;
        Access.setDynamicDeltaTicks(d, dynamicDeltaTicks);
        Access.setTickProgress(d, tickProgress);
        Access.setFixedDeltaTicks(d, fixedDeltaTicks);
        Access.setTickProgressBeforePause(d, tickProgressBeforePause);
        Access.setLastTimeMillis(d, lastTimeMillis + shiftMillis);
        Access.setTimeMillis(d, timeMillis + shiftMillis);
        Access.setCounterPaused(d, paused);
    }
}
