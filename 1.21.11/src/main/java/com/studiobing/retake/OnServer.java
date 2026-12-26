package com.studiobing.retake;

import com.studiobing.retake.state.Journals;
import com.studiobing.retake.state.KeepLoaded;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.WorldAccess;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;

/**
 * Retake on a server. There's only the world here, and nobody whose game it is: everyone in it is a friend, and the
 * {@link Moderator} is one of them. So this is the short version of {@link Timeline}. A save is the world's half and nothing
 * else, and a rewind waits for everyone's game to say that it's back.
 *
 * <p>Everything in here is on the server thread, except where it says otherwise.
 */
public final class OnServer extends Side {
    /** A rewind asked for in the middle of a tick. It happens before the next one. */
    private record Wish(Supplier<@Nullable Save> target, boolean seconds, boolean stay, long since) {
    }

    /** A save is finished before a rewind, everyone's own copy of it included. This is for when somebody's never is. By the game's clock. */
    private static final long MAX_WAIT_FOR_SAVE_NANOS = 1_000_000_000L;

    private static volatile @Nullable MinecraftServer server;
    private static boolean saveAsked;
    /** A save from before the server was started, that's to be copied now that the world is back at it. */
    private static @Nullable Save again;
    private static @Nullable Wish wish;
    /** The save the world was just put back to, until it goes on from there. */
    private static @Nullable Save backAt;
    private static long backSince;
    /** The moderator has the saves menu open, and since when. */
    private static boolean held;
    private static long heldSince;

    // ================================================================ around the ticks

    @Override
    public boolean beforeTick(MinecraftServer now) {
        server = now;
        Party.onFrame(frozen || held);
        Moderator.onFrame();
        if (held && !Moderator.menu()) letGo(now);
        if (held) stayAwake(now);
        // Or it would go on being slow, with nobody left who could change that.
        if (Moderator.nobody()) SlowMotion.off();
        boolean still = frozen || held || Reopen.on();
        int rate = still ? SlowMotion.FULL : SlowMotion.wanted();
        if (SlowMotion.goAt(rate) >= 0) Party.pace(rate);
        if (frozen) {
            goOnIfReady(now);
            // The world goes on with what's left of the tick it was saved in.
            return false;
        }
        if (wish != null && !savingFirst(wish)) rewind(now);
        // If the world couldn't be opened again there's none, and the server is on its way out.
        return !frozen && now.isRunning();
    }

    @Override
    public void afterTick(MinecraftServer now) {
        KeepLoaded.tick(now);
        Party.tick(now);
        Reopen.tick(now);
        Save save = next();
        if (save != null) take(now, save);
        StoredSaves.tick(now);
        if (!frozen && !Reopen.on()) Trail.watch();
    }

    @Override
    public boolean stands() {
        return held;
    }

    @Override
    public boolean holdsPlayers() {
        return Reopen.holds();
    }

    @Override
    public void handles(PacketListener from, Packet<?> packet) {
        if (Party.isGuest(from)) Party.onApply(from, packet);
    }

    @Override
    public void opened(MinecraftServer now) {
        clear();
        server = now;
        Saves.load(now);
    }

    /** A server that's told to stop in the middle of a rewind still finishes that. What it writes down would be half a world. */
    @Override
    public void closing(MinecraftServer now) {
        if (backAt != null) goOn(now, backAt);
        frozen = false;
        Reopen.closing(now);
    }

    @Override
    public void closed(MinecraftServer now) {
        clear();
    }

    static void clear() {
        server = null;
        saveAsked = false;
        again = null;
        wish = null;
        backAt = null;
        frozen = false;
        held = false;
        Saves.clear();
        Party.clear();
        Trail.clear();
        Trail.joined();
        Tidy.forget();
        SlowMotion.off();
    }

    // ================================================================ saving

    /** The save that's due at the end of this tick, or null. */
    private static @Nullable Save next() {
        if (again != null) {
            Save save = again;
            again = null;
            return save;
        }
        if (Reopen.on()) return null;
        if (saveAsked) {
            saveAsked = false;
            return Saves.create();
        }
        if (held) return null;
        Party.Guest friend = Party.newcomer();
        if (friend != null) {
            friend.welcomed = true;
            return Saves.createJoined(friend.person.name());
        }
        return Trail.due(true) ? new Save(Trail.nextNumber(), true) : null;
    }

    static void copyAgain(Save save) {
        save.reopened = true;
        again = save;
    }

    private static void take(MinecraftServer now, Save save) {
        long start = System.nanoTime();
        save.worldOnly = true;
        try {
            save.copyWorld(now);
        } catch (RuntimeException | StackOverflowError e) {
            // Something of another mod's, most likely. Everyone else goes on playing.
            Retake.LOG.error("Couldn't copy the world for {}", save, e);
            Trail.failed(save);
            Saves.failed(save);
            return;
        }
        save.at = now.getTicks();
        save.toServerDone = true;
        if (!save.quiet && !save.reopened) {
            for (ServerPlayerEntity player : now.getPlayerManager().getPlayerList()) save.theirs.put(player.getUuid(), Theirs.of(player));
        }
        Saves.active.add(save);
        Journals.started();
        Party.saved(save);
        Trail.add(save);
        if (save.quiet) {
            Trail.Cost.add(0, save.worldNanos);
            return;
        }
        Saves.finished(save);
        if (!save.reopened) StoredSaves.queue(now, save);
        Retake.LOG.info("Save {}: the world stood still for {} ms", save.number, (System.nanoTime() - start) / 1_000_000);
    }

    /** Only their game knows the rest. It's asked for every save that's kept. */
    @Override
    void copied(Party.Guest friend, Save save) {
        if (save.quiet || save.reopened) return;
        friend.send(new CustomPayloadS2CPacket(new Wire.Wanted(save.number, Moderator.nobody() || Moderator.is(friend.listener))));
    }

    /** Their connection's thread. */
    @Override
    void receive(PacketListener from, Wire.Parcel parcel) {
        Party.Guest friend = Party.guestAt(from);
        MinecraftServer now = server;
        if (friend == null || now == null) return;
        byte[] all = parcel.addTo(friend);
        if (all == null || parcel.picture() && !Moderator.nobody() && !Moderator.is(from)) return;
        now.execute(() -> {
            Save save = Saves.numbered(parcel.number());
            if (save == null || save.quiet) return;
            if (parcel.picture()) {
                if (!Pictures.fine(all) || !save.picture.complete(all)) return;
            } else {
                Theirs theirs = save.theirs.get(friend.person.id());
                if (theirs == null || !theirs.hear(new String(all, StandardCharsets.UTF_8))) return;
                if (Moderator.nobody() || Moderator.is(from)) save.heldKeys = theirs.keys();
            }
            StoredSaves.updateNotes(save);
        });
    }

    // ================================================================ standing still for the menu

    private static void letGo(MinecraftServer now) {
        held = false;
        Party.hold(false);
        WorldAccess.shiftStopwatches(now, Util.getMeasuringTimeMs() - heldSince);
    }

    // ================================================================ rewinding

    private static boolean savingFirst(Wish wish) {
        return (saveAsked || Party.copying()) && Util.getMeasuringTimeNano() - wish.since < MAX_WAIT_FOR_SAVE_NANOS;
    }

    private static void rewind(MinecraftServer now) {
        Wish asked = wish;
        wish = null;
        Save target = asked.target.get();
        if (target == null) {
            Retake.LOG.info("There's nothing to go back to yet");
        } else if (!target.quiet && !Saves.all.contains(target)) {
            Retake.LOG.warn("Save {} was deleted before the rewind", target.number);
        } else if (target.complete()) {
            goBack(now, target);
            // Going back a few seconds doesn't change which save the rewind key goes back to.
            if (!target.quiet && !asked.seconds) Saves.rewoundTo(target);
        } else if (target.stored != null) {
            menuGone(now);
            Reopen.start(now, target, asked.stay);
        }
    }

    private static void menuGone(MinecraftServer now) {
        Moderator.menuGone();
        if (held) letGo(now);
    }

    private static void goBack(MinecraftServer now, Save save) {
        long start = System.nanoTime();
        menuGone(now);
        frozen = true;
        // Before anything is put back, or every quiet save from the take that's thrown away would write down all of it.
        Trail.goBackTo(save);
        Tidy.finish();
        StoredSaves.beforeRewind();
        Party.stop(now, save);
        Party.clear(WorldAccess.entries(now.getPacketApplyBatcher()));
        try {
            save.server.restore(now, save);
        } catch (RuntimeException | StackOverflowError e) {
            Retake.LOG.error("The world is only half way back at {}. Start the server again, and go back to a save from the menu", save);
            throw e;
        }
        for (ServerPlayerEntity player : now.getPlayerManager().getPlayerList()) WorldAccess.flush(player.networkHandler);
        backSince = System.nanoTime();
        backAt = save;
        Retake.LOG.info("Rewind to {}: {} ms ({})", save, (backSince - start) / 1_000_000, ServerState.TIMING);
    }

    private static void goOnIfReady(MinecraftServer now) {
        Save save = backAt;
        if (save == null || !Party.everyoneBack((System.nanoTime() - backSince) / 1_000_000)) return;
        // Whoever is at the console wants something from the world, and it can't do anything while it stands still.
        if (Moderator.looking() && !WorldAccess.commandWaits(now)) return;
        goOn(now, save);
        Retake.LOG.info("Rewind to {}: carried on {} ms later", save, (System.nanoTime() - backSince) / 1_000_000);
    }

    private static void goOn(MinecraftServer now, Save save) {
        backAt = null;
        // Everyone's game has to know how fast it goes before it goes on.
        if (SlowMotion.goAt(SlowMotion.wanted()) >= 0) Party.pace(SlowMotion.wanted());
        goOn(now, save, Util.getMeasuringTimeNano(), LongSets.EMPTY_SET);
    }

    /** Any thread. Waiting for the next tick to look would make every rewind a bit longer. */
    @Override
    void wake() {
        MinecraftServer now = server;
        if (now == null || !frozen) return;
        now.execute(() -> {
            if (!frozen || backAt == null) return;
            Moderator.onFrame();
            goOnIfReady(now);
        });
    }

    /** Or a server that waits for a slow disk would think that it crashed, and end itself. */
    @Override
    public void stillBusy() {
        super.stillBusy();
        MinecraftServer now = server;
        if (now != null && now.isOnThread()) WorldAccess.setTickStartTimeNanos(now, Util.getMeasuringTimeNano());
    }

    // ================================================================ whose world it is, and the list of saves

    @Override
    boolean hosted() {
        return false;
    }

    @Override
    @Nullable MinecraftServer server() {
        return server;
    }

    @Override
    @Nullable ServerPlayerEntity you(MinecraftServer server) {
        return null;
    }

    @Override
    void run(Runnable what) {
        MinecraftServer now = server;
        if (now != null) now.execute(what);
    }

    @Override
    boolean swapping() {
        return Reopen.on();
    }

    @Override
    double clock() {
        MinecraftServer now = server;
        return now == null ? 0 : now.getTicks();
    }

    /** What a moderator's orders do here, and what goes while there's none. */
    static final class Orders extends Moderator.Game {
        /** What the slider in the menu says at first. */
        private static final int SLOW_TICK_RATE = 10;
        private boolean said;

        @Override
        Wire.@Nullable Person you() {
            return null;
        }

        @Override
        boolean busy() {
            return frozen || Reopen.on();
        }

        @Override
        void save() {
            saveAsked = true;
        }

        @Override
        boolean saving() {
            return saveAsked;
        }

        @Override
        void rewind(Supplier<@Nullable Save> save, boolean stay) {
            wish = new Wish(save, false, stay, Util.getMeasuringTimeNano());
        }

        @Override
        void rewindSeconds() {
            wish = new Wish(Trail.back(), true, false, Util.getMeasuringTimeNano());
        }

        @Override
        void hold() {
            if (held) return;
            held = true;
            heldSince = Util.getMeasuringTimeMs();
            Party.hold(true);
        }

        @Override
        void picture(Party.Guest to, Save save) {
            save.picture.thenAcceptAsync(png -> {
                byte[] small = Pictures.small(png);
                if (small.length > 0) to.send(new CustomPayloadS2CPacket(new Wire.Picture(save.number, small)));
            }, Util.getMainWorkerExecutor());
        }

        @Override
        void handedToYou() {
        }

        @Override
        int slowTickRate() {
            return SLOW_TICK_RATE;
        }

        @Override
        int seconds() {
            return 0;
        }

        @Override
        boolean hasSecondsKey() {
            return false;
        }

        /** The first operator who's here. Everyone else could only get it from them. */
        @Override
        Party.@Nullable Guest next() {
            List<Party.Guest> here = Party.met();
            if (here.isEmpty()) return null;
            Party.Guest before = Reopen.moderator(here);
            if (before != null || Reopen.on()) return before;
            for (Party.Guest friend : here) if (Party.hands.isOperator(friend)) return friend;
            if (!said) Retake.LOG.info("Nobody here is an operator, so nobody can save or rewind. /op makes someone one");
            said = true;
            return null;
        }
    }
}
