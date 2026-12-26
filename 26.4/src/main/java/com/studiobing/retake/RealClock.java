package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/**
 * A few things on screen are timed with the real clock instead of game ticks: toasts sliding in and out, subtitles
 * fading, the heart flash after damage, the boss bar's health catching up, the spectator menu fading, chat messages held
 * back by the Chat Delay option. Copying those times would make them jump (the save was minutes ago), so after a rewind
 * they're moved forward by however long ago the save was. Then each one is exactly as far along as it was at the save.
 * The world has one such thing too: the stopwatches of {@code /stopwatch}, see {@link Access#shiftStopwatches}.
 */
public final class RealClock {
    /** Moves every real-clock time on screen forward by {@code millis}. Their saved values must be in place first. */
    static void shift(Minecraft client, long millis) {
        if (millis == 0) return;
        Access.shiftHud(client.gui.hud, millis);
        Access.shiftChat(client.gui.chatListener(), millis);
        Access.shiftToasts(client.gui.toastManager(), millis);
        Access.shiftScreen(client.gui.screen(), millis);
        Access.shiftCounted(client, millis);
    }

    /*
     * The shimmer on enchanted things and the world border's pattern have no start time to move. They're drawn from
     * the clock itself, so they get one of their own: the real one, set back by every rewind.
     */
    private static long patternOffset;
    /** While a rewind holds the picture still, the one moment the patterns are drawn at. */
    private static @Nullable Long patternHeld;

    /** What the patterns' clock says when the real one says {@code now}. Render thread. */
    public static long pattern(long now) {
        return patternHeld != null ? patternHeld : now + patternOffset;
    }

    static void holdPatterns(long at) {
        patternHeld = at;
    }

    /** Lets the patterns move on from {@code at}. */
    static void runPatterns(long at) {
        runPatterns(at, Util.getMillis());
    }

    /** Lets the patterns move on as if they had been at {@code at} when the real clock said {@code since}. */
    static void runPatterns(long at, long since) {
        patternHeld = null;
        patternOffset = at - since;
    }

    static void movePatterns(long millis) {
        patternOffset += millis;
    }

    static void reset() {
        patternHeld = null;
        patternOffset = 0;
    }

    private RealClock() {
    }
}
