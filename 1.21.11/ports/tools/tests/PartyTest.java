package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.*;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.network.*;

/**
 * A host with three friends: one with the mod, two without. The world numbers everything it tells each of them, and each
 * of them numbers everything they do. Those numbers are part of a save. So if a rewind loses a single message, delivers
 * one twice, or lets one from before it through, the next number is off.
 */
public class PartyTest {
    static final sun.misc.Unsafe U = ClockTest.U;
    static int wrong, checks;
    static String now = "";
    static void check(boolean good, String what) { checks++; if (!good && wrong++ < 12) System.out.println("WRONG " + now + " " + t + " " + what); }

    static final int FRIENDS = 3;
    static void note(String s) { if (System.getenv("PARTY_NOTES") != null && now.equals(System.getenv("PARTY_NOTES"))) System.out.println("NOTE " + t + " " + s); }
    static Random r;
    static long t;

    // ---- the world
    static int[] told, heard;
    static PacketProcessor inbox;
    static final List<Runnable> tasks = new ArrayList<>();
    static final Map<Save, int[][]> worlds = new HashMap<>();
    static final List<Save> saves = new ArrayList<>();
    static boolean paused;

    // ---- their games
    static final Friend[] friends = new Friend[FRIENDS];
    static class Friend {
        int id, told, did; boolean here, mod, confused, in;
        Link link; Party.Guest guest;
        final Deque<Object[]> toThem = new ArrayDeque<>(), toWorld = new ArrayDeque<>();
        long lastDown, lastUp, sentAt = -1; int slow;
        final List<Packet<?>> waiting = new ArrayList<>();
        void down(Packet<?> p) { if (!(p instanceof Word)) note("to " + id + ": " + name(p)); /* What's sent in one go arrives in one go. */ if (sentAt != t) lastDown = Math.max(lastDown, t + 1 + r.nextInt(slow)); sentAt = t; toThem.add(new Object[]{lastDown, p}); }
        void up(Packet<?> p) { if (!(p instanceof Act)) note("from " + id + ": " + name(p)); lastUp = Math.max(lastUp, t + 1 + r.nextInt(slow)); toWorld.add(new Object[]{lastUp, p}); }
    }
    static String name(Packet<?> p) { Signal s = Signal.of(p); if (s == null && p instanceof ServerboundPongPacket pong) s = Signal.of(pong.getId()); return s == null ? p.toString().replaceAll("PartyTest.Friend@\\w+", "") : s + (p instanceof ServerboundPongPacket pong ? " " + Signal.value(pong.getId()) : " " + Signal.value(p)); }
    static Minecraft mc;
    static PacketListener ear;
    static final Map<Save, int[]> copies = new HashMap<>();
    static Save back; static long drawn;

    static abstract class Link extends ServerGamePacketListenerImpl {
        Link() { super(null, null, null, null); }
    }
    static class RealLink extends Link { int id; @Override public int hashCode() { return id + 1; } @Override public boolean equals(Object o) { return o == this; } @Override public boolean shouldHandleMessage(Packet<?> p) { return true; } @Override public void handlePong(ServerboundPongPacket p) { } }

    interface Plain extends Packet<PacketListener> { default PacketType<? extends Packet<PacketListener>> type() { return null; } }
    /** From the world to a friend. */
    record Word(Friend f, int n) implements Plain {
        public void handle(PacketListener l) { if (f.id == 0) note("0 hears " + n); if (!f.confused) check(n == f.told, "friend " + f.id + " heard " + n + " instead of " + f.told); f.told = n + 1; }
    }
    /** The world tells a game that didn't go back by itself where everything is now. */
    record Everything(Friend f, int told, int did) implements Plain {
        public void handle(PacketListener l) { f.told = told; f.did = did; f.confused = false; f.in = true; }
    }
    /** What the world blurts out while it's being put back. */
    record Noise(Friend f) implements Plain { public void handle(PacketListener l) { check(false, "friend " + f.id + " heard noise"); } }
    record Act(Friend f, int n) implements Plain {
        public void handle(PacketListener l) { note("world hears " + n + " of " + f.id); check(n == heard[f.id], "the world saw " + n + " from friend " + f.id + " instead of " + heard[f.id]); heard[f.id] = n + 1; }
    }

    static void say(Friend f, Packet<?> p) { if (!Party.mutes(f.link)) f.down(p); }
    static void everything(Party.Guest g) { for (Friend f : friends) if (f.guest == g) g.send(new Everything(f, told[f.id], heard[f.id])); }

    static void setUp() throws Exception {
        Party.hands = new Party.Hands() {
            @Override void remember(Party.Guest g) { }
            @Override void look(Party.Guest g, Save s) { }
            @Override void tell(Party.Guest g) { everything(g); }
            @Override void tellAll(Party.Guest g) { everything(g); }
            @Override void show(Party.Guest g) { }
            @Override void steady(Party.Guest g) { inbox.processQueuedPackets(); everything(g); }
            @Override boolean connected(Party.Guest g) { return true; }
            @Override void onServer(Runnable what) { tasks.add(what); }
        };
        Follower.game = new Follower.Game() {
            @Override boolean hosting() { return false; }
            @Override void answer(Packet<?> p) { if (Signal.of(((ServerboundPongPacket) p).getId()) == Signal.CANT) friends[0].confused = true; friends[0].up(p); }
            @Override boolean ready(Minecraft c) { return r.nextInt(40) > 0; }
            @Override void copy(Minecraft c, Save s, List<Save.Pending> before) {
                if (r.nextInt(60) == 0) throw new RuntimeException("made up");
                s.toClient.addAll(before); note("0 copies at " + friends[0].told + ", waiting: " + before.size()); copies.put(s, new int[]{friends[0].told, friends[0].did});
            }
            @Override void copied(Minecraft c, Save s) { }
            @Override void goBack(Minecraft c, Save s) {
                if (r.nextInt(25) == 0) throw new RuntimeException("made up");
                int[] then = copies.get(s); note("0 goes back to " + then[0] + ", waiting then: " + s.toClient.size()); friends[0].told = then[0]; friends[0].did = then[1]; back = s; drawn = t + r.nextInt(r.nextInt(6) == 0 ? 4000 : 300);
            }
            @Override void letGo(Minecraft c) { }
            @Override void hold() { }
        };
        mc = (Minecraft) U.allocateInstance(Minecraft.class);
        ear = (PacketListener) Proxy.newProxyInstance(PartyTest.class.getClassLoader(), new Class<?>[]{ClientGamePacketListener.class}, (o, m, a) -> switch (m.getName()) {
            case "shouldHandleMessage", "isAcceptingMessages" -> true; case "hashCode" -> 7; case "equals" -> o == a[0]; case "toString" -> "ear"; default -> null; });
    }

    static int rewinds, exact;

    static void session(long seed) throws Exception {
        r = new Random(seed); t = 0; now = "session " + seed;
        Follower.reset(); Party.clear(); Saves.active.clear(); saves.clear(); worlds.clear(); copies.clear(); tasks.clear(); back = null;
        told = new int[FRIENDS]; heard = new int[FRIENDS]; paused = false; Timeline.serverFrozen = false;
        inbox = new PacketProcessor(Thread.currentThread());
        for (Field f : Minecraft.class.getDeclaredFields()) if (f.getType() == PacketProcessor.class) U.putObject(mc, U.objectFieldOffset(f), new PacketProcessor(Thread.currentThread()));
        for (int i = 0; i < FRIENDS; i++) {
            Friend f = friends[i] = new Friend(); f.id = i; f.mod = i == 0; f.slow = 2 + r.nextInt(150);
            RealLink link = (RealLink) U.allocateInstance(RealLink.class); link.id = i; f.link = link;
        }
        long tick = 0, frame = 0, theirFrame = 0, end = 25_000 + r.nextInt(10_000), calm = end - 8000, menu = -1, frozenAt = -1, go = 0;
        int number = 0, rate = 20; Save target = null;
        for (; t < end; t++) {
            boolean busy = t < calm;
            for (Friend f : friends) {
                if (!f.here && r.nextInt(1500) == 0 && !Timeline.serverFrozen && !paused || !f.here && t == calm - 1000 && !Timeline.serverFrozen) {
                    f.here = true;
                    f.guest = Party.add(f.link, f::down, p -> Access.add(inbox, f.link, p));
                    f.guest.send(Signal.HELLO.ping(Signal.VERSION));
                    f.guest.send(new Everything(f, told[f.id], heard[f.id]));
                }
                while (!f.toThem.isEmpty() && (long) f.toThem.peek()[0] <= t) {
                    Packet<?> p = (Packet<?>) f.toThem.poll()[1];
                    if (f.mod) Access.add(mc.packetProcessor(), ear, p); else f.waiting.add(p);
                }
                while (!f.toWorld.isEmpty() && (long) f.toWorld.peek()[0] <= t) {
                    Packet<?> p = (Packet<?>) f.toWorld.poll()[1];
                    if (p instanceof ServerboundPongPacket pong && Party.onPong(f.link, pong)) continue;
                    schedule(f.link, p);
                }
            }
            for (Runnable task : List.copyOf(tasks)) { tasks.remove(task); task.run(); }

            // The world's turn.
            if (t >= tick) {
                tick = t + 50;
                if (!Timeline.serverFrozen) {
                    inbox.processQueuedPackets();
                    if (!paused) {
                        for (Friend f : friends) if (f.here) for (int k = r.nextInt(4); k > 0; k--) say(f, new Word(f, told[f.id]++));
                        if (busy && r.nextInt(8) == 0) {
                            boolean quiet = r.nextInt(3) > 0; int n = number++;
                            Save s = new Save(quiet ? Trail.QUIET | n : n, quiet);
                            worlds.put(s, new int[][]{told.clone(), heard.clone()}); saves.add(s); Saves.active.add(s);
                            Party.saved(s);
                            if (saves.size() > 14) drop(saves.get(r.nextInt(5)));
                        }
                    }
                }
            }

            // The host's frame.
            if (t >= frame) {
                frame = t + 8 + r.nextInt(12);
                if (!Timeline.serverFrozen) {
                    if (paused && (t > menu || !busy)) { paused = false; note("menu closes"); Party.hold(false); }
                    else if (busy && !paused && r.nextInt(300) == 0) { paused = true; menu = t + r.nextInt(1500); note("menu opens"); Party.hold(true); }
                    if (busy && r.nextInt(400) == 0) Party.pace(rate = 1 + r.nextInt(20));
                    if (busy && !saves.isEmpty() && r.nextInt(120) == 0) {
                        if (paused) { paused = false; note("menu closes"); Party.hold(false); }
                        target = saves.get(r.nextInt(3) == 0 ? r.nextInt(saves.size()) : saves.size() - 1);
                        Timeline.serverFrozen = true;
                        for (Save s : List.copyOf(saves)) if (s.quiet && saves.indexOf(s) > saves.indexOf(target)) drop(s);
                        note("stop, " + target); Party.stop(target); rewinds++;
                        Party.clear(Access.entries(inbox));
                        for (Friend f : friends) if (f.here) { say(f, new Noise(f)); if (f.guest.exact) exact++; }
                        told = worlds.get(target)[0].clone(); heard = worlds.get(target)[1].clone();
                        for (Friend f : friends) if (f.here) say(f, new Noise(f));
                        frozenAt = t + r.nextInt(400); go = frozenAt + (r.nextInt(3) == 0 ? r.nextInt(2500) : 0);
                    }
                } else if (t >= frozenAt && Party.everyoneBack(t - frozenAt) && t >= go) {
                    Party.clear(Access.entries(inbox));
                    note("go on"); Party.goOn(target);
                    Timeline.serverFrozen = false;
                    Party.chatGoesOn();
                }
            }

            // Their frames.
            if (t >= theirFrame) {
                theirFrame = t + 8 + r.nextInt(r.nextInt(50) == 0 ? 400 : 12);
                Friend f = friends[0];
                Follower.onFrame(mc);
                if (Follower.goingBack() && t >= drawn && !Follower.waits(mc)) { Follower.carryOn(mc, back); check(!Follower.goingBack(), "still going back"); }
                mc.packetProcessor().processQueuedPackets();
                if (f.in && !Follower.goingBack() && !Follower.held() && r.nextInt(3) > 0) f.up(new Act(f, f.did++));
                if (busy && r.nextInt(500) == 0) Follower.makeRoom();
            }
            for (Friend f : friends) if (!f.mod && f.here && r.nextInt(16) == 0) {
                for (Packet<?> p : f.waiting) {
                    if (p instanceof ClientboundPingPacket ping) f.up(new ServerboundPongPacket(ping.getId()));
                    else if (p instanceof Plain own) own.handle(ear);
                }
                f.waiting.clear();
                if (f.in && r.nextInt(3) > 0) f.up(new Act(f, f.did++));
            }
        }
        // Everything has had time to arrive: nobody may be left waiting, deaf or mute.
        check(!Timeline.serverFrozen, "the world never carried on");
        check(!Follower.goingBack() && !Follower.held(), "a game stood still for good");
        for (Friend f : friends) {
            if (!f.here) continue;
            check(f.guest.kind == (f.mod ? Party.Kind.RETAKE : Party.Kind.PLAIN), "friend " + f.id + " is " + f.guest.kind);
            check(!f.guest.deaf && !f.guest.mute, "friend " + f.id + (f.guest.deaf ? " isn't listened to" : " isn't told anything"));
            check(told[f.id] - f.told < 60 && told[f.id] >= f.told, "friend " + f.id + " is behind: " + f.told + " of " + told[f.id]);
            check(f.did - heard[f.id] < 60 && f.did >= heard[f.id], "the world is behind friend " + f.id + ": " + heard[f.id] + " of " + f.did);
        }
        check(Follower.rate() == rate || !friends[0].here, "the friend runs at " + Follower.rate() + " and the host at " + rate);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void schedule(PacketListener l, Packet p) {
        for (Method m : PacketProcessor.class.getMethods()) if (m.getName().equals("scheduleIfPossible")) try { m.invoke(inbox, l, p); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    static void drop(Save s) { saves.remove(s); Saves.active.remove(s); worlds.remove(s); s.release(); }

    public static void main(String[] a) throws Exception {
        for (Signal s : Signal.values()) for (int v : new int[]{0, 1, 19, 0x7FFF, 0x8000, 0xFFFF}) {
            check(Signal.of(s.with(v)) == s && Signal.value(s.with(v)) == v, "message " + s + " " + v);
        }
        check(Signal.of(0) == null && Signal.of(-1) == null && Signal.of(0x5280_0000) == null, "someone else's ping");
        setUp();
        long start = System.nanoTime(); int sessions = 0;
        long first = Long.getLong("party.from", 0);
        for (; sessions < Integer.getInteger("party.count", 400) && System.nanoTime() - start < 25_000_000_000L && wrong < 200; sessions++) session(first + sessions);
        System.out.println("DRYPARTY " + wrong + " wrong of " + checks + " checks in " + sessions + " sessions, " + rewinds + " rewinds, " + exact + " of a friend's game by itself");
    }
}
