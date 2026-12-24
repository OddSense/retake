package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import java.lang.reflect.*; import java.util.*;
import net.minecraft.client.*; import net.minecraft.client.gui.*; import net.minecraft.util.Util;

/**
 * The game's real frame timer and Retake's real clock, driven by a clock that's made up. Every frame, the counter the
 * hunger bar shakes by is compared with the video: the time that has passed, without what the notes tell the cutter to
 * take out. If the two ever drift apart, a jolt cracker could tell. The game goes into slow motion and back all the
 * while, so the video's time is also what the noted speeds make of the real one.
 */
public class ClockTest {
    static final sun.misc.Unsafe U; static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static long nanos = 5_000_000_000_123L;
    static void put(Object o, Object v) throws Exception { for (Class<?> c = o.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && f.getType().isInstance(v) && f.getType() != Object.class) { U.putObject(o, U.objectFieldOffset(f), v); return; } throw new Exception("no place for " + v.getClass() + " in " + o.getClass()); }
    /** An empty one, with everything it holds just as empty. */
    static Object empty(Class<?> c, int deep) throws Exception {
        Object o = U.allocateInstance(c);
        for (Class<?> k = c; k != Object.class; k = k.getSuperclass()) for (Field f : k.getDeclaredFields()) {
            Class<?> t = f.getType(); if (Modifier.isStatic(f.getModifiers()) || t.isPrimitive() || t.isArray()) continue;
            Object v = t == List.class ? new ArrayList<>() : t == Map.class ? new HashMap<>() : t == Set.class ? new HashSet<>() : t == Deque.class ? new ArrayDeque<>()
                    : deep > 0 && t.getName().startsWith("net.minecraft.client") && !t.isInterface() && !Modifier.isAbstract(t.getModifiers()) && !t.isEnum() && !t.isRecord() && t != Minecraft.class ? empty(t, deep - 1) : null;
            if (v != null) U.putObject(o, U.objectFieldOffset(f), v);
        }
        return o;
    }

    record Saved(FrameTimer timer, int ticks, long at, long behind, double video) { }

    static Minecraft client; static DeltaTracker.Timer timer; static Hud hud; static Field pause;
    static void frame(boolean paused) throws Exception {
        GameClock.onFrame(client);
        begin(paused);
    }
    static void begin(boolean paused) throws Exception {
        int ticks = Math.min(10, timer.advanceGameTime(Util.getMillis()));
        if (!client.isPaused()) Access.setHudTicks(hud, Access.hudTicks(hud) + ticks);
        pause.setBoolean(client, paused);
        timer.updatePauseState(paused);
    }
    static int rate = 20, changes = 0; static final ArrayDeque<long[]> noted = new ArrayDeque<>();
    /** The game's time by the notes alone, in twentieths of a nanosecond, and what it was when the last change was noted. */
    static long told; static int now = 20;
    static void pass(double millis) {
        long to = nanos + (long) (millis * 1e6);
        while (!noted.isEmpty() && noted.getFirst()[0] <= to) { long[] next = noted.removeFirst(); told += (next[0] - nanos) * now; nanos = next[0]; now = (int) next[1]; }
        told += (to - nanos) * now; nanos = to;
    }
    /** Like SlowMotion.run, with the note read like the cutter does it. */
    static void speed(int to) {
        if (to == rate) return;
        long from = SlowMotion.change(nanos, to);
        noted.removeIf(n -> n[0] >= from); noted.add(new long[]{from, to}); rate = to; changes++;
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
        Util.setTimeSource(() -> nanos); SlowMotion.takeOver(); told = Util.getNanos() * 20; long real = nanos - Util.getNanos();
        double worstTold = 0, worstWhole = 0;
        client = (Minecraft) empty(Minecraft.class, 0);
        Gui gui = (Gui) empty(Gui.class, 2); put(client, gui); hud = client.gui.hud;
        timer = new DeltaTracker.Timer(20, Util.getMillis(), f -> f); put(client, timer);
        pause = Minecraft.class.getDeclaredField("pause"); pause.setAccessible(true);
        Random r = new Random(7);
        double worst = 0, worstSettled = 0; int wrong = 0, saves = 0, rewinds = 0, menus = 0, frames = 0, checked = 0, reopened = 0;
        for (int run = 0; run < 40; run++) {
            Access.setHudTicks(hud, r.nextInt(100_000)); GameClock.setBehind(0); begin(false);
            double usual = 4 + r.nextInt(30);
            // The video's own time: the real one, minus everything the cutter is told to take out.
            double cut = 0, start = GameClock.read(client) * 50 - Util.getNanos() / 1e6;
            List<Saved> all = new ArrayList<>();
            for (int step = 0; step < 400; step++) {
                for (int n = r.nextInt(60); n >= 0; n--) {
                    pass(r.nextInt(60) == 0 ? 60 + r.nextInt(380) : usual * (0.7 + r.nextDouble() * 0.6));
                    frame(false); frames++;
                    worstTold = Math.max(worstTold, Math.abs(Util.getNanos() - told / 20.0));
                    // At the usual speed, slow motion has made the recording longer by whole steps.
                    if (now == 20) { double steps = (nanos - Util.getNanos() - real) / (1e8 / 3); worstWhole = Math.max(worstWhole, Math.abs(steps - Math.rint(steps)) * 1e8 / 3); }
                    double off = GameClock.read(client) * 50 - (Util.getNanos() / 1e6 - cut) - start;
                    worst = Math.max(worst, Math.abs(off));
                    // Behind by exactly what it still has to make up for, and never ahead.
                    if (Math.abs(off + GameClock.behind()) > 2) wrong++;
                    if (GameClock.behind() == 0) { checked++; worstSettled = Math.max(worstSettled, Math.abs(off)); if (Math.abs(off) > 2) wrong++; }
                }
                pass(usual * (0.7 + r.nextDouble() * 0.6));
                if (r.nextInt(4) == 0) { speed(rate == 20 ? 1 + r.nextInt(10) : 20); if (r.nextInt(5) == 0) { pass(r.nextInt(40)); speed(rate == 20 ? 1 + r.nextInt(10) : 20); } }
                int what = r.nextInt(10), was = rate;
                if (what < 4 || all.isEmpty()) {
                    // Like Timeline.captureClient and standStill.
                    GameClock.onFrame(client);
                    long at = Util.getMillis(); Saved save = new Saved(new FrameTimer(timer), Access.hudTicks(hud), at, GameClock.behind(), at - cut);
                    pass(r.nextInt(5) == 0 ? 30 + r.nextInt(150) : 3 + r.nextInt(30));
                    long millis = Util.getMillis() - at, gone = GameClock.wholeSteps(millis);
                    GameClock.setBehind(save.behind + millis - gone); FrameTimer.leaveOut(timer, millis);
                    if (gone > millis) wrong++;
                    cut += gone; all.add(save); saves++; begin(false);
                } else if (what < 8) {
                    // Like Timeline.rewind, whileFrozen and finishResume.
                    Saved save = r.nextInt(3) > 0 ? all.get(all.size() - 1) : all.get(r.nextInt(all.size()));
                    pass(20 + r.nextInt(600)); speed(20);
                    Access.setHudTicks(hud, save.ticks); save.timer.freezeOn(timer);
                    long last = Util.getMillis(), clock; int waits = 0;
                    do { long before = last; pass(usual * (0.7 + r.nextDouble() * 0.6)); timer.advanceGameTime(Util.getMillis()); long now = Util.getMillis(); clock = save.at + GameClock.wholeSteps(now - save.at); last = now; if (clock > before) break; } while (++waits < 50);
                    if (waits >= 20) wrong++;
                    if (Math.abs((clock - save.at) / (100 / 3.0) - Math.rint((clock - save.at) / (100 / 3.0))) > 0.02) wrong++;
                    save.timer.resumeOn(timer, clock - save.at); GameClock.setBehind(save.behind);
                    speed(was); pass(r.nextInt(12)); begin(false);
                    cut = clock - save.video; rewinds++;
                    while (all.get(all.size() - 1) != save) all.remove(all.size() - 1);
                } else if (what < 9) {
                    // Like MenuHold.onClock.
                    frame(true); speed(20); long stopped = Access.lastTimeMillis(timer);
                    for (int n = 1 + r.nextInt(200); n > 0; n--) { pass(usual); frame(true); }
                    speed(was); pass(usual); frame(false);
                    long still = Access.lastTimeMillis(timer) - stopped, gone = GameClock.wholeSteps(still);
                    GameClock.setBehind(GameClock.behind() + still - gone); cut += gone; menus++;
                } else {
                    // The game was closed and opened again in between: its counter started over.
                    double clock = GameClock.read(client); long at = Util.getMillis();
                    pass(5000 + r.nextInt(50_000)); Access.setHudTicks(hud, r.nextInt(500)); GameClock.setBehind(0);
                    long behind = Math.round(at - cut + start - clock * 50);
                    GameClock.set(client, clock); cut += Util.getMillis() - at; start -= behind; all.clear(); reopened++;
                }
            }
        }
        if (worstTold > 50_000 || worstWhole > 50_000) wrong++;
        System.out.println(String.format(Locale.ROOT, "DRYCLOCK %d wrong, %d frames, %d saves, %d rewinds, %d menus, %d reopened, %d changes of speed: never off by more than %.2f ms once it's caught up, %.1f ms before that, %.4f ms from what's noted, %.4f ms from whole steps",
                wrong, frames, saves, rewinds, menus, reopened, changes, worstSettled, worst, worstTold / 1e6, worstWhole / 1e6));
    }
}
