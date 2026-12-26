package com.studiobing.retake;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The way here: every save that led up to right now. The game makes quiet ones by itself all the time, so there's always
 * one from as long ago as the Rewind Seconds key goes back. The ones from too long ago are let go again.
 *
 * <p>Seconds are counted the way a finished video has them: not while the game is paused, slower in slow motion, and
 * going on from the save after a rewind. So pressing the key twice goes back twice as far, past the takes thrown away.
 * The time you're dead doesn't count either: on the death screen it goes back that long before you died.
 *
 * <p>Render thread, except where it says otherwise.
 */
final class Trail {
    private static final int TICKS_A_SECOND = 20;
    /** So many quiet saves are made in the time the key goes back, which puts it at most a thirtieth of that off. */
    private static final int STEPS = 15;
    /** They're never closer together than this many ticks, or they'd do nothing but cost time. */
    private static final int CLOSEST = 10;
    /** At least this many seconds are kept, so a short step back can be taken many times in a row. */
    private static final int LEAST_SECONDS = 15;
    /** Right after joining the game has enough to do, and the first copies are slow until {@link WarmUp} is through. */
    private static final int WAIT_TICKS = 40, LONGEST_WAIT_TICKS = 400;

    /** The newest save on the way here. Each one knows the one before it. */
    private static @Nullable Save last;
    /** Every quiet save there is. */
    private static final List<Save> quiet = new ArrayList<>();
    private static int sinceJoined;
    /** If one can't be made, the next one can't either, most likely. Trying that every tick would be worse than having none. */
    private static final int WAIT_AFTER_FAILURE_TICKS = 200;
    private static int waitLonger;
    private static int made;

    // ================================================================ making them

    static void joined() {
        sinceJoined = 0;
        waitLonger = 0;
    }

    /** For how many ticks you were dead since the last save. */
    private static double missed;
    /** When that was looked at last, or null if you weren't. */
    private static @Nullable Double missedUntil;

    /**
     * End of every tick of your game.
     *
     * @param now whether you're dead or see a loading screen. There are no saves of that, so if it counted, the key would do
     *            nothing at all once it was longer than the key goes back
     */
    static void missing(boolean now) {
        double clock = Side.here.clock();
        if (missedUntil != null) missed += Math.max(0, clock - missedUntil);
        missedUntil = now ? clock : null;
    }

    private static void missedNothing() {
        missed = 0;
        missedUntil = null;
    }

    /** This one couldn't be copied. */
    static void failed(Save save) {
        if (save.quiet) waitLonger = WAIT_AFTER_FAILURE_TICKS;
    }

    /**
     * End of every tick of your game, or of the world on a server.
     *
     * @param practiced whether copying is as fast by now as it's going to be
     * @return whether it's time for the next one
     */
    static boolean due(boolean practiced) {
        if (sinceJoined < LONGEST_WAIT_TICKS && (++sinceJoined < WAIT_TICKS || !practiced)) return false;
        if (waitLonger > 0) {
            waitLonger--;
            return false;
        }
        // Without a key there's nothing to make them for.
        return Moderator.hasSecondsKey() && (last == null || Side.here.clock() - last.at >= spacing());
    }

    /** Marks the number of a quiet save. */
    static final int QUIET = 0x8000;

    /** A number for the next one. The real ones count from the other end, and never get this far. */
    static int nextNumber() {
        return QUIET | made++ & QUIET - 1;
    }

    /** Ticks from one to the next. On a slow computer, a friend's included, or in a huge world, they're further apart. */
    static double spacing() {
        return Math.max(Math.max(CLOSEST, Moderator.rewindSeconds() * TICKS_A_SECOND / (double) STEPS), Cost.ticksApart());
    }

    // ================================================================ keeping them

    /** This save was just made. */
    static void add(Save save) {
        save.comesAfter(last, missed);
        missed = 0;
        last = save;
        if (save.quiet) quiet.add(save);
        letGo();
        moveOut();
    }

    /** Never while going back, or it could be the very save the world is about to be put back to. */
    private static void moveOut() {
        if (room != LEAST_ROOM && !quiet.isEmpty() || Memory.full() <= Memory.NEARLY_FULL || Memory.news() == seen) return;
        seen = Memory.news();
        Saves.moveOut();
    }

    private static int seen;

    /** So often somebody looks whether there's still enough memory, even if no save is made for hours. */
    private static final int WATCH_TICKS = 600;
    private static int sinceWatched;

    /** End of every tick. Every save there is goes on writing down what changes, and on a server that can go on for days. */
    static void watch() {
        if (++sinceWatched < WATCH_TICKS) return;
        sinceWatched = 0;
        Tidy.watch();
        if (Moderator.nobody()) {
            // There's no key anymore that could go back to one of these.
            for (Save save : quiet) release(save);
            quiet.clear();
            last = null;
        }
        letGo();
        moveOut();
        Saves.moveOutFar();
    }

    /** The game goes on from this save, whether it's a quiet one or not. */
    static void goBackTo(Save save) {
        last = save;
        missedNothing();
        letGo();
    }

    static void clear() {
        last = null;
        missedNothing();
        for (Save save : quiet) release(save);
        quiet.clear();
        room = 1;
        Cost.report();
    }

    /** Lets go of every quiet save the key can't get to anymore. */
    private static void letGo() {
        makeRoom();
        double back = Moderator.rewindSeconds() * TICKS_A_SECOND + spacing();
        Set<Save> keep = Collections.newSetFromMap(new IdentityHashMap<>());
        // Twice as far as the key goes, so it still has somewhere to go when it's pressed again.
        keep(last, Math.max(back * 2, LEAST_SECONDS * TICKS_A_SECOND), keep);
        // After Rewind, a few seconds more is what you'd want next.
        keep(Saves.current(), back, keep);
        quiet.removeIf(save -> {
            if (keep.contains(save)) return false;
            release(save);
            return true;
        });
        // Whatever stays mustn't hang on to the ones that were in between.
        keep.forEach(Save::before);
        Saves.all.forEach(Save::before);
    }

    private static void keep(@Nullable Save from, double ticks, Set<Save> keep) {
        double missed = 0;
        for (Save save = from; save != null && from.at - save.at - missed <= ticks * room; save = save.before()) {
            keep.add(save);
            missed += save.missed();
        }
    }

    private static void release(Save save) {
        Saves.active.remove(save);
        save.release();
    }

    /** How much of what should be kept is, from 0 to 1. Less if the memory gets full. */
    private static double room = 1;
    private static final double FULL = 0.85, ROOMY = 0.7, LEAST_ROOM = 0.1;

    /** Flying far, for one, leaves lots of land behind that only these saves still need. The game needs the memory more. */
    private static void makeRoom() {
        double full = Memory.full();
        double now = full > FULL ? Math.max(LEAST_ROOM, room * 0.8) : full < ROOMY ? Math.min(1, room * 1.05) : room;
        if (now < room && room == 1) Retake.LOG.info("The memory is {}% full, so fewer quiet saves are kept", Math.round(full * 100));
        room = now;
    }

    // ================================================================ going back

    /** The key was pressed, here or in the game of a friend who's the moderator. Which save that goes to, once it does. */
    static Supplier<@Nullable Save> back() {
        int seconds = Moderator.rewindSeconds();
        double now = Side.here.clock(), back = seconds * TICKS_A_SECOND;
        return () -> {
            Save save = closest(last, now - missed - back, spacing());
            if (save != null) Retake.LOG.info("Rewind by {} seconds: to {} from {} seconds ago", seconds, save,
                    Math.round((now - save.at) * 100 / TICKS_A_SECOND) / 100.0);
            return save;
        };
    }

    /**
     * The save closest to {@code at} on the way to {@code from}, leaving out the time you were dead in between. If they don't go back that far it's the oldest, but never one
     * from further back than asked, because what's thrown away then is gone for good. And never one from before somebody came
     * in, who'd have to leave again. That has to be picked in the menu.
     *
     * <p>A friend who's the moderator has no copy of those from a loading screen. In your own game there wouldn't even be a save
     * then, so those only count if there's nothing else.
     */
    static @Nullable Save closest(@Nullable Save from, double at, double spacing) {
        Save seamless = closest(from, at, spacing, true);
        return seamless != null ? seamless : closest(from, at, spacing, false);
    }

    private static @Nullable Save closest(@Nullable Save from, double at, double spacing, boolean seamless) {
        Save best = null;
        double off = 0, missed = 0;
        for (Save save = from; save != null; missed += save.missed(), save = save.before()) {
            if (!Party.allThere(save)) break;
            if (!save.complete()) continue;
            double later = save.at + missed - at;
            if (later < -spacing) break;
            if (best != null && Math.abs(later) >= off || seamless && !Party.moderatorHas(save)) continue;
            best = save;
            off = Math.abs(later);
        }
        return best;
    }

    // ================================================================ what they cost

    /** How long the game stands still for quiet saves. */
    static final class Cost {
        /** For every millisecond the picture stands still, they have to be this many ticks apart. The world has more time to spare. */
        private static final double PICTURE = 4, WORLD = 0.5;
        private static final int SMOOTH = 8;
        /** No more than this counts for a friend's game. On a server full of players, one of them always has a slow computer. */
        private static final double MOST_FOR_FRIENDS = 25;
        private static double picture, world, pictureSum, worldSum, pictureMost, worldMost;
        private static int count;

        static void add(long pictureNanos, long worldNanos) {
            double p = pictureNanos / 1e6, w = worldNanos / 1e6;
            picture += (p - picture) / SMOOTH;
            world += (w - world) / SMOOTH;
            pictureSum += p;
            worldSum += w;
            pictureMost = Math.max(pictureMost, p);
            worldMost = Math.max(worldMost, w);
            if (++count == 500) report();
        }

        static double ticksApart() {
            return Math.max(Math.max(picture, Math.min(Party.slowest(), MOST_FOR_FRIENDS)) * PICTURE, world * WORLD);
        }

        /** Now and then in the log, because nobody should ever notice them otherwise. */
        static void report() {
            if (count == 0) return;
            Retake.LOG.info(String.format(java.util.Locale.US, "%d quiet saves: the picture stood still for %.1f ms each (%.1f at most), the world for %.1f (%.1f at most). %d kept, memory %d%% full",
                    count, pictureSum / count, pictureMost, worldSum / count, worldMost, quiet.size(), Math.round(Memory.full() * 100)));
            count = 0;
            pictureSum = worldSum = pictureMost = worldMost = 0;
        }

        private Cost() {
        }
    }

    private Trail() {
    }
}
