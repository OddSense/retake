package com.studiobing.retake;

import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.Resync;
import com.studiobing.retake.state.ServerState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.ClientOptionsC2SPacket;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import net.minecraft.network.packet.c2s.common.ResourcePackStatusC2SPacket;
import net.minecraft.network.packet.c2s.play.AcknowledgeChunksC2SPacket;
import net.minecraft.network.packet.c2s.play.AcknowledgeReconfigurationC2SPacket;
import net.minecraft.network.packet.c2s.play.ChatCommandSignedC2SPacket;
import net.minecraft.network.packet.c2s.play.ChatMessageC2SPacket;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.CommandExecutionC2SPacket;
import net.minecraft.network.packet.c2s.play.MessageAcknowledgmentC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerLoadedC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerSessionC2SPacket;
import net.minecraft.network.packet.c2s.play.TeleportConfirmC2SPacket;
import net.minecraft.network.packet.s2c.play.UpdateTickRateS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Friends in your world. Time in it is yours alone: only whoever opened the world can save, rewind and slow it down, and
 * everyone else goes along. This is the host's side of that, {@link Follower} is a friend's.
 *
 * <p>A friend who has this mod too gets a rewind that's as clean as yours: their game copies itself at every save, goes
 * back with the world and carries on at the same moment. For one who doesn't have it, or whose game has no copy of that
 * save because they came later, the world tells their game everything that's different now (see {@link Resync}).
 */
public final class Party {
    /** The game's usual tick rate, and the slowest a game without this mod can be made to run at. */
    private static final int FULL = 20, SLOWEST = 1;
    /** A rewind doesn't wait any longer than this for friends to be back as well. They carry on a little later then. */
    private static final long MAX_WAIT_MILLIS = 2000;
    private static final long BEAT_NANOS = 5_000_000_000L;
    /** A game that hasn't copied itself by now, or isn't back by now, never will. */
    private static final long GIVE_UP_NANOS = 20_000_000_000L;

    enum Kind { UNKNOWN, PLAIN, RETAKE }

    /** One friend's connection. If they leave and come back it's another one. */
    static final class Guest {
        final PacketListener listener;
        /** To their game, and what's handled as if it had just come from there. */
        private final Consumer<Packet<?>> wire, catchUp;
        volatile Kind kind = Kind.UNKNOWN;
        /** Nothing but signals goes out to them: a rewind is putting the world back. */
        volatile boolean mute;
        /** What they do doesn't count until their game has caught up. */
        volatile boolean deaf;
        /** Their game goes back to the save by itself. */
        volatile boolean exact;
        /** The save it's going back to, until it's there, or -1. */
        private int goingTo = -1;
        /** Rewinds their game hasn't said anything about yet. Only the answer to the last one counts. */
        private int unanswered;
        private long since;
        /** They couldn't, so they have to be told everything. */
        private volatile boolean lost;
        /** What they were doing at the save, for when their game is back. Null until the world carries on. */
        private @Nullable List<Save.Pending> later;
        private int syncs, syncing = -1;
        /** Which keys they were last holding, if that got lost. */
        private @Nullable Packet<?> input, sprint;
        /** What they wrote while the world stood still. */
        final Queue<Packet<?>> said = new ConcurrentLinkedQueue<>();
        /** What their game shows, from right before a rewind, if it can't go back by itself. */
        private Resync.@Nullable Known known;
        /** Their connection as it was before the rewind. */
        private Copier.@Nullable Node before;

        Guest(PacketListener listener, Consumer<Packet<?>> wire, Consumer<Packet<?>> catchUp) {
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
            // The menu may have opened in the meantime. Then the next one of these is on its way when it closes.
            if (held && kind == Kind.PLAIN) return;
            deaf = false;
            if (input != null) catchUp.accept(input);
            if (sprint != null) catchUp.accept(sprint);
            input = sprint = null;
        }

        /** A game only says it when a key goes down or up. If that was missed, a friend would sneak on forever. */
        synchronized void missed(Packet<?> packet) {
            if (exact) return;
            if (packet instanceof PlayerInputC2SPacket) input = packet;
            if (packet instanceof ClientCommandC2SPacket command && (command.getMode() == ClientCommandC2SPacket.Mode.START_SPRINTING
                    || command.getMode() == ClientCommandC2SPacket.Mode.STOP_SPRINTING)) sprint = packet;
        }

        /** The world is about to go back to a save. */
        synchronized void stop(int number, boolean copied) {
            exact = copied;
            deaf = true;
            lost = false;
            later = null;
            syncing = -1;
            input = sprint = null;
            goingTo = copied ? number : -1;
            since = System.nanoTime();
            if (!copied) return;
            unanswered++;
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
        synchronized boolean answered() {
            return unanswered == 0 || --unanswered == 0;
        }

        /** Their game is back. If the world has carried on already, what they were doing at the save happens now. */
        synchronized void back(int number) {
            if (goingTo != number) return;
            goingTo = -1;
            deaf = false;
            if (later != null) for (Save.Pending p : later) catchUp.accept(p.packet());
            later = null;
        }

        /** Their game can't go back. Returns whether the world has carried on already, so that they have to be told now. */
        synchronized boolean cant(int number) {
            if (goingTo != number) return false;
            goingTo = -1;
            exact = false;
            lost = true;
            boolean now = later != null;
            later = null;
            return now;
        }

        /** The world carries on. Returns whether they do too, or have to be told what's different. */
        synchronized boolean goOn(List<Save.Pending> theirs) {
            mute = false;
            if (!exact) return false;
            if (goingTo >= 0) later = new ArrayList<>(theirs);
            else for (Save.Pending p : theirs) catchUp.accept(p.packet());
            return true;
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
            ServerPlayerEntity player = player(guest);
            Retake.LOG.warn("{} couldn't go back by themselves", player.getName().getString());
            Access.lookAway(player);
            // The connection was put back together with the world, but their end of it wasn't.
            if (guest.before != null) {
                Runnable keepAlive = Access.keepAlive(player.networkHandler);
                new Copier.Restore().root(guest.before);
                keepAlive.run();
            }
            Resync.tell(player, null);
            Resync.tellLocatorBar(player, Set.of());
        }

        void show(Guest guest) {
            Access.lookAround(player(guest));
        }

        void steady(Guest guest) {
            Resync.steady(player(guest));
        }

        boolean connected(Guest guest) {
            return Access.connection((ServerPlayNetworkHandler) guest.listener).isOpen();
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
    private static volatile @Nullable IntegratedServer server;
    private static volatile @Nullable PacketListener host;
    /** Whether the saves menu is open, and the tick rate right now. */
    private static volatile boolean held;
    private static volatile int rate = FULL;
    private static long lastBeat;

    // ================================================================ who's here

    /** Server thread, end of every tick. */
    static void tick(IntegratedServer now) {
        ServerPlayerEntity you = Timeline.you(now);
        if (server != now) {
            clear();
            server = now;
        }
        if (you == null) return;
        host = you.networkHandler;
        List<ServerPlayerEntity> players = now.getPlayerManager().getPlayerList();
        if (players.size() == 1 && GUESTS.isEmpty()) return;
        for (ServerPlayerEntity player : players) {
            if (player == you || GUESTS.containsKey(player.networkHandler)) continue;
            Guest guest = new Guest(player.networkHandler, Access.connection(player.networkHandler)::send,
                    packet -> Access.add(now.getPacketApplyBatcher(), player.networkHandler, packet));
            GUESTS.put(player.networkHandler, guest);
            ServerState.arrived(player);
            guest.send(Signal.HELLO.ping(Signal.VERSION));
        }
        for (Guest guest : GUESTS.values()) {
            if (players.stream().noneMatch(player -> player.networkHandler == guest.listener)) left(guest);
            else if (guest.awayForever()) cant(guest, guest.goingTo);
        }
        for (Save save : OPEN) if (System.nanoTime() - save.askedAt > GIVE_UP_NANOS) save.asked.clear();
        OPEN.removeIf(save -> save.asked.isEmpty());
    }

    private static void left(Guest guest) {
        GUESTS.remove(guest.listener);
        for (Save save : OPEN) save.asked.remove(guest.listener);
        for (Save save : Saves.active) save.copied.remove(guest.listener);
        if (GUESTS.values().stream().noneMatch(other -> id(other).equals(id(guest)))) ServerState.left(id(guest));
    }

    private static java.util.UUID id(Guest guest) {
        return player(guest).getUuid();
    }

    private static ServerPlayerEntity player(Guest guest) {
        return ((ServerPlayNetworkHandler) guest.listener).player;
    }

    /** Adds a made-up one, for tests. */
    static Guest add(PacketListener listener, Consumer<Packet<?>> wire, Consumer<Packet<?>> catchUp) {
        Guest guest = new Guest(listener, wire, catchUp);
        GUESTS.put(listener, guest);
        return guest;
    }

    static void clear() {
        GUESTS.clear();
        OPEN.clear();
        ServerState.allLeft();
        host = null;
        server = null;
        held = false;
        rate = FULL;
    }

    static boolean isGuest(PacketListener listener) {
        return GUESTS.containsKey(listener);
    }

    /** Whether there's anyone but you. */
    public static boolean any() {
        return !GUESTS.isEmpty();
    }

    /** Whether this player's game shows the save's own moment after a rewind: yours, or one that goes back by itself. */
    public static boolean exact(Object listener) {
        if (isHost(listener)) return true;
        Guest guest = GUESTS.get(listener);
        return guest != null && guest.exact;
    }

    public static boolean isHost(Object listener) {
        PacketListener you = host;
        return you == null || listener == you;
    }

    // ================================================================ what they say

    /** Any thread: an answer came in. Returns whether it was one of ours, and is dealt with. */
    public static boolean onPong(PacketListener listener, CommonPongC2SPacket packet) {
        Signal signal = Signal.of(packet.getParameter());
        // This one says how far their game was, so it has to wait in line with everything they sent before it.
        if (signal == null || signal == Signal.SAVED) return false;
        Guest guest = GUESTS.get(listener);
        if (guest == null) return true;
        int value = Signal.value(packet.getParameter());
        switch (signal) {
            case HELLO -> met(guest, Kind.PLAIN);
            case HI -> met(guest, value == Signal.VERSION ? Kind.RETAKE : Kind.PLAIN);
            case SYNC -> guest.synced(value);
            case BACK -> {
                if (guest.answered()) guest.back(value);
            }
            case CANT -> {
                if (guest.answered()) cant(guest, value);
            }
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

    private static void met(Guest guest, Kind kind) {
        guest.kind = kind;
        // They may have come while the menu is open, or in slow motion.
        if (held) hold(guest);
        if (rate != FULL && (kind == Kind.RETAKE || !held)) pace(guest);
    }

    private static void cant(Guest guest, int number) {
        if (guest.cant(number)) hands.onServer(() -> tellAll(guest));
    }

    // ================================================================ saving

    /** Server thread: the world was just copied. */
    static void saved(Save save) {
        save.askedAt = System.nanoTime();
        for (Guest guest : GUESTS.values()) {
            if (guest.kind != Kind.RETAKE || guest.away() || guest.lost) continue;
            save.asked.add(guest.listener);
            guest.send(Signal.SAVE.ping(save.number));
        }
        if (!save.asked.isEmpty()) OPEN.add(save);
    }

    /** Server thread: something a friend did is about to be handled. */
    static void onApply(PacketListener listener, Packet<?> packet) {
        if (OPEN.isEmpty()) return;
        if (packet instanceof CommonPongC2SPacket pong && Signal.of(pong.getParameter()) == Signal.SAVED) {
            int number = Signal.value(pong.getParameter());
            for (Save save : OPEN) if (save.number == number && save.asked.remove(listener)) save.copied.add(listener);
            OPEN.removeIf(save -> save.asked.isEmpty());
            return;
        }
        for (Save save : OPEN) if (save.asked.contains(listener)) save.toServer.add(new Save.Pending(listener, packet));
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
        if (held == on) return;
        held = on;
        for (Guest guest : GUESTS.values()) {
            if (on) hold(guest);
            else letGo(guest);
        }
    }

    private static void hold(Guest guest) {
        switch (guest.kind) {
            case RETAKE -> guest.send(Signal.HOLD.ping(1));
            case PLAIN -> {
                // Their game can't be stopped, only slowed down a lot, and whatever they still get to do doesn't count.
                guest.deaf = true;
                pace(guest);
            }
            case UNKNOWN -> { }
        }
    }

    private static void letGo(Guest guest) {
        switch (guest.kind) {
            case RETAKE -> guest.send(Signal.HOLD.ping(0));
            case PLAIN -> hands.onServer(() -> {
                // If the menu closed for a rewind, that takes care of everything itself.
                if (held || guest.mute || !GUESTS.containsKey(guest.listener)) return;
                hands.steady(guest);
                pace(guest);
                guest.sync();
            });
            case UNKNOWN -> { }
        }
    }

    /** Render thread: from about now on the game runs at this tick rate. */
    static void pace(int now) {
        rate = now;
        for (Guest guest : GUESTS.values()) if (guest.kind == Kind.RETAKE || !held) pace(guest);
    }

    private static void pace(Guest guest) {
        if (guest.kind == Kind.RETAKE) guest.send(Signal.PACE.ping(rate));
        if (guest.kind != Kind.PLAIN) return;
        MinecraftServer now = server;
        float usual = now == null ? FULL : now.getTickManager().getTickRate();
        boolean stopped = now != null && now.getTickManager().isFrozen();
        // A world that's stopped still lets players walk around at full speed, so for the menu it mustn't be.
        boolean still = held || guest.mute;
        guest.send(new UpdateTickRateS2CPacket(still ? SLOWEST : Math.max(SLOWEST, usual * rate / FULL), stopped && !still));
    }

    /** Render thread, start of every frame. */
    static void onFrame() {
        if (GUESTS.isEmpty() || !held && rate == FULL && !Timeline.clientFrozen) return;
        long now = System.nanoTime();
        if (now - lastBeat < BEAT_NANOS) return;
        lastBeat = now;
        for (Guest guest : GUESTS.values()) guest.send(Signal.BEAT.ping(0));
    }

    // ================================================================ rewinding

    /** Server thread, right before the world is put back. */
    static void stop(IntegratedServer now, Save save) {
        // Someone may have come in this very moment.
        tick(now);
        stop(save);
    }

    static void stop(Save save) {
        // Whoever is still on it won't be heard from now on, so there's no telling what they did until their copy.
        for (Save open : OPEN) {
            for (Guest guest : GUESTS.values()) if (open.asked.remove(guest.listener)) guest.send(Signal.FORGET.ping(open.number));
        }
        OPEN.clear();
        for (Guest guest : GUESTS.values()) {
            boolean exact = guest.kind == Kind.RETAKE && save.copied.contains(guest.listener);
            guest.before = null;
            guest.known = null;
            if (exact) hands.remember(guest);
            else hands.look(guest, save);
            guest.mute = true;
            guest.stop(save.number, exact);
            if (exact) continue;
            if (guest.kind == Kind.RETAKE) guest.send(Signal.HOLD.ping(1));
            else pace(guest);
        }
    }

    /** Render thread: whether everyone's game that can go back by itself has done so. Doesn't take forever. */
    static boolean everyoneBack(long millis) {
        if (millis > MAX_WAIT_MILLIS) return true;
        for (Guest guest : GUESTS.values()) {
            if (guest.away() && hands.connected(guest)) return false;
        }
        return true;
    }

    /** Server thread: throws away everything that's waiting to be handled, except what has nothing to do with the world. */
    static void clear(Queue<?> waiting) {
        waiting.removeIf(entry -> {
            Guest guest = GUESTS.get(Access.entryListener(entry));
            return guest == null || guest.exact || !bookkeeping(Access.entryPacket(entry));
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
        if (guest.kind == Kind.RETAKE) guest.send(Signal.HOLD.ping(held ? 1 : 0));
        pace(guest);
        guest.sync();
        hands.show(guest);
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

    /** Any thread: whether something about chat has to wait until the world carries on, or will never have been said. */
    public static boolean chatWaits(PacketListener listener, Packet<?> packet) {
        if (GUESTS.isEmpty()) return false;
        Guest guest = GUESTS.get(listener);
        if (guest == null) return false;
        if (guest.deaf && guest.exact) return true;
        if (!Timeline.serverFrozen) return false;
        guest.said.add(packet);
        return true;
    }

    /** Server thread: the world runs again, and so does the chat. */
    static void chatGoesOn() {
        for (Guest guest : GUESTS.values()) {
            for (Packet<?> packet; (packet = guest.said.poll()) != null; ) say(guest.listener, packet);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void say(PacketListener listener, Packet packet) {
        packet.apply(listener);
    }

    /** Any thread: whether nothing may be sent to this player right now. */
    public static boolean mutes(PacketListener listener) {
        if (GUESTS.isEmpty()) return false;
        Guest guest = GUESTS.get(listener);
        return guest != null && guest.mute;
    }

    /** What two games keep count of together. If one of these got lost, the count would be off from then on. */
    private static boolean bookkeeping(Packet<?> packet) {
        return packet instanceof AcknowledgeChunksC2SPacket || packet instanceof CommonPongC2SPacket || packet instanceof TeleportConfirmC2SPacket
                || packet instanceof PlayerSessionC2SPacket || packet instanceof MessageAcknowledgmentC2SPacket || packet instanceof PlayerLoadedC2SPacket
                || packet instanceof ClientOptionsC2SPacket || packet instanceof CustomPayloadC2SPacket || packet instanceof ResourcePackStatusC2SPacket
                || packet instanceof AcknowledgeReconfigurationC2SPacket || packet instanceof ChatMessageC2SPacket
                || packet instanceof ChatCommandSignedC2SPacket || packet instanceof CommandExecutionC2SPacket;
    }

    /** Whether this game is the one that decides about time. */
    static boolean inCharge(MinecraftClient client) {
        return client.getServer() != null;
    }

    private Party() {
    }
}
