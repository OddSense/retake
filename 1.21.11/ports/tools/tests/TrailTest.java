package com.studiobing.retake;

import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.state.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/**
 * Going back by seconds. First hours of play on a made up clock, with rewinds of both kinds, real saves, deleted ones,
 * slow computers and the slider being moved: does the key always land where it should, and is everything else let go of?
 * Then things that change at random, copied over and over with the copies sharing what's the same: is every single one of
 * them still what it was?
 */
public class TrailTest {
    static final sun.misc.Unsafe U = ClockTest.U;
    static int wrong;
    static final Map<String, Integer> KINDS = new HashMap<>();
    /** Says the first few of each kind. */
    static void check(boolean right, String what) { if (right) return; wrong++; if (KINDS.merge(what.replaceAll("[-0-9.]+", ""), 1, Integer::sum) < 5) System.out.println("WRONG " + what); }
    static Object f(Class<?> c, String n) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); return f.get(null); }

    // ================================================================ the trail

    static Object server, game;
    static double now;
    /** Every save that really led here, whether the mod still has it or not. */
    static List<Save> path = new ArrayList<>();
    static List<Save> quiet;
    /** Everything from here on has to be there still, in ticks. What was too long ago once is gone for good, however far the slider is moved after. */
    static double sure;
    static double far() { return Math.max(2 * (Settings.rewindSeconds() * 20 + Trail.spacing()), 300); }

    static Save made(boolean isQuiet) throws Exception {
        Save save = isQuiet ? new Save(Trail.nextNumber(), true) : Saves.create();
        save.server = (ServerState) server; save.client = (ClientState) game; save.toServerDone = true; save.at = now;
        Saves.active.add(save);
        if (!isQuiet) U.putObject(U.staticFieldBase(CURRENT), U.staticFieldOffset(CURRENT), save);
        Trail.add(save); path.add(save); apart.put(save, Trail.spacing()); sure = Math.max(sure, now - far());
        return save;
    }
    static final Map<Save, Double> apart = new WeakHashMap<>();
    static Field CURRENT, BEFORE;
    /** What a rewind does to the clock and the trail. */
    static void back(Save save, Map<Save, List<Save>> paths) { Trail.goBackTo(save); now = save.at; path = new ArrayList<>(paths.get(save)); sure = Math.max(sure, now - far()); }

    static void trail() throws Exception {
        server = U.allocateInstance(ServerState.class); game = U.allocateInstance(ClientState.class);
        CURRENT = Saves.class.getDeclaredField("current"); quiet = (List<Save>) f(Trail.class, "quiet"); BEFORE = Save.class.getDeclaredField("before"); BEFORE.setAccessible(true);
        Random r = new Random(7); int rewinds = 0, twice = 0, most = 0, saves = 0, short_ = 0; double worst = 0, ten = 0, further = 0; long played = 0; int stars = 0, wasSlow = 0;
        for (int world = 0; world < 600; world++) {
            now = r.nextInt(100000) + r.nextDouble(); path = new ArrayList<>(); Map<Save, List<Save>> paths = new IdentityHashMap<>();
            int seconds = world == 0 ? 10 : 1 + r.nextInt(30); Settings.setRewindSeconds(seconds); sure = now; double wait = -1; boolean slow = false;
            for (int tick = 0; tick < 20 * 60 * 20; tick++) {
                now += 1 + (r.nextInt(400) == 0 ? r.nextInt(8) : 0); played++;
                // Asked for at the end of a tick, there one to three ticks later.
                if (wait < 0 && (path.isEmpty() || now - path.getLast().at >= Trail.spacing())) wait = now + r.nextInt(3);
                if (wait >= 0 && now >= wait) { paths.put(made(true), null); paths.put(path.getLast(), List.copyOf(path)); wait = -1; saves++; }
                if (r.nextInt(900) == 0) { Save s = made(false); paths.put(s, List.copyOf(path)); wait = -1; }
                if (r.nextInt(4000) == 0 && Saves.all.size() > 1) { Save gone = Saves.all.get(r.nextInt(Saves.all.size())); Saves.all.remove(gone); Saves.active.remove(gone); gone.release(); }
                if (r.nextInt(5000) == 0) { seconds = 1 + r.nextInt(30); Settings.setRewindSeconds(seconds); }
                if (r.nextInt(6000) == 0) { slow = !slow; for (int i = 0; i < 60; i++) Trail.Cost.add(slow ? 9_000_000 : 1_000_000, slow ? 40_000_000 : 5_000_000); }
                // The star: back to a real save, even one from a take that was thrown away.
                Save star = Saves.current();
                if (r.nextInt(1500) == 0 && star != null && star.complete()) { back(star, paths); wait = -1; sure = now - 1; if (path.size() > 1 && path.get(path.size() - 2).complete()) stars++; }
                if (!path.isEmpty() && r.nextInt(700) == 0) {
                    // Sometimes a few times in a row. The second time always has to work, if the game has been going for long enough.
                    boolean full = now - path.getFirst().at > far() + 40 && sure <= path.getLast().at - far() + 1 && !slow;
                    for (int press = 1, times = 1 + r.nextInt(3); press <= times; press++) {
                        double at = now - seconds * 20, spacing = Trail.spacing(); Save best = null;
                        for (Save s : path) if (s.complete() && s.at >= at - spacing && (best == null || Math.abs(s.at - at) <= Math.abs(best.at - at))) best = s;
                        Save to = Trail.closest(path.getLast(), at, spacing);
                        check(to == best && to != null, "not the closest: " + (to == null ? 0 : to.at) + " but there's " + (best == null ? 0 : best.at));
                        check(to.at >= at - spacing, "further back than asked");
                        double off = to.at - at; further = Math.max(further, -off / 20); boolean enough = at - spacing >= sure && path.getFirst().at <= at;
                        if (enough || full && press < 3) {
                            rewinds++; if (press == 2) twice++; if (!slow) worst = Math.max(worst, Math.abs(off) / seconds / 20); if (seconds == 10 && !slow) ten = Math.max(ten, Math.abs(off) / 20);
                            // Where a real save was deleted there's a hole, twice as long as usual.
                            boolean hole = false; for (Save s : path) hole |= !s.quiet && !s.complete() && Math.abs(s.at - at) < spacing + 12;
                            // While the slider was further right they were made further apart.
                            for (Save s : path) if (Math.abs(s.at - at) < 60) spacing = Math.max(spacing, apart.get(s));
                            check(Math.abs(off) <= (spacing + 12) / (hole ? 1 : 2) || slow || wasSlow > 0, seconds + " seconds back, off by " + off / 20 + ", spacing " + spacing + ", press " + press + (full ? ", full" : ""));
                        } else short_++;
                        back(to, paths); wait = -1; now += r.nextDouble();
                    }
                }
                wasSlow = slow ? 1500 : Math.max(0, wasSlow - 1);
                most = Math.max(most, quiet.size());
                if (tick % 97 == 0) {
                    for (Save s : quiet) check(s.complete() && Saves.active.contains(s), "one that's kept was let go of");
                    int kept = 0; for (Save s : Saves.active) if (s.quiet) kept++;
                    check(kept == quiet.size(), kept + " still recording, " + quiet.size() + " kept");
                    check(quiet.size() <= 90, quiet.size() + " kept");
                    // Nothing hangs on to what's gone: the way back is as short as what's kept.
                    int links = 0; if (!path.isEmpty()) for (Save s = path.getLast(); s != null; s = (Save) BEFORE.get(s)) links++;
                    check(links <= quiet.size() + Saves.all.size() + 1, links + " links");
                }
            }
            Trail.clear(); Saves.clear(); check(Saves.active.isEmpty() && quiet.isEmpty(), "something's left after leaving the world");
            for (int i = 0; i < 60; i++) Trail.Cost.add(1_000_000, 5_000_000);
        }
        Settings.setRewindSeconds(10);
        System.out.printf(Locale.US, "DRYTRAIL %d hours, %d quiet saves, %d rewinds with enough behind them (%d right after another one), at most %.2f s off with 10 seconds and %.0f%% with any, never more than %.2f s further back than asked, %d with less behind them, never more than %d kept%n", played / 72000, saves, rewinds, twice, ten, worst * 100, further, short_, most);
        check(rewinds > 3000 && twice > 1000 && short_ > 1000, "too few tried");
    }

    // ================================================================ sharing

    static final IdentityHashMap<Object, Integer> NAMES = new IdentityHashMap<>();
    static int name(Object o) { return NAMES.computeIfAbsent(o, x -> NAMES.size()); }
    /** Everything in it as text, with which object is which. */
    static void dump(Object o, StringBuilder to, Set<Object> seen) {
        if (o == null || o instanceof Number && !(o instanceof AtomicInteger) || o instanceof String) { to.append(o).append(','); return; }
        to.append('#').append(name(o)); if (!seen.add(o)) return; to.append(o.getClass().getSimpleName().charAt(0));
        switch (o) {
            case int[] a -> to.append(Arrays.toString(a));
            case Object[] a -> { to.append('['); for (Object x : a) dump(x, to, seen); to.append(']'); }
            case Map<?, ?> m -> { to.append('{'); for (Object k : new TreeSet<>(m.keySet())) { to.append(k).append('='); dump(m.get(k), to, seen); } to.append('}'); }
            case Collection<?> c -> { to.append('('); for (Object x : c) dump(x, to, seen); to.append(')'); }
            case AtomicInteger a -> to.append(a.get());
            case AtomicReference<?> a -> { to.append('<'); dump(a.get(), to, seen); to.append('>'); }
            case org.apache.commons.lang3.mutable.MutableLong l -> to.append(l.longValue());
            default -> throw new IllegalStateException(o.getClass().getName());
        }
    }
    static String dump(Object o) { StringBuilder s = new StringBuilder(); dump(o, s, Collections.newSetFromMap(new IdentityHashMap<>())); return s.toString(); }

    static Object fresh(Random r, List<Object> all, int deep) {
        Object o = switch (r.nextInt(deep <= 0 ? 4 : 8)) {
            case 0 -> new int[]{r.nextInt(9), r.nextInt(9), r.nextInt(9)};
            case 1 -> new AtomicInteger(r.nextInt(9));
            case 2 -> new org.apache.commons.lang3.mutable.MutableLong(r.nextInt(9));
            case 3 -> new AtomicReference<>("t" + r.nextInt(9));
            case 4 -> { Object[] a = new Object[4]; for (int i = 0; i < 4; i++) a[i] = value(r, all, deep - 1); yield a; }
            case 5 -> { Map<Integer, Object> m = new HashMap<>(); for (int i = 0; i < 4; i++) m.put(r.nextInt(12), value(r, all, deep - 1)); yield m; }
            case 6 -> { List<Object> l = new LinkedList<>(); for (int i = 0; i < 3; i++) l.add(value(r, all, deep - 1)); yield l; }
            default -> { List<Object> l = new ArrayList<>(); for (int i = 0; i < 4; i++) l.add(value(r, all, deep - 1)); yield l; }
        };
        all.add(o); return o;
    }
    /** Something new, or something that's already in there somewhere, even further up. */
    static Object value(Random r, List<Object> all, int deep) { int k = r.nextInt(10); return k < 3 ? (Object) r.nextInt(100) : k < 4 && !all.isEmpty() ? all.get(r.nextInt(all.size())) : fresh(r, all, deep); }
    static void change(Random r, List<Object> all) {
        switch (all.get(r.nextInt(all.size()))) {
            case int[] a -> a[r.nextInt(3)] = r.nextInt(9);
            case AtomicInteger a -> a.set(r.nextInt(9));
            case org.apache.commons.lang3.mutable.MutableLong l -> l.setValue(r.nextInt(9));
            case AtomicReference a -> a.set(r.nextInt(3) == 0 ? value(r, all, 1) : "t" + r.nextInt(9));
            case Object[] a -> a[r.nextInt(4)] = value(r, all, 1);
            case Map m -> { if (r.nextBoolean()) m.put(r.nextInt(12), value(r, all, 1)); else m.remove(r.nextInt(12)); }
            case List l -> { if (r.nextInt(3) > 0 || l.isEmpty()) l.add(r.nextInt(l.size() + 1), value(r, all, 1)); else l.remove(r.nextInt(l.size())); }
            default -> { }
        }
    }
    static void count(Object n, Set<Object> seen) throws Exception {
        if (!(n instanceof Copier.Node) || !seen.add(n)) return;
        for (Class<?> c = n.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getName().equals("kept") || f.getName().equals("target") || f.getType().isPrimitive()) continue;
            f.setAccessible(true); Object v = f.get(n); if (v instanceof Object[] a) for (Object x : a) count(x, seen); else count(v, seen);
        }
    }

    static void sharing() throws Exception {
        long shared = 0, alone = 0; int back = 0;
        for (int world = 0; world < 120; world++) {
            Random r = new Random(world); List<Object> all = new ArrayList<>(); Object[] roots = new Object[6]; for (int i = 0; i < roots.length; i++) roots[i] = fresh(r, all, 4);
            Copier.Thrift thrift = new Copier.Thrift(); List<List<Copier.Node>> kept = new ArrayList<>(), plain = new ArrayList<>(); List<String> was = new ArrayList<>();
            for (int step = 0; step < 90; step++) {
                for (int i = r.nextInt(world % 3 == 0 ? 40 : 5); i > 0; i--) change(r, all);
                // Every root on its own like the real ones, or all in one go.
                List<Copier.Node> mine = new ArrayList<>(), other = new ArrayList<>(); Copier.Capture one = new Copier.Capture(), two = new Copier.Capture();
                for (Object root : roots) { mine.add((world % 2 == 0 ? one : new Copier.Capture()).root(root)); other.add((world % 2 == 0 ? two : new Copier.Capture()).root(root)); }
                thrift.next(mine); kept.add(mine); plain.add(other); was.add(dump(roots));
                if (r.nextInt(4) == 0) {
                    int to = r.nextInt(kept.size()); Copier.Restore again = new Copier.Restore(); for (Copier.Node n : kept.get(to)) again.root(n); back++;
                    String is = dump(roots); if (!is.equals(was.get(to))) {
                        again = new Copier.Restore(); for (Copier.Node n : plain.get(to)) again.root(n);
                        check(false, "world " + world + " step " + step + " back to " + to + (dump(roots).equals(was.get(to)) ? ": only right without sharing" : ": wrong without sharing too"));
                    }
                    Copier.Diff d = new Copier.Diff(5); Copier.Capture c = new Copier.Capture(); for (int i = 0; i < roots.length; i++) d.compare("root", plain.get(to).get(i), (world % 2 == 0 ? c : new Copier.Capture()).root(roots[i])); check(d.lines.isEmpty(), "world " + world + ": " + d.lines);
                }
            }
            // Once more all of them, in any order, after everything was shared as much as it ever will be.
            List<Integer> order = new ArrayList<>(); for (int i = 0; i < kept.size(); i++) order.add(i); Collections.shuffle(order, r);
            for (int to : order) { Copier.Restore again = new Copier.Restore(); for (Copier.Node n : kept.get(to)) again.root(n); back++; check(dump(roots).equals(was.get(to)), "world " + world + ", in the end back to " + to); }
            Set<Object> a = Collections.newSetFromMap(new IdentityHashMap<>()), b = Collections.newSetFromMap(new IdentityHashMap<>()); for (var l : kept) for (var n : l) count(n, a); for (var l : plain) for (var n : l) count(n, b); shared += a.size(); alone += b.size(); NAMES.clear();
        }
        System.out.println("DRYSHARE " + back + " times back, " + shared + " copies kept instead of " + alone);
        check(shared < alone * 0.7, "nothing's shared");
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
        long t = System.nanoTime(); trail(); long u = System.nanoTime(); sharing(); long v = System.nanoTime(); JournalTest.run();
        System.out.println("took " + (u - t) / 1_000_000 + ", " + (v - u) / 1_000_000 + " and " + (System.nanoTime() - v) / 1_000_000 + " ms");
        System.out.println("DRYTRAIL " + (wrong + JournalTest.wrong) + " wrong"); System.exit(0);
    }
}
