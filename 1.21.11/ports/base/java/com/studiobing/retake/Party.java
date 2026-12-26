package com.studiobing.retake;

import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.state.Resync;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.WorldAccess;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatAckPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Friends in your world. Time in it is up to one player alone: only the {@link Moderator} can save, rewind and slow it down,
 * and everyone else goes along. This is the host's side of that, {@link Follower} is a friend's.
 *
 * <p>Everyone has this mod, or they can't come in (see {@link Door}). So a friend gets a rewind that's as clean as yours:
 * their game copies itself at every save, goes back with the world and carries on at the same moment. If it has no copy of
 * that save because they came later, the world tells it everything that's different now (see {@link Resync}).
 */
public final class Party {
    /** The game's usual tick rate. */
    private static final int FULL = 20;
    /** A rewind doesn't wait any longer than this for friends to be back as well. They carry on a little later then. */
    private static final long MAX_WAIT_MILLIS = 2000;
    /** Theirs is the screen that's recorded, so they get as long as you would (see {@link Timeline}), and a bit for the way there. */
    private static final long MAX_WAIT_FOR_MODERATOR_MILLIS = 16000;
    private static final long BEAT_NANOS = 5_000_000_000L;
    /** A game that hasn't copied itself by now, or isn't back by now, never will. */
    private static final long GIVE_UP_NANOS = 20_000_000_000L;
    /** A single slow copy doesn't make a slow computer. */
    private static final int SMOOTH = 8;

    /** One friend's connection. If they leave and come back it's another one. */
    static final class Guest {
        final Wire.Person person;
        final PacketListener listener;
        final long came = System.nanoTime();
        /** To their game, and what's handled as if it had just come from there. */
        private final Consumer<Packet<?>> wire, catchUp;
        /** Their game has answered. A player that's made up by another mod never does, so nothing may wait for it. */
        volatile boolean met;
        /** They see everything there is to see, and there's a save from when they came in. */
        volatile boolean ready, welcomed;
        /** For how long their game stands still for a quiet save, in milliseconds. */
        volatile double stands;
        /** What their game is sending right now, by what it's about. Only their connection's thread uses it. */
        final Map<Integer, ByteArrayOutputStream> parcels = new HashMap<>();
        /** Nothing but signals goes out to them: a rewind is putting the world back. */
        volatile boolean mute;
        /** What they do doesn't count until their game has caught up. */
        volatile boolean deaf;
        /** Their game goes back to the save by itself. */
        volatile boolean exact;
        /** The save it's going back to, until it's there, or -1. */
        private int goingTo = -1;
        /** Rewinds their game hasn't said anything about yet, each with what they had just written at that save. */
        private final Deque<List<Packet<?>>> unanswered = new ArrayDeque<>();
        private long since;
        /** They couldn't, so they have to be told everything. */
        private volatile boolean lost;
        /** What they were doing at the save, for when their game is back. Null until the world carries on. */
        private @Nullable List<Save.Pending> later;
        private int syncs, syncing = -1;
        /** Which keys they were last holding, if that got lost. */
        private @Nullable Packet<?> input, sprint;
        /** What they wrote while the world stood still. */
        private final List<Packet<?>> said = new ArrayList<>();
        /** What they wrote before a rewind that their own game makes too, in case it can't. The first so many were in line before the rest. */
        private final List<Packet<?>> undone = new ArrayList<>();
        private int undoneInLine;
        /** What they had just written at the save their game goes back to, until the world has read it again. */
        private List<Packet<?>> justWritten = List.of();
        /** What their game shows, from right before a rewind, if it can't go back by itself. */
        private Resync.@Nullable Known known;
        /** Their connection as it was before the rewind. */
        private Copier.@Nullable Node before;

        Guest(Wire.Person person, PacketListener listener, Consumer<Packet<?>> wire, Consumer<Packet<?>> catchUp) {
            this.person = person;
            this.listener = listener;
            this.wire = wire;
            this.catchUp = catchUp;
        }

        void send(Packet<?> packet) {
            wire.accept(packet);
        }

        /** Whatever they send from before they've heard of this is thrown away. */
        synchronized void sync() {
            deaf = true;
            syncing = ++syncs & 0xFFFF;
            send(Signal.SYNC.ping(syncing));
        }

        synchronized void synced(int number) {
            if (number != syncing) return;
            syncing = -1;
            deaf = false;
            if (input != null) catchUp.accept(input);
            if (sprint != null) catchUp.accept(sprint);
            input = sprint = null;
        }

        /** A game only says it when a key goes down or up. If that was missed, a friend would sneak on forever. */
        synchronized void missed(Packet<?> packet) {
            if (exact) return;
            if (packet instanceof ServerboundPlayerInputPacket) input = packet;
            if (packet instanceof ServerboundPlayerCommandPacket command && (command.getAction() == ServerboundPlayerCommandPacket.Action.START_SPRINTING
                    || command.getAction() == ServerboundPlayerCommandPacket.Action.STOP_SPRINTING)) sprint = packet;
        }

        /**
         * Something about chat, which the game doesn't put in line with everything else. Both sides keep count of it, though, so
         * here it is, and a save knows of it like of anything else they do.
         */
        synchronized void says(Packet<?> packet) {
            if (!unanswered.isEmpty()) undone.add(packet);
            else if (Side.frozen || lost || !said.isEmpty()) said.add(packet);
            else catchUp.accept(packet);
        }

        synchronized void chatGoesOn() {
            if (Side.frozen || lost) return;
            said.forEach(catchUp);
            said.clear();
        }

        /** This was still in line when the world went back, and so did they. */
        synchronized void undo(Packet<?> packet) {
            if (chat(packet)) undone.add(undoneInLine++, packet);
        }

        /** Their game has said how the last rewind went, so what comes from now on is from after it. */
        private void forgetUndone() {
            undone.clear();
            undoneInLine = 0;
        }

        /** The world is about to go back to a save. */
        synchronized void stop(int number, boolean copied, List<Packet<?>> writtenThen) {
            exact = copied;
            deaf = true;
            lost = false;
            later = null;
            syncing = -1;
            input = sprint = null;
            goingTo = copied ? number : -1;
            since = System.nanoTime();
            if (!copied) {
                // They're still at the save before, or on their way there.
                said.addAll(0, justWritten);
                justWritten = List.of();
                return;
            }
            justWritten = writtenThen;
            if (unanswered.isEmpty()) forgetUndone();
            undone.addAll(said);
            said.clear();
            unanswered.add(writtenThen);
            send(Signal.REWIND.ping(number));
        }

        /** Whether the world still has to wait for them. */
        synchronized boolean away() {
            return exact && goingTo >= 0;
        }

        synchronized boolean awayForever() {
            return away() && System.nanoTime() - since > GIVE_UP_NANOS;
        }

        /** Their game said how a rewind went. Returns whether it was the last one, and not one that's long over. */
        synchronized boolean answered(boolean went) {
            List<Packet<?>> then = unanswered.poll();
            if (unanswered.isEmpty()) return true;
            if (went) {
                // In case they can't go on to the next one, this is where they are.
                forgetUndone();
                undone.addAll(then);
                undoneInLine = then.size();
            }
            return false;
        }

        /** Their game is back. If the world has carried on already, what they were doing at the save happens now. */
        synchronized void back(int number) {
            forgetUndone();
            if (goingTo != number) return;
            goingTo = -1;
            deaf = false;
            if (later != null) catchUp(later);
            later = null;
        }

        /** Their game can't go back. Returns whether the world has carried on already, so that they have to be told now. */
        synchronized boolean cant(int number) {
            // They did say it.
            said.addAll(0, undone);
            forgetUndone();
            if (goingTo != number) return false;
            goingTo = -1;
            exact = false;
            lost = true;
            justWritten = List.of();
            boolean now = later != null;
            later = null;
            return now;
        }

        /** The world carries on. Returns whether they do too, or have to be told what's different. */
        synchronized boolean goOn(List<Save.Pending> theirs) {
            mute = false;
            if (!exact) return false;
            if (goingTo >= 0) later = new ArrayList<>(theirs);
            else catchUp(theirs);
            return true;
        }

        private void catchUp(List<Save.Pending> theirs) {
            for (Save.Pending p : theirs) catchUp.accept(p.packet());
            justWritten = List.of();
        }
    }

    /** What this does to a friend's player and their game. The tests have one that's a lot simpler. */
    static class Hands {
        /** Server thread. Their connection as it is now, to put it back if their game can't follow. */
        void remember(Guest guest) {
            guest.before = new Copier.Capture().root(guest.listener);
        }

        void look(Guest guest, Save save) {
            guest.known = Resync.look(player(guest), save);
        }

        /** Tells their game what's different after a rewind. */
        void tell(Guest guest) {
            Resync.tell(player(guest), guest.known);
        }

        /** The same if nobody knows what their game shows, so it starts from nothing. */
        void tellAll(Guest guest) {
            ServerPlayer player = player(guest);
            Retake.LOG.warn("{} couldn't go back by themselves", player.getName().getString());
            WorldAccess.lookAway(player);
            // The connection was put back together with the world, but their end of it wasn't.
            if (guest.before != null) {
                Runnable keepAlive = WorldAccess.keepAlive(player.connection);
                new Copier.Restore().root(guest.before);
                keepAlive.run();
            }
            Resync.tell(player, null);
            Resync.tellLocatorBar(player, Set.of());
        }

        void show(Guest guest) {
            WorldAccess.lookAround(player(guest));
        }

        /** They weren't in the game at the save the world goes back to, so they aren't anymore. */
        void sendAway(Guest guest) {
            ServerPlayer player = player(guest);
            Component why = beforeJoining();
            Retake.LOG.info("{} wasn't in the game yet", player.getName().getString());
            player.connection.disconnect(why);
            WorldAccess.takeOut(player, why);
        }

        /** Only a game without this mod, or with one that's too old or too new, gets this far and has to go. */
        void refuse(Guest guest, Component why) {
            player(guest).connection.disconnect(why);
        }

        boolean connected(Guest guest) {
            return WorldAccess.connection((ServerGamePacketListenerImpl) guest.listener).isConnected();
        }

        void onServer(Runnable what) {
            MinecraftServer now = server;
            if (now != null) now.execute(what);
        }
    }

    static Hands hands = new Hands();

    private static final Map<PacketListener, Guest> GUESTS = new ConcurrentHashMap<>();
    /** Saves that some friend's game hasn't copied itself for yet. */
    private static final List<Save> OPEN = new CopyOnWriteArrayList<>();
    private static volatile @Nullable MinecraftServer server;
    private static volatile @Nullable PacketListener host;
    /** Whether the saves menu is open, and the tick rate right now. */
    private static volatile boolean held;
    private static volatile int rate = FULL;
    private static long lastBeat;

    // ================================================================ who's here

    /** Server thread, end of every tick. */
    static void tick(MinecraftServer now) {
        ServerPlayer you = Side.here.you(now);
        if (server != now) {
            clear();
            server = now;
        }
        if (you == null && Side.here.hosted()) return;
        host = you == null ? null : you.connection;
        List<ServerPlayer> players = now.getPlayerList().getPlayers();
        if (players.size() <= (you == null ? 0 : 1) && GUESTS.isEmpty()) return;
        for (ServerPlayer player : players) {
            if (player == you || GUESTS.containsKey(player.connection)) continue;
            Reopen.arrives(player);
            ServerState.arrived(player);
            Guest guest = add(new Wire.Person(player.getUUID(), player.getGameProfile().name()), player.connection, WorldAccess.connection(player.connection)::send,
                    packet -> WorldAccess.add(now.packetProcessor(), player.connection, packet));
            guest.welcomed = Reopen.returns(player);
        }
        for (Guest guest : GUESTS.values()) {
            if (players.stream().noneMatch(player -> player.connection == guest.listener)) left(guest);
            else if (guest.awayForever()) cant(guest, guest.goingTo);
        }
        for (Save save : OPEN) if (System.nanoTime() - save.askedAt > GIVE_UP_NANOS) save.asked.clear();
        OPEN.removeIf(save -> save.asked.isEmpty());
    }

    static void left(Guest guest) {
        GUESTS.remove(guest.listener);
        for (Save save : OPEN) save.asked.remove(guest.listener);
        for (Save save : Saves.active) save.copied.remove(guest.listener);
    }

    static Component beforeJoining() {
        return Component.translatableWithFallback("retake.door.before_joining", "World rewound to before joining");
    }

    private static ServerPlayer player(Guest guest) {
        return ((ServerGamePacketListenerImpl) guest.listener).player;
    }

    /** Someone came in. They're told what's going on, all in one go, so nothing can change in between. */
    static Guest add(Wire.Person person, PacketListener listener, Consumer<Packet<?>> wire, Consumer<Packet<?>> catchUp) {
        Guest guest = new Guest(person, listener, wire, catchUp);
        synchronized (GUESTS) {
            GUESTS.put(listener, guest);
            guest.send(Signal.HELLO.ping(Signal.VERSION));
            if (held) guest.send(Signal.HOLD.ping(1));
            if (rate != FULL) guest.send(Signal.PACE.ping(rate));
        }
        return guest;
    }

    static void clear() {
        GUESTS.clear();
        OPEN.clear();
        Moderator.clear();
        // The world may still be running when you leave it. Then it forgets them itself, once it's closed.
        MinecraftServer now = server;
        if (now == null || now.isSameThread()) ServerState.allLeft();
        host = null;
        server = null;
        held = false;
        rate = FULL;
    }

    /** Whether someone with this name is here. */
    static boolean here(String name) {
        for (Guest guest : GUESTS.values()) if (guest.person.name().equals(name)) return true;
        return false;
    }

    static boolean isGuest(PacketListener listener) {
        return GUESTS.containsKey(listener);
    }

    /** Whether there's anyone but you. */
    public static boolean any() {
        return !GUESTS.isEmpty();
    }

    static boolean here(Guest guest) {
        return GUESTS.get(guest.listener) == guest;
    }

    /** Any thread. */
    static @Nullable Guest guestAt(PacketListener listener) {
        return GUESTS.get(listener);
    }

    /** The friend with this id, if their game has answered. */
    static @Nullable Guest guest(UUID id) {
        for (Guest guest : GUESTS.values()) if (guest.met && guest.person.id().equals(id)) return guest;
        return null;
    }

    /** Every friend whose game has answered, whoever came first being first. */
    static List<Guest> met() {
        return GUESTS.values().stream().filter(guest -> guest.met).sorted(Comparator.comparingLong(guest -> guest.came)).toList();
    }

    /**
     * Whoever came first of everyone who's here and isn't just leaving, or null as long as their game hasn't answered. A slow computer must not lose
     * to a fast one that came in after it.
     *
     * @param wait for how long that can take, in nanoseconds. After that it's a player made up by another mod, who never answers
     */
    static @Nullable Guest first(long wait) {
        long now = System.nanoTime();
        Guest first = GUESTS.values().stream().filter(guest -> hands.connected(guest) && (guest.met || now - guest.came < wait)).min(Comparator.comparingLong(guest -> guest.came)).orElse(null);
        return first != null && first.met ? first : null;
    }

    /** Someone who has just come in and sees everything now, but there's no save of that yet. */
    static @Nullable Guest newcomer() {
        for (Guest guest : GUESTS.values()) if (guest.ready && !guest.welcomed) return guest;
        return null;
    }

    /** Whether everyone who's here now was in the game at this save. */
    static boolean allThere(Save save) {
        Set<UUID> people = save.people;
        if (people == null) return true;
        for (Guest guest : GUESTS.values()) if (!people.contains(guest.person.id())) return false;
        return true;
    }

    /** Whether the moderator's game can go back to this save by itself. Nobody would want to see a jump on the screen that's recorded. */
    static boolean moderatorHas(Save save) {
        for (Guest guest : GUESTS.values()) if (Moderator.is(guest.listener)) return save.copied.contains(guest.listener);
        return true;
    }

    /** For how long the slowest friend's game stands still for a quiet save, in milliseconds. */
    static double slowest() {
        double most = 0;
        for (Guest guest : GUESTS.values()) most = Math.max(most, guest.stands);
        return most;
    }

    /** Every friend whose game has answered, except for one of them. */
    static List<Wire.Person> others(@Nullable Guest except) {
        return GUESTS.values().stream().filter(guest -> guest.met && guest != except).map(guest -> guest.person)
                .sorted(Comparator.comparing(Wire.Person::name)).toList();
    }

    /** Whether this player's game shows the save's own moment after a rewind: yours, or one that goes back by itself. */
    public static boolean exact(Object listener) {
        if (isHost(listener)) return true;
        Guest guest = GUESTS.get(listener);
        return guest != null && guest.exact;
    }

    public static boolean isHost(Object listener) {
        PacketListener you = host;
        return you == null ? Side.here.hosted() : listener == you;
    }

    // ================================================================ what they say

    /** Any thread: an answer came in. Returns whether it was one of ours, and is dealt with. */
    public static boolean onPong(PacketListener listener, ServerboundPongPacket packet) {
        Signal signal = Signal.of(packet.getId());
        // This one says how far their game was, so it has to wait in line with everything they sent before it.
        if (signal == null || signal == Signal.SAVED) return false;
        Guest guest = GUESTS.get(listener);
        if (guest == null) return true;
        int value = Signal.value(packet.getId());
        switch (signal) {
            // Sent back as it was, so nobody there understood it.
            case HELLO -> refuse(guest, 0);
            case HI -> {
                if (value == Signal.VERSION) guest.met = true;
                else refuse(guest, value);
            }
            case SYNC -> guest.synced(value);
            case BACK -> {
                if (guest.answered(true)) guest.back(value);
                Side.here.wake();
            }
            case CANT -> {
                if (guest.answered(false)) cant(guest, value);
                Side.here.wake();
            }
            case READY -> guest.ready = true;
            case TOOK -> guest.stands += (value / 10.0 - guest.stands) / SMOOTH;
            case DROPPED -> {
                for (Save save : Saves.active) if (save.number == value) {
                    save.asked.remove(listener);
                    save.copied.remove(listener);
                }
            }
            default -> { }
        }
        return true;
    }

    private static void refuse(Guest guest, int version) {
        hands.onServer(() -> hands.refuse(guest, Door.reason(version)));
    }

    private static void cant(Guest guest, int number) {
        if (guest.cant(number)) hands.onServer(() -> tellAll(guest));
        else guest.chatGoesOn();
    }

    /** Whether this answer says how far their game was. It has to be handled in order with everything they sent before it. */
    public static boolean waitsInLine(ServerboundPongPacket packet) {
        return Signal.of(packet.getId()) == Signal.SAVED;
    }

    // ================================================================ saving

    /** Server thread: the world was just copied. */
    static void saved(Save save) {
        save.askedAt = System.nanoTime();
        for (Guest guest : GUESTS.values()) {
            if (!guest.met || guest.away() || guest.lost) continue;
            save.asked.add(guest.listener);
            guest.send(Signal.SAVE.ping(save.number));
        }
        if (!save.asked.isEmpty()) OPEN.add(save);
    }

    /** Server thread: something a friend did is about to be handled. */
    static void onApply(PacketListener listener, Packet<?> packet) {
        if (OPEN.isEmpty()) return;
        if (packet instanceof ServerboundPongPacket pong && Signal.of(pong.getId()) == Signal.SAVED) {
            int number = Signal.value(pong.getId());
            Guest guest = GUESTS.get(listener);
            for (Save save : OPEN) {
                if (save.number != number || !save.asked.remove(listener)) continue;
                save.copied.add(listener);
                if (guest != null) Side.here.copied(guest, save);
            }
            OPEN.removeIf(save -> save.asked.isEmpty());
            return;
        }
        for (Save save : OPEN) if (save.asked.contains(listener)) save.toServer.add(new Save.Pending(listener, packet));
    }

    /** Whether someone's game is still copying itself for a save that's meant to be kept. */
    static boolean copying() {
        for (Save save : OPEN) if (!save.quiet && !save.asked.isEmpty()) return true;
        return false;
    }

    /** A save is let go of, so nobody needs a copy of it anymore. */
    static void forget(Save save) {
        OPEN.remove(save);
        for (Guest guest : GUESTS.values()) {
            if (save.copied.contains(guest.listener) || save.asked.contains(guest.listener)) guest.send(Signal.FORGET.ping(save.number));
        }
        save.asked.clear();
        save.copied.clear();
    }

    // ================================================================ standing still, and slow motion

    /** Render thread: the saves menu opened or closed. */
    static void hold(boolean on) {
        synchronized (GUESTS) {
            if (held == on) return;
            held = on;
            for (Guest guest : GUESTS.values()) guest.send(Signal.HOLD.ping(on ? 1 : 0));
        }
    }

    /** Render thread: from about now on the game runs at this tick rate. */
    static void pace(int now) {
        synchronized (GUESTS) {
            rate = now;
            for (Guest guest : GUESTS.values()) guest.send(Signal.PACE.ping(now));
        }
    }

    /**
     * Start of every frame, or before every tick of a server.
     *
     * @param frozen whether everything stands still for a rewind
     */
    static void onFrame(boolean frozen) {
        if (GUESTS.isEmpty() || !held && rate == FULL && !frozen) return;
        long now = System.nanoTime();
        if (now - lastBeat < BEAT_NANOS) return;
        lastBeat = now;
        for (Guest guest : GUESTS.values()) guest.send(Signal.BEAT.ping(0));
    }

    // ================================================================ rewinding

    /** Server thread, right before the world is put back. */
    static void stop(MinecraftServer now, Save save) {
        // Someone may have come in this very moment.
        tick(now);
        sendAway(save);
        stop(save);
    }

    /** Whoever wasn't in the game at the save leaves it. Before anything is put back, so what they have goes with them. */
    static void sendAway(Save save) {
        Set<UUID> people = save.people;
        if (people == null) return;
        for (Guest guest : GUESTS.values()) {
            if (people.contains(guest.person.id())) continue;
            hands.sendAway(guest);
            left(guest);
        }
    }

    /** The same for whoever's game never answered. It can't be told to leave the world for a moment. */
    static void sendAwaySilent() {
        for (Guest guest : GUESTS.values()) {
            if (guest.met) continue;
            hands.sendAway(guest);
            left(guest);
        }
    }

    static void stop(Save save) {
        // Whoever is still on it won't be heard from now on, so there's no telling what they did until their copy.
        for (Save open : OPEN) {
            for (Guest guest : GUESTS.values()) if (open.asked.remove(guest.listener)) guest.send(Signal.FORGET.ping(open.number));
        }
        OPEN.clear();
        for (Guest guest : GUESTS.values()) {
            boolean exact = save.copied.contains(guest.listener);
            guest.before = null;
            guest.known = null;
            if (exact) hands.remember(guest);
            else hands.look(guest, save);
            guest.mute = true;
            guest.stop(save.number, exact, save.toServer.stream().filter(p -> p.listener() == guest.listener).<Packet<?>>map(Save.Pending::packet).filter(Party::chat).toList());
            if (!exact) guest.send(Signal.HOLD.ping(1));
        }
    }

    /** Whether everyone's game that can go back by itself has done so. Doesn't take forever. */
    static boolean everyoneBack(long millis) {
        for (Guest guest : GUESTS.values()) {
            if (millis <= (Moderator.is(guest.listener) ? MAX_WAIT_FOR_MODERATOR_MILLIS : MAX_WAIT_MILLIS) && guest.away() && hands.connected(guest)) return false;
        }
        return true;
    }

    /** Server thread: throws away everything that's waiting to be handled, except what has nothing to do with the world. */
    static void clear(Queue<?> waiting) {
        waiting.removeIf(entry -> {
            PacketListener listener = WorldAccess.entryListener(entry);
            Guest guest = GUESTS.get(listener);
            // Someone who's still on their way in would wait forever if their game's answer got lost.
            if (guest == null) return !(listener instanceof ServerConfigurationPacketListenerImpl);
            if (guest.exact) guest.undo(WorldAccess.entryPacket(entry));
            return guest.exact || !bookkeeping(WorldAccess.entryPacket(entry));
        });
    }

    /** Server thread, right before the world carries on. */
    static void goOn(Save save) {
        for (Guest guest : GUESTS.values()) {
            List<Save.Pending> theirs = save.toServer.stream().filter(p -> p.listener() == guest.listener).toList();
            if (guest.goOn(theirs)) {
                guest.send(Signal.GO.ping(save.number));
            } else if (guest.lost) {
                tellAll(guest);
            } else {
                hands.tell(guest);
                carryOn(guest);
            }
            guest.known = null;
        }
    }

    /** Their game was supposed to go back by itself, but couldn't. Nobody knows what it shows now, so it starts from nothing. */
    private static void tellAll(Guest guest) {
        if (!GUESTS.containsKey(guest.listener)) return;
        hands.tellAll(guest);
        carryOn(guest);
    }

    private static void carryOn(Guest guest) {
        guest.before = null;
        guest.lost = false;
        synchronized (GUESTS) {
            guest.send(Signal.HOLD.ping(held ? 1 : 0));
            guest.send(Signal.PACE.ping(rate));
        }
        guest.sync();
        hands.show(guest);
        guest.chatGoesOn();
    }

    // ================================================================ in between

    /** Any thread: whether something a friend sent is from a world that's gone, or came while everything stands still. */
    public static boolean drops(PacketListener listener, Packet<?> packet) {
        if (GUESTS.isEmpty()) return false;
        Guest guest = GUESTS.get(listener);
        if (guest == null || !guest.deaf || !guest.exact && bookkeeping(packet)) return false;
        guest.missed(packet);
        return true;
    }

    /** The thread of their connection: puts something about chat in line, now or once the world carries on. */
    public static void says(PacketListener listener, Packet<?> packet, PacketProcessor line) {
        Guest guest = GUESTS.get(listener);
        if (guest == null) WorldAccess.add(line, listener, packet);
        else guest.says(packet);
    }

    /** Server thread: the world runs again, and so does the chat. */
    static void chatGoesOn() {
        for (Guest guest : GUESTS.values()) guest.chatGoesOn();
    }

    private static boolean chat(Packet<?> packet) {
        return packet instanceof ServerboundChatPacket || packet instanceof ServerboundChatCommandSignedPacket || packet instanceof ServerboundChatCommandPacket
                || packet instanceof ServerboundChatAckPacket;
    }

    /** Any thread: whether nothing may be sent to this player right now. */
    public static boolean mutes(PacketListener listener) {
        if (GUESTS.isEmpty()) return false;
        Guest guest = GUESTS.get(listener);
        return guest != null && guest.mute;
    }

    /** What two games keep count of together. If one of these got lost, the count would be off from then on. */
    private static boolean bookkeeping(Packet<?> packet) {
        return packet instanceof ServerboundChunkBatchReceivedPacket || packet instanceof ServerboundPongPacket || packet instanceof ServerboundAcceptTeleportationPacket
                || packet instanceof ServerboundChatSessionUpdatePacket || packet instanceof ServerboundPlayerLoadedPacket || chat(packet)
                || packet instanceof ServerboundClientInformationPacket || packet instanceof ServerboundCustomPayloadPacket || packet instanceof ServerboundResourcePackPacket
                || packet instanceof ServerboundConfigurationAcknowledgedPacket;
    }

    private Party() {
    }
}
