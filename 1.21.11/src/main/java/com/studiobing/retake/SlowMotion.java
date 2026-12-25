package com.studiobing.retake;

import com.studiobing.retake.state.SoundState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.TimeSupplier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;

/**
 * Slows the whole game down, so there's time to land something hard. The Retake Cutter speeds those parts up again.
 *
 * <p>The game's own {@code /tick rate} would leave a lot at full speed: sounds, the shimmer on enchanted things, messages
 * in the corner, boss bars. Sped up afterward, all of those would be too fast. But everything in the game reads the same
 * clock, so that clock is what's slowed down here, and what's left is the pitch of the sounds. In the game's own time
 * nothing ever happens. It has no jumps, and a tick is as long as it always was.
 *
 * <p>Friends in the world slow down with it. A game with this mod does all of this too, and any other one at least takes its
 * ticks as slowly (see {@link Party}).
 *
 * <p>So there are two times. <b>Game time</b> is what {@link Util} tells everyone, this mod included. <b>Real time</b> is
 * what a recording runs on, and only the notes for the cutter are in it.
 */
public final class SlowMotion {
    /** The game's usual tick rate. */
    private static final int FULL = 20;
    /** The tick rates there are to choose from. */
    public static final int FASTEST = 10, SLOWEST = 1;

    /** From {@code real} on, when the game's clock said {@code game}, it runs at {@code rate} instead of 20. All in nanoseconds. */
    private record Pace(long real, long game, int rate) {
        long game(long at) {
            return game + (at - real) * rate / FULL;
        }

        long real(long at) {
            return real + (at - game) * FULL / rate;
        }
    }

    /** The last few, oldest first. The last one may not have begun yet. Read by every thread. */
    private static volatile Pace[] paces = {new Pace(0, 0, FULL)};
    private static final int REMEMBERED = 8;
    /** Every thread has to know about a change before it happens, or one of them could see the time go back a little. */
    private static final long SOON = 1_000_000;

    /** The clock the game had before. */
    private static volatile TimeSupplier.@Nullable Nanoseconds clock;
    private static boolean on;
    private static boolean slowed;

    static void toggle() {
        on = !on;
    }

    static void off() {
        on = false;
    }

    /** How fast the game is going right now, 1 being the usual. Any thread. */
    public static float speed() {
        TimeSupplier.Nanoseconds own = clock;
        return own == null ? 1 : at(own.getAsLong()).rate / (float) FULL;
    }

    /** Whether this frame is one in slow motion. Not while the saves menu is open, for one. Render thread. */
    public static boolean slowed() {
        return slowed;
    }

    /** The time a real clock shows, in milliseconds. For what goes by how fast someone is, and not the game. */
    public static long realMillis() {
        TimeSupplier.Nanoseconds own = clock;
        return own == null ? Util.getMeasuringTimeMs() : own.getAsLong() / 1_000_000;
    }

    /** Render thread, start of every frame, after everything that can stop the game or let it go on. */
    static void onFrame(MinecraftClient client) {
        if (clock == null) takeOver();
        // Whatever gets cut out anyway doesn't have to take longer than it does.
        boolean held = client.world == null || Timeline.clientFrozen || MenuHold.on() || Curtain.up() || Checker.active();
        // In a friend's world it's up to them.
        int wanted = !Party.inCharge(client) ? Follower.rate() : on ? Settings.slowTickRate() : FULL;
        int rate = held ? FULL : wanted;
        slowed = rate != FULL;
        boolean changed = rate != paces[paces.length - 1].rate;
        if (changed) run(client, rate);
        Turns.onFrame(client, clock.getAsLong(), changed, held);
    }

    static void takeOver() {
        TimeSupplier.Nanoseconds own = Util.nanoTimeSupplier;
        clock = own;
        Util.nanoTimeSupplier = () -> {
            long real = own.getAsLong();
            return at(real).game(real);
        };
    }

    private static void run(MinecraftClient client, int rate) {
        long now = clock.getAsLong(), from = change(now, rate);
        TakeLog.speed(rate, from);
        Party.pace(rate);
        SoundState.changeSpeed(client, from - now);
    }

    /** Returns when it happens, which is a moment from {@code now}. Both in real time. */
    static long change(long now, int rate) {
        long from = now + SOON;
        Pace before = at(from);
        if (rate == FULL) from += untilWhole(from - before.game(from), before.rate);
        // One that hasn't begun yet never will.
        long begins = from;
        Pace[] kept = Arrays.stream(paces).filter(p -> p.real < begins).toArray(Pace[]::new);
        Pace[] next = Arrays.copyOfRange(kept, Math.max(0, kept.length + 1 - REMEMBERED), kept.length + 1);
        next[next.length - 1] = new Pace(from, before.game(from), rate);
        paces = next;
        return from;
    }

    /**
     * Going back to the usual speed waits for the right moment, a few hundredths of a second at most. Slow motion makes a
     * recording longer than what happened in it, and if that's by whole frames, the ones after it fall right in with the
     * ones before it. The cutter can leave them as they are then.
     *
     * @param longer how much longer it is by now
     */
    private static long untilWhole(long longer, int rate) {
        double step = GameClock.STEP * 1e6;
        return Math.round((Math.ceil(longer / step) * step - longer) * FULL / (FULL - rate));
    }

    private static Pace at(long real) {
        Pace[] all = paces;
        int i = all.length - 1;
        while (i > 0 && all[i].real > real) i--;
        return all[i];
    }

    // ================================================================ from game time to real time

    /** When it really was that the game's clock said {@code game}, for a moment that isn't long ago. */
    static long real(long game) {
        Pace[] all = paces;
        int i = all.length - 1;
        while (i > 0 && all[i].game > game) i--;
        return all[i].real(game);
    }

    /** How long ago that really was, in milliseconds. */
    static long realMillisSince(long game) {
        return (real(Util.getMeasuringTimeNano()) - real(game)) / 1_000_000;
    }

    /** The frame counter in F3 counts for one second of the game. It should say what it would for a real one. */
    public static int framesASecond(int counted) {
        long now = Util.getMeasuringTimeNano(), second = 1_000_000_000;
        return (int) (counted * second / Math.max(1, real(now) - real(now - second)));
    }

    private SlowMotion() {
    }
}
