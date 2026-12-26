package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.*;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.network.*;

/**
 * A host with three friends: one whose game copies itself, one whose game never has a copy, and one that's made up by another
 * mod and never answers. They come and go. The world numbers everything it tells each of them, and each of them numbers
 * everything they do. Those numbers are part of a save. So if a rewind loses a single message, delivers one twice, or lets one
 * from before it through, the next number is off. What they write in the chat has numbers of its own, which only go back if their
 * own game does: whoever's count is off after a rewind gets thrown out by the real game.
 *
 * <p>The host and the two friends who have the mod also hand each other the right to decide about time, at any moment. Whoever
 * has it opens the menu, saves, and holds rewinds. Nobody else's keys may count, the menu may only be up while everything
 * stands still, a held rewind may not carry on early, and if whoever has it leaves, the world may not wait for them.
 *
 * <p>Every second time the world is on a server: there's no host, and whoever comes in first decides about time. Everywhere,
 * somebody can be put in charge with a command, no matter what's going on. And everywhere, someone coming in makes a save by itself, and going back to before that puts them out of the world.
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
    /** How much of what each of them wrote has been read, and how much it was right before a rewind. */
    static int[] counted; static final int[] countedBefore = new int[FRIENDS]; static int wrote;
    static PacketProcessor inbox;
    static final PacketListener COMING;
    static { try { COMING = (PacketListener) ClockTest.U.allocateInstance(ServerConfigurationPacketListenerImpl.class); } catch (InstantiationException e) { throw new ExceptionInInitializerError(e); } }
    static final List<Runnable> tasks = new ArrayList<>();
    static final Map<Save, int[][]> worlds = new HashMap<>();
    static final List<Save> saves = new ArrayList<>();
    static boolean paused;

    // ---- their games
    static final Friend[] friends = new Friend[FRIENDS];
    static class Friend {
        int id, told, did, wrote; boolean here, confused, in, held, fake, plain; int rate = 20;
        Link link; Party.Guest guest;
        final Deque<Object[]> toThem = new ArrayDeque<>(), toWorld = new ArrayDeque<>();
        long lastDown, lastUp, sentAt = -1; int slow;
        final List<Packet<?>> waiting = new ArrayList<>();
        void down(Packet<?> p) { if (!(p instanceof Word)) note("to " + id + ": " + name(p)); /* What's sent in one go arrives in one go. */ if (sentAt != t) lastDown = Math.max(lastDown, t + 1 + r.nextInt(slow)); sentAt = t; toThem.add(new Object[]{lastDown, p}); }
        void write() { PartyTest.wrote++; up(new net.minecraft.network.protocol.game.ServerboundChatAckPacket(wrote++)); }
        void up(Packet<?> p) { if (!(p instanceof Act)) note("from " + id + ": " + name(p)); lastUp = Math.max(lastUp, t + 1 + r.nextInt(slow)); toWorld.add(new Object[]{lastUp, p}); }
    }
    static String name(Packet<?> p) { if (p instanceof ServerboundCustomPayloadPacket c) return c.payload().toString(); if (p instanceof ClientboundCustomPayloadPacket c) return c.payload() instanceof Wire.Listing l ? "Listing " + l.yours() + " " + l.saves().size() : c.payload().getClass().getSimpleName(); Signal s = Signal.of(p); if (s == null && p instanceof ServerboundPongPacket pong) s = Signal.of(pong.getId()); return s == null ? p.toString().replaceAll("PartyTest.Friend@\\w+", "") : s + (p instanceof ServerboundPongPacket pong ? " " + Signal.value(pong.getId()) : " " + Signal.value(p)); }
    static Minecraft mc;
    static PacketListener ear;
    static final Map<Save, int[]> copies = new HashMap<>();
    static Save back; static long drawn;

    static abstract class Link extends ServerGamePacketListenerImpl {
        Link() { super(null, null, null, null); }
    }
    static class RealLink extends Link { int id; boolean open; @Override public int hashCode() { return id + 1; } @Override public boolean equals(Object o) { return o == this; } @Override public boolean shouldHandleMessage(Packet<?> p) { return open; } @Override public boolean isAcceptingMessages() { return open; } @Override public void handlePong(ServerboundPongPacket p) { }
        @Override public void handleChatAck(net.minecraft.network.protocol.game.ServerboundChatAckPacket p) { note("world reads " + p.offset() + " of " + id); check(p.offset() == counted[id], "the world read " + p.offset() + " from friend " + id + " instead of " + counted[id]); counted[id] = p.offset() + 1; } }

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

    /** The world is on a server, so there's no host. The order everyone came in, and how often a command put someone in charge. */
    static boolean server; static final int[] order = new int[FRIENDS]; static int arrivals, commands, firsts;
    static final Side SIDE = new Side() {
        public boolean beforeTick(net.minecraft.server.MinecraftServer s) { return true; }
        public void afterTick(net.minecraft.server.MinecraftServer s) { }
        public void handles(PacketListener l, Packet<?> p) { if (Party.isGuest(l)) Party.onApply(l, p); }
        void hear(CustomPacketPayload p) { Remote.hear(p); }
        // The friend's game and the world are both in here.
        public boolean stopsAt(Packet<?> p) { return Follower.stopsAt(p); }
        public boolean takes(Packet<?> p) { return Follower.takes(p); }
        boolean hosted() { return !server; }
        net.minecraft.server.MinecraftServer server() { return null; }
        net.minecraft.server.level.ServerPlayer you(net.minecraft.server.MinecraftServer s) { return null; }
        void run(Runnable what) { what.run(); }
        void check() { checked++; }
        boolean swapping() { return false; }
        double clock() { return t / 50.0; }
        void copied(Party.Guest f, Save s) { PartyTest.check(!s.asked.contains(f.listener) && s.copied.contains(f.listener), "told too early that a friend has a copy"); }
    };
    /** Saves made because someone came in, how many were put out of the world by a rewind, and how often that was whoever asked for it. */
    static int joins, sentAway, selfSent; static final Set<UUID> known = new HashSet<>();
    static Friend friend(Party.Guest g) { for (Friend f : friends) if (f.guest == g) return f; throw new IllegalStateException("nobody"); }
    static void gone(Friend f) {
        f.here = f.in = false; ((RealLink) f.link).open = false; f.toThem.clear(); f.toWorld.clear(); f.waiting.clear();
        if (f.id == 0) { Follower.reset(); Access.entries(mc.packetProcessor()).clear(); back = null; listing = null; shown.clear(); lookUntil = 0; asks = 0; menuWanted = false; }
        if (f.id == 1) plainRole = -1;
    }
    static int plainRole, checked;

    // ---- who decides about time
    static final UUID HOST = new UUID(0, 99);
    static UUID id(int friend) { return new UUID(0, friend); }
    /** The world stands still for a menu, which can be the host's own. */
    static boolean own;
    static Save wanted; static boolean saveNow, slow;
    /** How long friend 0 holds a rewind, and what the host's own one is held until. */
    static long lookUntil; static boolean asked, stands; static int theirs = Wire.settings(5, 10), handed, seen;
    static Wire.Listing listing; static final Set<Integer> shown = new HashSet<>();
    static int covered, transfers, menus, looks, alone, held, mirrored;
    /** Rewinds friend 0 asked for since the last one, whether they've asked for the menu, and when the world last carried on. */
    static int asks, late; static boolean menuWanted; static long wentOn;

    static void moderators() throws Exception {
        Moderator.game = new Moderator.Game() {
            @Override Wire.Person you() { return server ? null : new Wire.Person(HOST, "host"); }
            @Override int slowTickRate() { return 7; }
            @Override int seconds() { return server ? 0 : 5; }
            @Override boolean hasSecondsKey() { return !server; }
            @Override Party.Guest next() { return server ? Party.first(0) : null; }
            @Override boolean busy() { return Side.frozen; }
            @Override void save() { saveNow = true; }
            @Override boolean saving() { return saveNow; }
            @Override long nanos() { return t * 1_000_000; }
            @Override void rewind(java.util.function.Supplier<Save> s, boolean stay) { wanted = s.get(); }
            @Override void rewindSeconds() { wanted = saves.isEmpty() ? null : saves.get(saves.size() / 2); }
            @Override void slowMotion() { slow = !slow; }
            @Override void hold() { note("their menu opens"); stands = true; Party.hold(true); }
            @Override void picture(Party.Guest to, Save s) { to.send(new ClientboundCustomPayloadPacket(new Wire.Picture(s.number, new byte[]{1}))); }
            @Override void handedToYou() { handed++; }
        };
        Remote.game = new Remote.Game() {
            @Override void send(Wire.Order o) { if (o.ask() == Wire.Ask.MENU) menuWanted = o.number() != 0; if (friends[0].here) friends[0].up(new ServerboundCustomPayloadPacket(o)); }
            @Override void list(Wire.Listing l) { listing = l; }
            @Override void picture(Wire.Picture p) { check(shown.remove(p.number()), "a picture nobody asked for"); seen++; }
            @Override void handedToYou() { }
            @Override int settings() { return theirs; }
            @Override boolean openMenu() { menus++; return r.nextInt(10) > 0; }
            @Override boolean menuShows() { if (r.nextInt(400) > 0) return true; covered++; menuWanted = false; return false; }
            @Override void look(net.minecraft.client.KeyMapping key, boolean stay) { if (!asked) lookUntil = 0; asked = false; }
            @Override boolean looks() { return t < lookUntil; }
            @Override long nanos() { return t * 1_000_000; }
        };
        Field instance = Minecraft.class.getDeclaredField("instance"); U.putObject(U.staticFieldBase(instance), U.staticFieldOffset(instance), mc);
    }

    /** What whoever plays friend 0 does with the keys. */
    static void keys(boolean busy) {
        if (Follower.goingBack()) return;
        if (Remote.menuIsUp()) {
            check(!menuWanted || stands || Side.frozen || t - wentOn < 600, "friend 0 has the menu open and the world goes on");
            if (!busy || r.nextInt(60) == 0) Remote.closeMenu();
            else if (r.nextInt(40) == 0) hold(() -> Remote.rewindTo(new Save(saves.isEmpty() ? 5 : saves.get(r.nextInt(saves.size())).number)));
            else if (r.nextInt(80) == 0 && listing != null && !listing.others().isEmpty()) { Remote.send(Wire.Ask.HAND_OVER, 0, listing.others().get(r.nextInt(listing.others().size())).id().toString()); Remote.closeMenu(); }
            else if (r.nextInt(20) == 0 && shown.isEmpty() && listing != null && !listing.saves().isEmpty()) { int n = listing.saves().getFirst().number(); shown.add(n); Remote.send(Wire.Ask.PICTURE, n); }
            return;
        }
        if (!busy || !Remote.on()) return;
        if (r.nextInt(150) == 0) Remote.askForMenu(null);
        if (r.nextInt(150) == 0) hold(r.nextBoolean() ? Remote::rewindToLast : Remote::rewindSeconds);
        if (r.nextInt(100) == 0) Remote.send(Wire.Ask.SAVE, 0);
        if (r.nextInt(300) == 0) Remote.send(Wire.Ask.SLOW_MOTION, 0);
        if (r.nextInt(300) == 0) theirs = Wire.settings(1 + r.nextInt(10), r.nextInt(31));
    }
    static void hold(Runnable rewind) { lookUntil = t + (r.nextInt(3) == 0 ? r.nextInt(3000) : r.nextInt(80)); asked = true; asks++; rewind.run(); }

    static void say(Friend f, Packet<?> p) { if (!Party.mutes(f.link)) f.down(p); }
    static void everything(Party.Guest g) { for (Friend f : friends) if (f.guest == g) g.send(new Everything(f, told[f.id], heard[f.id])); }

    static void setUp() throws Exception {
        Party.hands = new Party.Hands() {
            @Override void remember(Party.Guest g) { int f = friend(g).id; countedBefore[f] = counted[f]; }
            @Override void look(Party.Guest g, Save s) { }
            @Override void tell(Party.Guest g) { everything(g); }
            @Override void tellAll(Party.Guest g) { int f = friend(g).id; counted[f] = countedBefore[f]; everything(g); }
            @Override void show(Party.Guest g) { }
            @Override void sendAway(Party.Guest g) { Friend f = friend(g); sentAway++; if (Moderator.is(g.listener)) selfSent++; note(f.id + " wasn't there yet"); gone(f); }
            @Override void refuse(Party.Guest g, net.minecraft.network.chat.Component why) { check(false, "someone was thrown out: " + why); }
            @Override boolean connected(Party.Guest g) { return ((RealLink) g.listener).open; }
            @Override void onServer(Runnable what) { tasks.add(what); }
        };
        Follower.game = new Follower.Game() {
            @Override boolean hosting() { return false; }
            @Override void answer(Packet<?> p) { if (Signal.of(((ServerboundPongPacket) p).getId()) == Signal.CANT) friends[0].confused = true; friends[0].up(p); }
            @Override boolean ready(Minecraft c) { return r.nextInt(40) > 0; }
            @Override void copy(Minecraft c, Save s, List<Save.Pending> before) {
                check(!Remote.menuIsUp(), "friend 0 has the menu open in " + s);
                if (r.nextInt(60) == 0) throw new RuntimeException("made up");
                s.toClient.addAll(before); note("0 copies at " + friends[0].told + ", waiting: " + before.size()); copies.put(s, new int[]{friends[0].told, friends[0].did, friends[0].wrote});
            }
            @Override void copied(Minecraft c, Save s) { }
            @Override void goBack(Minecraft c, Save s) {
                if (r.nextInt(25) == 0) throw new RuntimeException("made up");
                int[] then = copies.get(s); note("0 goes back to " + then[0] + ", waiting then: " + s.toClient.size()); friends[0].told = then[0]; friends[0].did = then[1]; friends[0].wrote = then[2]; back = s; drawn = t + r.nextInt(r.nextInt(6) == 0 ? 4000 : 300);
            }
            @Override void letGo(Minecraft c) { }
            @Override void hold() { }
            @Override long nanos() { return t * 1_000_000; }
        };
        Side.here = SIDE;
        mc = (Minecraft) U.allocateInstance(Minecraft.class);
        moderators();
        ear = (PacketListener) Proxy.newProxyInstance(PartyTest.class.getClassLoader(), new Class<?>[]{ClientGamePacketListener.class}, (o, m, a) -> switch (m.getName()) {
            case "shouldHandleMessage", "isAcceptingMessages" -> true; case "hashCode" -> 7; case "equals" -> o == a[0]; case "toString" -> "ear"; default -> null; });
    }

    static int rewinds, exact, leaves;

    static void session(long seed) throws Exception {
        r = new Random(seed); t = 0; now = "session " + seed; server = seed % 2 == 1;
        Follower.reset(); Party.clear(); Saves.active.clear(); saves.clear(); worlds.clear(); copies.clear(); tasks.clear(); back = null;
        told = new int[FRIENDS]; heard = new int[FRIENDS]; counted = new int[FRIENDS]; paused = false; Side.frozen = false;
        own = stands = saveNow = slow = asked = false; wanted = null; lookUntil = 0; listing = null; shown.clear(); Saves.all.clear(); asks = 0; menuWanted = false; wentOn = -10000;
        plainRole = -1; long plainKeeps = 0;
        inbox = new PacketProcessor(Thread.currentThread());
        for (Field f : Minecraft.class.getDeclaredFields()) if (f.getType() == PacketProcessor.class) U.putObject(mc, U.objectFieldOffset(f), new PacketProcessor(Thread.currentThread()));
        for (int i = 0; i < FRIENDS; i++) {
            Friend f = friends[i] = new Friend(); f.id = i; f.plain = i == 1; f.fake = i == 2; f.slow = 2 + r.nextInt(150);
        }
        long tick = 0, frame = 0, theirFrame = 0, end = 25_000 + r.nextInt(10_000), calm = end - 8000, menu = -1, frozenAt = -1, go = 0;
        int number = 0, rate = 20; Save target = null;
        for (; t < end; t++) {
            boolean busy = t < calm;
            for (Friend f : friends) {
                if (!f.here && t < end - 3000 && r.nextInt(1500) == 0 && !Side.frozen && !paused || !f.here && t == calm - 1000 && !Side.frozen) {
                    RealLink link = (RealLink) U.allocateInstance(RealLink.class); link.id = f.id; link.open = true; f.link = link;
                    f.wrote = counted[f.id] = 0; f.here = true; f.in = f.confused = f.held = false; f.rate = 20; f.lastDown = f.lastUp = 0; f.sentAt = -1;
                    if (f.guest != null) Party.left(f.guest); // Nobody can be in twice.
                    f.guest = Party.add(new Wire.Person(id(f.id), "friend " + f.id), link, p -> { if (link.open) f.down(p); }, p -> Access.add(inbox, link, p));
                    order[f.id] = arrivals++; f.guest.send(new Everything(f, told[f.id], heard[f.id]));
                } else if (f.here && busy && (r.nextInt(6000) == 0 && !Side.frozen && !paused || !Moderator.you() && !Moderator.nobody() && (Remote.on() || f.id == 1) && r.nextInt(9000) == 0)) {
                    // The world hears nothing more from them, and forgets them at the end of its tick.
                    leaves++; note(f.id + " leaves"); gone(f);
                    // While everything stands still the world never gets around to that.
                    if (r.nextInt(3) > 0) Party.left(f.guest);
                }
                while (!f.toThem.isEmpty() && (long) f.toThem.peek()[0] <= t) {
                    Packet<?> p = (Packet<?>) f.toThem.poll()[1];
                    if (f.id > 0) f.waiting.add(p); else if (!Wire.takes(ear, p)) Access.add(mc.packetProcessor(), ear, p);
                }
                while (!f.toWorld.isEmpty() && (long) f.toWorld.peek()[0] <= t) {
                    Packet<?> p = (Packet<?>) f.toWorld.poll()[1];
                    if (p instanceof ServerboundPongPacket pong && Party.onPong(f.link, pong)) continue;
                    if (p instanceof net.minecraft.network.protocol.game.ServerboundChatAckPacket) { Party.says(f.link, p, inbox); continue; }
                    schedule(f.link, p);
                }
            }
            for (Runnable task : List.copyOf(tasks)) { tasks.remove(task); task.run(); }

            // The world's turn.
            if (t >= tick) {
                tick = t + 50;
                if (!Side.frozen) {
                    if (!paused) for (Friend f : friends) if (!f.here && f.guest != null) Party.left(f.guest);
                    inbox.processQueuedPackets();
                    if (!paused) {
                        for (Friend f : friends) if (f.here) for (int k = r.nextInt(4); k > 0; k--) say(f, new Word(f, told[f.id]++));
                        Party.Guest newcomer = Party.newcomer();
                        if (busy && (r.nextInt(8) == 0 || saveNow) || newcomer != null) {
                            boolean quiet = r.nextInt(3) > 0 && !saveNow && newcomer == null; int n = number++; saveNow = false;
                            Save s = new Save(quiet ? Trail.QUIET | n : n, quiet); s.there = true; if (!quiet) Saves.all.add(s);
                            s.people = new HashSet<>(); if (!server) s.people.add(HOST);
                            for (Friend f : friends) if (f.here) s.people.add(id(f.id));
                            if (newcomer != null) {
                                newcomer.welcomed = true; s.joined = newcomer.person.name(); joins++;
                                Friend f = friend(newcomer); check(f.here && f.in && !f.fake && s.people.contains(newcomer.person.id()), "a save for someone who isn't really there");
                            }
                            worlds.put(s, new int[][]{told.clone(), heard.clone(), counted.clone()}); saves.add(s); Saves.active.add(s);
                            Party.saved(s);
                            if (saves.size() > 14) drop(saves.get(r.nextInt(5)));
                        }
                    }
                }
            }

            // The host's frame.
            if (t >= frame) {
                frame = t + 8 + r.nextInt(12);
                List<Party.Guest> all = Party.met();
                if (busy && !own && !all.isEmpty() && r.nextInt(stands || Side.frozen ? 60 : 500) == 0) {
                    int k = r.nextInt(all.size() + (server ? 0 : 1)); UUID to = k == all.size() ? HOST : all.get(k).person.id(); note("a command puts " + to + " in charge");
                    UUID was = Moderator.id(); Moderator.handOver(to); boolean gone = k < all.size() && !Party.hands.connected(all.get(k)); check(gone ? Objects.equals(was, Moderator.id()) : k == all.size() ? Moderator.you() : to.equals(Moderator.id()), gone ? "someone who left is in charge" : "a command did nothing");
                    // Friend 0's game doesn't know yet that it isn't theirs anymore.
                    if (!Objects.equals(was, Moderator.id())) { commands++; asks += 2; wentOn = t; }
                }
                if (!Side.frozen) {
                    if (own && (t > menu || !busy)) {
                        own = false; note("menu closes"); Party.hold(false);
                        // The last thing done in it.
                        List<Wire.Person> others = Moderator.others();
                        if (busy && !others.isEmpty() && r.nextInt(3) > 0) Moderator.handOver(others.get(r.nextInt(others.size())).id());
                    } else if (busy && !paused && Moderator.you() && r.nextInt(300) == 0) { own = true; menu = t + r.nextInt(1500); note("menu opens"); Party.hold(true); }
                    if (stands && !Moderator.menu()) { stands = false; note("their menu is gone"); Party.hold(false); }
                    UUID was = Moderator.id();
                    Moderator.onFrame();
                    if (!Objects.equals(was, Moderator.id())) transfers++;
                    check(!Moderator.nobody() || Party.met().stream().noneMatch(Party.hands::connected), "nobody decides about time, and someone is here");
                    check(Moderator.id() == null || Party.met().stream().anyMatch(g -> Moderator.is(g.listener) && Party.hands.connected(g)), "someone who left decides about time");
                    if (server && was == null && Moderator.id() != null) {
                        firsts++; int at = -1; for (Friend f : friends) if (f.guest != null && Moderator.is(f.guest.listener)) at = f.id;
                        for (Party.Guest g : Party.met()) if (Party.hands.connected(g)) check(order[friend(g).id] >= order[at], "friend " + at + " decides about time, but friend " + friend(g).id + " came first");
                    }
                    paused = own || stands;
                    if (busy && Moderator.you() && r.nextInt(400) == 0) slow = !slow;
                    int pace = !slow ? 20 : Moderator.you() ? 7 : Moderator.slowTickRate();
                    if (pace != rate) Party.pace(rate = pace);
                    boolean mine = wanted == null;
                    if (mine && busy && !saves.isEmpty() && Moderator.you() && r.nextInt(120) == 0) wanted = saves.get(r.nextInt(3) == 0 ? r.nextInt(saves.size()) : saves.size() - 1);
                    if (wanted != null && saves.contains(wanted)) {
                        if (paused) { own = stands = paused = false; note("menu closes"); Party.hold(false); Moderator.menuGone(); }
                        target = wanted; wanted = null;
                        Side.frozen = true;
                        for (Save s : List.copyOf(saves)) if (s.quiet && saves.indexOf(s) > saves.indexOf(target)) drop(s);
                        note("stop, " + target);
                        Party.sendAway(target); for (Friend f : friends) check(!f.here || target.people.contains(id(f.id)), "friend " + f.id + " is in a world they weren't in");
                        Party.stop(target); rewinds++;
                        // Someone's still on their way in, and their game has just said that it's ready.
                        Access.add(inbox, COMING, net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket.INSTANCE);
                        Party.clear(Access.entries(inbox)); check(Access.entries(inbox).removeIf(e -> Access.entryListener(e) == COMING), "what someone on their way in said is lost");
                        for (Friend f : friends) if (f.here) { say(f, new Noise(f)); if (f.guest.exact) exact++; }
                        told = worlds.get(target)[0].clone(); heard = worlds.get(target)[1].clone();
                        for (Friend f : friends) if (f.here && f.guest.exact) counted[f.id] = worlds.get(target)[2][f.id];
                        for (Friend f : friends) if (f.here) say(f, new Noise(f));
                        frozenAt = t + r.nextInt(400); go = !mine ? 0 : frozenAt + (r.nextInt(3) == 0 ? r.nextInt(2500) : 0);
                    } else wanted = null;
                } else {
                    Moderator.onFrame();
                    if (t >= frozenAt && Party.everyoneBack(t - frozenAt) && t >= go && Moderator.looking()) looks++;
                }
                if (Side.frozen && t >= frozenAt && Party.everyoneBack(t - frozenAt) && t >= go && !Moderator.looking()) {
                    Party.clear(Access.entries(inbox));
                    Friend lead = friends[0]; check(!(lead.here && lead.guest.exact && Moderator.is(lead.guest.listener) && lead.guest.away()), "the world goes on, and the moderator's game isn't back yet"); if (Moderator.is(lead.guest == null ? null : lead.guest.listener) && t - frozenAt > 2000) late++;
                    // A server says how fast it goes right before.
                    if (busy && r.nextInt(5) == 0) { slow = !slow; Party.pace(rate = !slow ? 20 : Moderator.you() ? 7 : Moderator.slowTickRate()); }
                    note("go on"); Party.goOn(target);
                    Side.frozen = false; wentOn = t;
                    Party.chatGoesOn();
                }
            }

            // Their frames.
            if (t >= theirFrame) {
                theirFrame = t + 8 + r.nextInt(r.nextInt(50) == 0 ? 400 : 12);
                Friend f = friends[0];
                if (!Follower.held()) Remote.menuGone();
                if (f.in && !Follower.goingBack() && !Follower.held()) Follower.ready();
                if (f.here) { Remote.onFrame(); keys(busy); }
                Follower.onFrame(mc);
                if (Follower.goingBack() && t >= drawn && !Follower.waits(mc)) { if (asks == 1 && Remote.on()) { held++; check(t >= lookUntil, "a rewind carried on " + (lookUntil - t) + " ms before friend 0 let go"); } asks = 0; Follower.carryOn(mc, back); check(!Follower.goingBack(), "still going back"); }
                mc.packetProcessor().processQueuedPackets();
                if (f.in && !Follower.goingBack() && !Follower.held() && r.nextInt(3) > 0) f.up(new Act(f, f.did++));
                if (f.in && !Follower.goingBack() && r.nextInt(8) == 0) f.write();
                if (busy && r.nextInt(500) == 0) Follower.makeRoom(r.nextInt(3) > 0);
            }
            for (Friend f : friends) if (f.id > 0 && f.here && r.nextInt(16) == 0) {
                for (Packet<?> p : List.copyOf(f.waiting)) {
                    if (p instanceof Plain own) { if (!f.fake) own.handle(ear); }
                    else if (p instanceof ClientboundCustomPayloadPacket c) {
                        check(f.id == 1 && c.payload() instanceof Wire.Listing, "friend " + f.id + " was told " + name(p));
                        if (c.payload() instanceof Wire.Listing l && l.yours() != (plainRole == 1)) { plainRole = l.yours() ? 1 : -1; plainKeeps = t + r.nextInt(3000); if (l.yours() && r.nextInt(3) == 0) f.up(new ServerboundCustomPayloadPacket(new Wire.Order(Wire.Ask.MENU, 1, ""))); }
                    }
                    else if (!f.fake) switch (Signal.of(p)) {
                        case HELLO -> f.up(Signal.HI.pong(Signal.VERSION));
                        case SAVE -> f.up(Signal.DROPPED.pong(Signal.value(p)));
                        case SYNC, BEAT -> f.up(Signal.of(p).pong(Signal.value(p)));
                        case HOLD -> f.held = Signal.value(p) != 0;
                        case PACE -> f.rate = Signal.value(p);
                        case FORGET -> { }
                        default -> check(false, "friend 1 was asked for " + name(p));
                    }
                }
                f.waiting.clear();
                if (f.id == 1 && f.in && !f.guest.ready && !f.held) f.up(Signal.READY.pong(0));
                if (f.id == 1 && plainRole == 1 && (t > plainKeeps || !busy)) {
                    plainRole = 0; // Asked to hand it on, and until that has happened there's nothing more to say.
                    f.up(new ServerboundCustomPayloadPacket(new Wire.Order(Wire.Ask.HAND_OVER, 0, (r.nextBoolean() && friends[0].here && busy ? id(0) : HOST).toString())));
                    f.up(new ServerboundCustomPayloadPacket(new Wire.Order(Wire.Ask.HAND_OVER, 0, (server ? id(0) : HOST).toString())));
                    f.up(new ServerboundCustomPayloadPacket(new Wire.Order(Wire.Ask.MENU, 0, "")));
                }
                if (f.in && !f.held && r.nextInt(3) > 0) f.up(new Act(f, f.did++));
                if (f.in && !f.fake && r.nextInt(4) == 0) f.write();
            }
        }
        // Everything has had time to arrive: nobody may be left waiting, deaf or mute.
        check(!paused && !own && !stands && !Moderator.menu(), "the world waits for a menu" + (Moderator.menu() ? " of a friend" : ""));
        check(!Moderator.looking(), "a rewind is still held");
        check(!Remote.menuIsUp(), "friend 0's menu is still up");
        check(Remote.on() ? !Moderator.you() && friends[0].here : Moderator.you() || Moderator.nobody() || plainRole != -1, "nobody decides about time, or two do: " + Moderator.id() + (server ? " on a server" : "") + ", friend 0 " + Remote.on() + (friends[0].here ? " here" : "") + ", friend 1 " + plainRole + (friends[1].here ? " here" : ""));
        check(server ? !Moderator.you() : !Moderator.nobody(), "the wrong kind of world");
        if (Remote.on()) {
            alone++;
            check(Moderator.slowTickRate() == Wire.slowTickRate(theirs) && Moderator.rewindSeconds() == Wire.seconds(theirs), "the host goes by other settings than friend 0's");
            check(listing != null && listing.saves().equals(Saves.all.stream().map(Wire.Entry::of).toList()), "friend 0's menu shows other saves");
            check(listing != null && listing.others().equals(Moderator.others()), "friend 0's menu shows other people");
        }
        check(!Side.frozen, "the world never carried on");
        check(!Follower.goingBack() && !Follower.held(), "a game stood still for good");
        for (Friend f : friends) {
            if (!f.here) continue;
            check(f.fake || f.guest.welcomed || !f.guest.ready, "no save from when friend " + f.id + " came in");
            check(f.fake || f.guest.ready, "friend " + f.id + " never said they see everything");
            check(f.guest.met != f.fake, "friend " + f.id + (f.fake ? " answered" : " never answered"));
            if (f.fake) { check(!f.guest.mute, "the made up one isn't told anything"); continue; }
            check(f.id == 0 || !f.held && f.rate == rate, "friend 1 runs at " + f.rate + (f.held ? " and stands still" : ""));
            check(!f.guest.deaf && !f.guest.mute, "friend " + f.id + (f.guest.deaf ? " isn't listened to" : " isn't told anything"));
            check(told[f.id] - f.told < 60 && told[f.id] >= f.told, "friend " + f.id + " is behind: " + f.told + " of " + told[f.id]);
            check(f.did - heard[f.id] < 60 && f.did >= heard[f.id], "the world is behind friend " + f.id + ": " + heard[f.id] + " of " + f.did);
            check(f.wrote - counted[f.id] < 60 && f.wrote >= counted[f.id], "the world hasn't read what friend " + f.id + " wrote: " + counted[f.id] + " of " + f.wrote);
        }
        check(Follower.rate() == rate || !friends[0].here, "the friend runs at " + Follower.rate() + " and the host at " + rate);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void schedule(PacketListener l, Packet p) {
        for (Method m : PacketProcessor.class.getMethods()) if (m.getName().equals("scheduleIfPossible")) try { m.invoke(inbox, l, p); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    static void drop(Save s) { saves.remove(s); Saves.all.remove(s); if (wanted == s) wanted = null; Saves.active.remove(s); worlds.remove(s); s.release(); }

    /** Every message arrives the way it was sent. */
    static void messages() {
        Random r = new Random(5);
        for (int i = 0; i < 3000; i++) {
            Wire.Order order = new Wire.Order(Wire.Ask.values()[r.nextInt(Wire.Ask.values().length)], r.nextInt(3) == 0 ? -1 : r.nextInt(1 << 20), r.nextBoolean() ? "" : "Näme " + r.nextInt());
            check(sent(Wire.Order.CODEC, order).equals(order), "sent " + order);
            List<Wire.Entry> entries = new ArrayList<>(); List<Wire.Person> people = new ArrayList<>();
            for (int k = r.nextInt(30); k > 0; k--) entries.add(new Wire.Entry(r.nextInt(500), r.nextBoolean() ? "" : "a" + r.nextInt(), r.nextBoolean(), r.nextBoolean() ? "" : "j" + r.nextInt(), r.nextLong() >>> 20, r.nextBoolean(), r.nextBoolean() ? List.of() : List.of("key.jump", "key.use")));
            for (int k = r.nextInt(5); k > 0; k--) people.add(new Wire.Person(new UUID(r.nextLong(), r.nextLong()), "p" + k));
            Wire.Listing l = new Wire.Listing(r.nextBoolean(), entries, r.nextInt(500) - 1, people);
            check(sent(Wire.Listing.CODEC, l).equals(l), "sent " + l);
            byte[] png = new byte[r.nextInt(4000)]; r.nextBytes(png); Wire.Picture picture = new Wire.Picture(r.nextInt(500), png), got = sent(Wire.Picture.CODEC, picture);
            check(got.number() == picture.number() && Arrays.equals(got.png(), png), "sent a picture");
        }
        for (int rate = 1; rate <= 10; rate++) for (int s = 0; s <= 30; s++) check(Wire.slowTickRate(Wire.settings(rate, s)) == rate && Wire.seconds(Wire.settings(rate, s)) == s, "settings " + rate + " " + s);
        for (int bad : new int[]{0, -1, Integer.MIN_VALUE, Integer.MAX_VALUE}) check(Wire.slowTickRate(bad) >= 1 && Wire.slowTickRate(bad) <= 10 && Wire.seconds(bad) >= 0 && Wire.seconds(bad) <= 30, "settings " + bad);
    }
    /** The menu of a moderator shows the host's saves, but with the copies their own game has. */
    @SuppressWarnings("unchecked")
    static void lists() throws Exception {
        Object options = U.allocateInstance(net.minecraft.client.Options.class); Field name = net.minecraft.client.KeyMapping.class.getDeclaredField("name");
        for (Field k : net.minecraft.client.Options.class.getDeclaredFields()) if (k.getType() == net.minecraft.client.KeyMapping.class) {
            Object key = U.allocateInstance(net.minecraft.client.KeyMapping.class); U.putObject(key, U.objectFieldOffset(name), "key." + k.getName()); U.putObject(options, U.objectFieldOffset(k), key);
        }
        for (Field k : Minecraft.class.getDeclaredFields()) if (k.getType() == net.minecraft.client.Options.class) U.putObject(mc, U.objectFieldOffset(k), options);
        Remote.Game real = new Remote.Game();
        Random r = new Random(6); Field f = Follower.class.getDeclaredField("saves"); f.setAccessible(true); Map<Integer, Save> own = (Map<Integer, Save>) f.get(null);
        for (int i = 0; i < 20000; i++) {
            if (r.nextInt(50) == 0) { own.clear(); real.list(Wire.Listing.NOT_YOURS); check(Saves.all.isEmpty() && Saves.current() == null, "the list isn't empty"); }
            for (int n = 0; n < 12; n++) if (r.nextInt(12) == 0) { if (own.remove(n) == null) own.put(n, new Save(n)); }
            List<Wire.Entry> entries = new ArrayList<>(); List<Integer> numbers = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)); Collections.shuffle(numbers, r);
            for (int n : numbers.subList(0, r.nextInt(12))) entries.add(new Wire.Entry(n, r.nextBoolean() ? "" : "name " + r.nextInt(5), n == 0, n % 5 == 1 ? "friend" : "", 1_700_000_000_000L + n * 1000L, r.nextInt(5) > 0, n % 2 == 0 ? List.of() : List.of("key.keyJump", "key.keyUp")));
            int star = entries.isEmpty() ? -1 : entries.get(r.nextInt(entries.size())).number();
            Map<Integer, Save> before = new HashMap<>(); for (Save s : Saves.all) before.put(s.number, s);
            real.list(new Wire.Listing(true, entries, star, List.of())); mirrored++;
            check(Saves.all.size() == entries.size(), Saves.all.size() + " saves instead of " + entries.size());
            for (int k = 0; k < entries.size(); k++) {
                Wire.Entry e = entries.get(k); Save s = Saves.all.get(k);
                check(s.number == e.number() && Objects.equals(s.name == null ? "" : s.name, e.name()) && Objects.equals(s.joined == null ? "" : s.joined, e.joined()) && s.initial == e.initial() && s.canRewind() == e.there(), "another save at " + k);
                check(own.get(e.number()) == null || s == own.get(e.number()), "not their own copy of " + e.number());
                check(own.get(e.number()) != null || !before.containsKey(e.number()) || own.containsValue(before.get(e.number())) || s == before.get(e.number()) , "a new one for " + e.number());
                if (own.get(e.number()) == null && !before.containsKey(e.number())) check(Wire.Entry.of(s).equals(e), Wire.Entry.of(s) + " instead of " + e);
            }
            check(star < 0 || Saves.current() != null && Saves.current().number == star, "another star");
        }
        own.clear(); real.list(Wire.Listing.NOT_YOURS);
    }
    static <T extends CustomPacketPayload> T sent(net.minecraft.network.codec.StreamCodec<FriendlyByteBuf, T> codec, T what) {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer()); codec.encode(buf, what); T got = codec.decode(buf); check(!buf.isReadable(), "something was left over"); return got;
    }

    record Numbered(int n) implements Plain { public void handle(PacketListener l) { } }
    /** The host's messages keep coming in, on a thread of their own, while the ones from the save are put in front of them. */
    static void inOrder() throws Exception {
        var goingBack = Follower.class.getDeclaredField("goingBack"); goingBack.setAccessible(true);
        for (Field f : Minecraft.class.getDeclaredFields()) if (f.getType() == PacketProcessor.class) U.putObject(mc, U.objectFieldOffset(f), new PacketProcessor(Thread.currentThread()));
        var queue = Access.entries(mc.packetProcessor()); int late = 0;
        var comesIn = mc.packetProcessor().getClass().getMethod("scheduleIfPossible", PacketListener.class, Packet.class);
        for (int round = 0; round < 3000; round++) {
            queue.clear();
            Save save = new Save(1); int[] next = {0};
            for (int i = 0; i < 20; i++) save.toClient.add(new Save.Pending(ear, new Numbered(next[0]++)));
            Access.add(mc.packetProcessor(), ear, Signal.GO.ping(0));
            for (int i = 0; i < 20; i++) Access.add(mc.packetProcessor(), ear, new Numbered(next[0]++));
            goingBack.set(null, save);
            var going = new java.util.concurrent.CountDownLatch(1);
            Thread net = new Thread(() -> { going.countDown(); try { for (int i = 0; i < 300; i++) comesIn.invoke(mc.packetProcessor(), ear, new Numbered(next[0]++)); } catch (ReflectiveOperationException e) { e.printStackTrace(); } });
            net.start(); going.await();
            Follower.carryOn(mc, save);
            if (net.isAlive()) late++;
            net.join();
            int n = 0; boolean right = true;
            for (Object e : queue) right &= Access.entryPacket(e) instanceof Numbered m && m.n == n++;
            check(right && n == 340, "messages out of order after a rewind, " + n + " of 340");
        }
        queue.clear(); check(late > 300, "only " + late + " times something came in meanwhile");
        System.out.println("In order: something came in meanwhile " + late + " of 3000 times");
    }

    static Party.Guest comes(int id) throws Exception {
        RealLink link = (RealLink) U.allocateInstance(RealLink.class); link.id = id; link.open = true;
        return Party.add(new Wire.Person(id(id), "friend " + id), link, p -> { }, p -> { });
    }

    /** Someone with a slow game came in first, and someone with a fast one right after. */
    static void first() throws Exception {
        long wait = 60_000_000_000L; now = "first"; Party.clear(); check(Party.first(wait) == null, "someone is first in an empty world");
        Party.Guest slow = comes(1); Thread.sleep(2); Party.Guest fast = comes(0);
        check(Party.first(wait) == null && Party.first(0) == null, "nobody has answered yet"); fast.met = true;
        check(Party.first(wait) == null, "it didn't wait for whoever came first"); check(Party.first(0) == fast, "it waits forever for someone who never answers"); slow.met = true;
        check(Party.first(wait) == slow && Party.first(0) == slow, "whoever came first isn't it"); Party.left(slow);
        check(Party.first(wait) == fast, "whoever is left isn't it"); Thread.sleep(2); Party.Guest again = comes(1); again.met = true;
        check(Party.first(wait) == fast, "coming back doesn't make anyone first again"); Party.clear();
    }

    public static void main(String[] a) throws Exception {
        for (Signal s : Signal.values()) for (int v : new int[]{0, 1, 19, 0x7FFF, 0x8000, 0xFFFF}) {
            check(Signal.of(s.with(v)) == s && Signal.value(s.with(v)) == v, "message " + s + " " + v);
        }
        check(Signal.of(0) == null && Signal.of(-1) == null && Signal.of(0x5280_0000) == null, "someone else's ping");
        setUp();
        messages(); lists(); inOrder(); first(); CommandTest.run();
        long start = System.nanoTime(); int sessions = 0;
        long first = Long.getLong("party.from", 0);
        for (; sessions < Integer.getInteger("party.count", 400) && System.nanoTime() - start < 25_000_000_000L && wrong < 200; sessions++) session(first + sessions);
        System.out.println("DRYPARTY " + wrong + " wrong of " + checks + " checks in " + sessions + " sessions, " + rewinds + " rewinds, " + exact + " of a friend's game by itself, " + leaves + " times someone left, " + transfers + " times the moderator changed, " + commands + " by a command, " + firsts + " times whoever came first got it, " + menus + " menus of a friend, " + looks + " frames held by one, " + seen + " pictures, friend 0 had it at the end " + alone + " times, " + held + " rewinds waited for friend 0, " + late + " of them more than 2 seconds because their game was slow, " + mirrored + " lists copied, " + joins + " saves for someone coming in, " + sentAway + " put out by a rewind (" + selfSent + " times their own)");
        check(sessions < 100 || joins > 200 && sentAway > 100, "too few tried");
    }
}
