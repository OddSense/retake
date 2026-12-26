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

    /** A game with a world of its own, and the clock from up there. */
    static void game() {
        Side.here = new Side() {
            public boolean beforeTick(net.minecraft.server.MinecraftServer s) { return true; }
            public void afterTick(net.minecraft.server.MinecraftServer s) { }
            public void handles(net.minecraft.network.PacketListener l, net.minecraft.network.protocol.Packet<?> p) { }
            boolean hosted() { return true; }
            net.minecraft.server.MinecraftServer server() { return null; }
            net.minecraft.server.level.ServerPlayer you(net.minecraft.server.MinecraftServer s) { return null; }
            void run(Runnable what) { what.run(); }
            boolean swapping() { return false; }
            double clock() { return now; }
        };
        Moderator.game = new Moderator.Game() {
            Wire.Person you() { return null; }
            boolean busy() { return false; }
            void save() { }
            boolean saving() { return false; }
            void rewind(java.util.function.Supplier<Save> s, boolean stay) { }
            void rewindSeconds() { }
            void hold() { }
            void picture(Party.Guest to, Save s) { }
            void handedToYou() { }
            int slowTickRate() { return Settings.slowTickRate(); }
            int seconds() { return Settings.rewindSeconds(); }
            boolean hasSecondsKey() { return true; }
        };
    }

    static void trail() throws Exception {
        game();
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

    /** You die now and then, and look at that screen for a second or a minute. The key goes back as far as it says all the same, not counting that. */
    static void deaths() throws Exception {
        game(); Random r = new Random(5); int presses = 0, whileDead = 0, long_ = 0; double worst = 0;
        for (int world = 0; world < 400; world++) {
            Trail.clear(); Saves.clear(); now = r.nextInt(100000); int seconds = 1 + r.nextInt(30); Settings.setRewindSeconds(seconds);
            Map<Save, Double> played = new IdentityHashMap<>(); double all = 0, kept = 0; int dead = 0;
            for (int tick = 0; tick < 20 * 60 * 10; tick++) {
                now++; if (dead > 0) dead--; else { all++; if (r.nextInt(900) == 0) dead = 1 + r.nextInt(r.nextBoolean() ? 60 : 1200); }
                Trail.missing(dead > 0);
                if (dead == 0 && Trail.due(true)) { played.put(made(true), all); kept = Math.max(kept, all - far()); }
                if (tick % 600 == 0) Trail.watch();
                if (r.nextInt(dead > 0 ? 200 : 700) > 0 || played.isEmpty()) continue;
                Save to = Trail.back().get(); double back = seconds * 20, spacing = Trail.spacing(); boolean enough = all - back - spacing >= kept;
                if (to == null) { check(!enough, "nothing to go back to, " + seconds + " seconds, " + (dead > 0 ? "dead" : "alive")); continue; }
                double off = all - played.get(to) - back; check(off <= spacing + 1, "further back than asked by " + off);
                if (enough) { presses++; if (dead > 0) whileDead++; if (missedIn(to) > back) long_++; worst = Math.max(worst, Math.abs(off) - spacing / 2); check(Math.abs(off) <= spacing / 2 + 2, seconds + " seconds back, off by " + off + " ticks, " + (dead > 0 ? "dead" : "alive")); }
                Trail.goBackTo(to); now = to.at; all = played.get(to); dead = 0;
            }
        }
        Trail.clear(); Saves.clear(); path.clear(); Settings.setRewindSeconds(10);
        System.out.printf(Locale.US, "DRYDEATHS %d times back, %d of them from the death screen, %d past more time dead than the key goes back, never more than %.1f ticks off next to half of what's between two saves%n", presses, whileDead, long_, worst);
        check(presses > 1000 && whileDead > 300 && long_ > 100, "too few deaths tried");
    }
    /** How long you were dead since that one. */
    static double missedIn(Save to) throws Exception { double sum = (double) f(Trail.class, "missed"); for (Save s = (Save) f(Trail.class, "last"); s != null && s != to; s = s.before()) sum += s.missed(); return sum; }

    /** Friends come and go. The star is where you put it, except while somebody is here who'd be thrown out by it. */
    static void stars() throws Exception {
        game(); Random r = new Random(3); int moved = 0, came = 0;
        for (int round = 0; round < 1500; round++) {
            Saves.clear(); Party.clear(); Map<String, Party.Guest> here = new TreeMap<>(); Save yours = person(Saves.create(), here); Saves.finished(yours); boolean joined = false;
            for (int step = 0; step < 40; step++) {
                String who = "p" + r.nextInt(5);
                switch (r.nextInt(6)) {
                    case 0, 1, 2 -> {
                        if (here.containsKey(who)) { Party.left(here.remove(who)); break; }
                        var ears = (net.minecraft.network.PacketListener) Proxy.newProxyInstance(TrailTest.class.getClassLoader(), new Class[]{net.minecraft.network.protocol.game.ServerGamePacketListener.class}, (p, m, a) -> m.getName().equals("hashCode") ? System.identityHashCode(p) : m.getName().equals("equals") ? p == a[0] : null);
                        here.put(who, Party.add(new Wire.Person(UUID.nameUUIDFromBytes(who.getBytes()), who), ears, p -> { }, p -> { })); Saves.finished(person(Saves.createJoined(who), here)); joined = true; came++;
                    }
                    case 3 -> { yours = person(Saves.create(), here); Saves.finished(yours); joined = false; }
                    case 4 -> { yours = Saves.all.get(r.nextInt(Saves.all.size())); Saves.rewoundTo(yours); joined = false; for (String gone : List.copyOf(here.keySet())) if (!yours.people.contains(here.get(gone).person.id())) Party.left(here.remove(gone)); }
                    default -> { Save gone = Saves.all.get(r.nextInt(Saves.all.size())); if (gone != yours && gone != Saves.current()) Saves.delete(gone); }
                }
                Save now = Saves.current(); boolean fine = Party.allThere(yours);
                check(!fine && joined || now == yours, "the star is on save " + now.number + " and not on yours, " + yours.number); check(Party.allThere(now), "the star throws somebody out"); if (now != yours) moved++;
            }
        }
        Saves.clear(); Party.clear(); System.out.println("DRYSTARS " + came + " times somebody came in, " + moved + " times the star was elsewhere for a while"); check(moved > 1000, "too few stars moved");
    }
    static Save person(Save save, Map<String, Party.Guest> here) { save.server = (ServerState) server; save.worldOnly = true; save.people = new HashSet<>(); for (Party.Guest g : here.values()) save.people.add(g.person.id()); Saves.active.add(save); return save; }

    /** A friend is the moderator, and their game has no copy of some of the quiet saves. It's only to go there if it has none at all. */
    static void copies() throws Exception {
        game(); Random r = new Random(5); int without = 0, avoided = 0, jumps = 0; Field who = Moderator.class.getDeclaredField("who"); who.setAccessible(true);
        for (int round = 0; round < 4000; round++) {
            Saves.clear(); Party.clear(); Trail.clear(); path.clear(); now = 0; var ears = (net.minecraft.network.PacketListener) Proxy.newProxyInstance(TrailTest.class.getClassLoader(), new Class[]{net.minecraft.network.protocol.game.ServerGamePacketListener.class}, (p, m, a) -> m.getName().equals("hashCode") ? System.identityHashCode(p) : m.getName().equals("equals") ? p == a[0] : null);
            Party.Guest friend = Party.add(new Wire.Person(UUID.nameUUIDFromBytes(new byte[]{1}), "p"), ears, p -> { }, p -> { }); boolean leads = r.nextInt(4) > 0; who.set(null, leads ? friend : null);
            boolean loading = r.nextInt(8) == 0; List<Save> had = new ArrayList<>();
            for (int i = 0, n = 3 + r.nextInt(25); i < n; i++) { now += 8 + r.nextInt(10); Save save = made(true); if (r.nextInt(6) == 0 && round % 8 > 0) loading = !loading; if (!loading) { save.copied.add(ears); had.add(save); } }
            double at = now - r.nextInt(300), spacing = Trail.spacing(); Save to = Trail.closest(path.getLast(), at, spacing); check(to != null, "nowhere to go back to"); if (to == null) continue;
            List<Save> from = new ArrayList<>(path); from.removeIf(one -> !one.complete() || one.at < at - spacing); Save any = from.stream().min(Comparator.comparingDouble(one -> Math.abs(one.at - at))).orElse(null); if (leads) { List<Save> good = new ArrayList<>(from); good.retainAll(had); if (!good.isEmpty()) from = good; else jumps++; }
            double best = from.stream().mapToDouble(one -> Math.abs(one.at - at)).min().orElse(-1); check(from.contains(to) && Math.abs(to.at - at) == best, "it goes back to a save the moderator's game has no copy of, or not to the closest"); if (leads && any != null && !had.contains(any)) { without++; if (had.contains(to)) avoided++; }
        }
        who.set(null, null); Saves.clear(); Party.clear(); Trail.clear(); path.clear(); System.out.println("DRYCOPIES " + without + " times the closest one had no copy, " + avoided + " times there was another one, " + jumps + " times there was none"); check(avoided > 300 && jumps > 100, "too few without a copy");
    }

    // ================================================================ keys the game has something on, too

    static net.minecraft.client.KeyMapping key(String name, int code) { return new net.minecraft.client.KeyMapping(name, code, net.minecraft.client.KeyMapping.Category.MISC); }
    static void put(Object o, String field, Object to) throws Exception { Class<?> c = o.getClass(); while (true) try { U.putObject(o, U.objectFieldOffset(c.getDeclaredField(field)), to); return; } catch (NoSuchFieldException e) { c = c.getSuperclass(); if (c == null) throw e; } }
    /** Our keys come first where the game has the same ones: the list of friends on O takes the press for itself, and Advancements on L would open before a friend's game has answered. */
    static void keys() throws Exception {
        game(); var ours = new net.minecraft.client.KeyMapping[]{key("key.retake.a", com.mojang.blaze3d.platform.InputConstants.KEY_I), key("key.retake.b", com.mojang.blaze3d.platform.InputConstants.KEY_O), key("key.retake.c", com.mojang.blaze3d.platform.InputConstants.KEY_COMMA), key("key.retake.d", com.mojang.blaze3d.platform.InputConstants.KEY_L), key("key.retake.e", com.mojang.blaze3d.platform.InputConstants.KEY_B)};
        RetakeClient.saveKey = ours[0]; RetakeClient.rewindKey = ours[1]; RetakeClient.secondsKey = ours[2]; RetakeClient.savesKey = ours[3]; RetakeClient.slowKey = ours[4];
        var friends = key("key.friends", com.mojang.blaze3d.platform.InputConstants.KEY_O); var advancements = key("key.advancements", com.mojang.blaze3d.platform.InputConstants.KEY_L); var other = key("key.other", com.mojang.blaze3d.platform.InputConstants.KEY_K);
        Field count = net.minecraft.client.KeyMapping.class.getDeclaredField("clickCount"); count.setAccessible(true); for (var one : List.of(ours[3], advancements, other)) count.setInt(one, 1);
        Access.forgetOthers(ours[3], ours); check(count.getInt(ours[3]) == 1 && count.getInt(advancements) == 0 && count.getInt(other) == 1, "Advancements would open instead of the saves");
        var mc = (net.minecraft.client.Minecraft) U.allocateInstance(net.minecraft.client.Minecraft.class); var options = U.allocateInstance(net.minecraft.client.Options.class); put(mc, "options", options); put(mc, "gui", U.allocateInstance(net.minecraft.client.gui.Gui.class));
        put(options, "keyFriends", friends); int at = 0; for (String name : new String[]{"keyDebugModifier", "keyFullscreen", "keyScreenshot"}) put(options, name, key("key.not" + at++, com.mojang.blaze3d.platform.InputConstants.KEY_F9));
        put(mc, "singleplayerServer", U.allocateInstance(net.minecraft.client.server.IntegratedServer.class)); Method press = net.minecraft.client.Minecraft.class.getDeclaredMethod("handleGlobalKeyPress", com.mojang.blaze3d.platform.InputConstants.Key.class, boolean.class); press.setAccessible(true);
        Field on = net.minecraft.client.KeyMapping.class.getDeclaredField("key"); on.setAccessible(true); Object o = on.get(friends);
        check(friendsOpen(press, mc, o), "without a world the list of friends doesn't open"); put(mc, "level", U.allocateInstance(net.minecraft.client.multiplayer.ClientLevel.class));
        check(!friendsOpen(press, mc, o), "the list of friends opens instead of a rewind"); on.set(ours[1], on.get(other)); check(friendsOpen(press, mc, o), "Rewind is on another key and the list of friends still doesn't open");
        System.out.println("DRYKEYS tried");
    }
    /** There's no real game here to open it, so it fails as soon as it tries. */
    static boolean friendsOpen(Method press, Object mc, Object key) throws Exception { try { return (boolean) press.invoke(mc, key, false); } catch (InvocationTargetException e) { return true; } }

    // ================================================================ which ones stay

    /** The newest twenty, and next to those: the starred one, Initial Join, named ones and the last one of whoever is here. */
    static void keeping() throws Exception {
        Random r = new Random(11); int gone = 0, moved = 0;
        for (int round = 0; round < 20000; round++) {
            List<Save> all = new ArrayList<>(); int n = r.nextInt(60);
            for (int i = 0; i < n; i++) { Save s = new Save(i); if (i == 0) s.initial = r.nextBoolean(); if (r.nextInt(9) == 0) s.name = "x"; if (r.nextInt(3) == 0) s.joined = "p" + r.nextInt(6); all.add(s); }
            Save star = n == 0 || r.nextBoolean() ? null : all.get(r.nextInt(n)); Set<String> here = new HashSet<>(); for (int i = 0; i < 6; i++) if (r.nextBoolean()) here.add("p" + i);
            List<Save> go = Saves.tooMany(all, star, 20, here::contains), stay = new ArrayList<>(all); stay.removeAll(go); gone += go.size(); Set<String> seen = new HashSet<>(); Map<Save, Boolean> loose = new LinkedHashMap<>();
            for (int i = n - 1; i >= 0; i--) {
                Save s = all.get(i); boolean last = s.joined != null && here.contains(s.joined) && seen.add(s.joined), safe = s == star || s.initial || s.name != null || last;
                if (safe) check(stay.contains(s), "save " + i + " of " + n + " goes"); else loose.put(s, s.joined != null);
            }
            // The newest twenty of the rest, but only as many from when somebody came in as there's room for next to your own.
            int own = 0, room = 20; for (boolean came : loose.values()) if (!came) own++;
            for (boolean came : new boolean[]{false, true}) for (var one : loose.entrySet()) if (one.getValue() == came) { check(stay.contains(one.getKey()) == room-- > 0, "save " + one.getKey().number + " of " + n + (came ? " (joined)" : "") + ", " + own + " own ones: " + (stay.contains(one.getKey()) ? "stays" : "goes")); }
        }
        // And what's only on the disk from now on, one after the other, once the memory is full.
        int lost = 0;
        for (int round = 0; round < 500; round++) {
            Saves.clear(); int n = r.nextInt(12); for (int i = 0; i < n; i++) { Save s = Saves.create(); s.server = (ServerState) server; s.worldOnly = true; if (r.nextInt(4) > 0) s.stored = java.nio.file.Path.of("x"); Saves.active.add(s); }
            Save star = n == 0 ? null : Saves.all.get(r.nextInt(n)); if (star != null) U.putObject(U.staticFieldBase(CURRENT), U.staticFieldOffset(CURRENT), star);
            List<Save> was = List.copyOf(Saves.all);
            for (int i = 0; i < 14; i++) { Saves.moveOut(); moved++; }
            // Those that couldn't be written have nowhere to go. Only the newest of them stays, and the starred one.
            Save lone = null; for (Save s : was) if (s.stored == null && s != star) lone = s;
            List<Save> stay = new ArrayList<>(); for (Save s : was) if (s.stored != null || s == star || s == lone) stay.add(s);
            check(Saves.all.equals(stay), "the wrong ones are missing"); lost += was.size() - stay.size();
            for (Save s : was) if (!stay.contains(s)) check(!s.complete() && !Saves.active.contains(s), "a deleted one is still in memory");
            for (Save s : stay) { boolean kept = s == star || s == lone || s == was.getLast(); check(s.complete() == kept && Saves.active.contains(s) == kept && (kept || s.canRewind()), "save " + s.number + (kept ? " should be in memory" : " shouldn't be in memory")); }
        }
        // While it is, a rewind goes to each of them that's still there. That one has to stay until it's done.
        Field full = Memory.class.getDeclaredField("full"), news = Memory.class.getDeclaredField("news"); full.setAccessible(true); news.setAccessible(true); int back = 0, out = 0;
        for (int round = 0; round < 300; round++) {
            Saves.clear(); Trail.clear(); now = 0; full.setDouble(null, 0.95);
            for (int i = 0; i < 12; i++) {
                news.setInt(null, news.getInt(null) + 1); now += 40; Save s = made(r.nextInt(3) == 0); if (!s.quiet && (round % 2 == 0 || r.nextInt(3) == 0)) s.stored = java.nio.file.Path.of("x");
                check(s.complete(), "a new save shouldn't leave the memory");
                List<Save> there = Saves.all.stream().filter(Save::complete).toList(); if (there.isEmpty()) continue; Save to = there.get(r.nextInt(there.size()));
                news.setInt(null, news.getInt(null) + 1); Trail.goBackTo(to); back++; now = to.at;
                check(to.complete() && Saves.active.contains(to), "the save it's going back to left the memory");
            }
            for (Save s : Saves.all) if (!s.complete()) { out++; check(s.canRewind(), "a save is gone for good"); }
        }
        check(out > 100, "too few left the memory: " + out); full.setDouble(null, 0); Saves.clear(); Trail.clear(); path.clear();
        System.out.println("DRYKEEP " + gone + " deleted, " + moved + " times room was made, " + back + " times back with the memory full, " + out + " saves only on the disk, " + lost + " that couldn't be written deleted"); check(lost > 100, "too few couldn't be written");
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
        long t = System.nanoTime(); trail(); deaths(); stars(); copies(); keys(); keeping(); long u = System.nanoTime(); sharing(); long v = System.nanoTime(); JournalTest.run(); FinishTest.run(); LightTest.run(); WaitTest.run();
        System.out.println("took " + (u - t) / 1_000_000 + ", " + (v - u) / 1_000_000 + " and " + (System.nanoTime() - v) / 1_000_000 + " ms");
        System.out.println("DRYTRAIL " + (wrong + JournalTest.wrong) + " wrong"); System.exit(0);
    }
}
