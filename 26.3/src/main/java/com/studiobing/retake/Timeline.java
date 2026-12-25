package com.studiobing.retake;

import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.Journals;
import com.studiobing.retake.state.KeepLoaded;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.SoundNotes;
import com.studiobing.retake.state.SoundState;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Saving, rewinding and resuming, and the freeze in between.
 *
 * <p><b>Saving without a stutter.</b> The world (server) and your game (client) run on different threads, so they can't
 * be copied at the same instant without stopping both. Instead the server copies itself between two ticks and sends a
 * marker message to your game. Your game copies itself at the start of the first frame where that marker has arrived,
 * and remembers every message that was still waiting in front of the marker. It then sends its own marker back, and the
 * server remembers every message from your game that it handled before that marker arrived. The two copies plus those
 * in-between messages are one consistent moment, the same way a photo of two rooms is consistent if you also note who
 * was in the doorway.
 *
 * <p><b>Rewinding.</b> Both sides stop, the server is put back on its own thread, then your game is put back. The
 * last picture from before the rewind stays up while changed chunks are redrawn out of sight, then the game carries on
 * from the saved frame. So the jump is one clean cut. Holding the rewind key down holds the saved frame
 * until the key is let go.
 *
 * <p>With friends in the world there are more than two rooms. Their games are copied and put back the same way, each at the
 * moment the marker gets to it, see {@link Party}.
 *
 * <p>Next to the saves you make there are quiet ones the game makes by itself, for going back a number of seconds. They
 * go through all of this just the same, see {@link Trail}.
 */
public final class Timeline {
    /** Stops server ticks. Set and cleared on the render thread, read on the server thread. */
    public static volatile boolean serverFrozen;
    /** Stops your game's ticks, input, sounds and animations. Render thread only. */
    public static boolean clientFrozen;

    /** A save the server should take at the end of its next tick. */
    private static final AtomicReference<@Nullable Save> requested = new AtomicReference<>();
    /** The server has taken this save; waiting for its marker to reach your game. */
    static volatile @Nullable Save awaitingClient;
    /** The server is recording your game's messages for this save until the return marker arrives. */
    public static volatile @Nullable Save recording;

    /** The save the game is held at, until the chunks are redrawn (or the checker is done looking). */
    static @Nullable Save frozenAt;
    /** Frames drawn while waiting to carry on, or -1 when not waiting. */
    private static int resumeWaitFrames = -1;
    private static long resumeWaitStart;
    /** The chunks are redrawn and the saved frame is on screen, held there by the rewind key. */
    private static boolean showing;
    /** Redrawing is only asked for while a frame is drawn, so the first frames can't tell whether it's done. */
    private static final int MIN_WAIT_FRAMES = 3;
    private static final int QUIET_FRAMES = 2;
    /** And this long, because a chunk that's being worked on doesn't count as waiting anymore. */
    private static final long QUIET_MILLIS = 25;
    private static int quietFrames;
    /** When the last frame was drawn while the game was held, in milliseconds. */
    private static long lastFrozenFrame;
    private static long quietSince;
    /** Whether the rewind changed anything that has to be drawn again. If not, there's next to nothing to wait for. */
    private static boolean redraws;
    /** When it began, and when the saved picture came up, in nanoseconds. Only for the notes. */
    private static long rewindStart, shownNanos;
    private static final long MAX_WAIT_MILLIS = 3000;
    /** Coming from another dimension, everything in view has to be drawn from nothing. */
    private static final long MAX_WAIT_CROSSING_MILLIS = 15000;
    private static boolean crossing;
    private static boolean checking;

    /** Half a frame of a video with 60 a second. */
    private static final long NOTICED_MILLIS = 8;

    // ================================================================ saving

    static void requestSave(Minecraft client) {
        // Without this, Save would do nothing if it's pressed while the game happens to make its own one.
        Save now = inProgress();
        saveNext = now != null && now.initial;
        requestSave(client, false);
    }

    /** A save nobody asked for, so it only happens if nothing else is going on. */
    static void requestQuiet(Minecraft client) {
        if (inProgress() == null && canSave(client)) requested.compareAndSet(null, new Save(Trail.nextNumber(), true));
    }

    private static boolean canSave(Minecraft client) {
        return client.getSingleplayerServer() != null && client.level != null && client.player != null && !client.player.isDeadOrDying();
    }

    /** Returns false if no save can be made right now. */
    static boolean requestSave(Minecraft client, boolean initial) {
        Save now = inProgress();
        // A quiet save doesn't get in the way. If it hasn't begun yet this one takes its place, and otherwise its turn is next.
        if (!canSave(client) || now != null && !now.quiet) return false;
        requested.set(initial ? Saves.createInitial() : Saves.create());
        return true;
    }

    /** Save was pressed during Initial Join, so it has to wait its turn. */
    private static boolean saveNext;

    /** The save that's being made right now. */
    static @Nullable Save inProgress() {
        // In this order, which is the one a save goes through them in, or one that's moving on could be missed.
        Save save = requested.get();
        if (save == null) save = awaitingClient;
        return save != null ? save : recording;
    }

    /** Render thread, end of a tick. */
    static void tick(Minecraft client) {
        if (saveNext && inProgress() == null) requestSave(client);
    }

    /** Server thread: copies a reopened save's moment at the end of the next tick. Its files and picture are already there. */
    static void remember(Save save) {
        if (awaitingClient != null || recording != null) return;
        save.reopened = true;
        requested.set(save);
    }

    /** Server thread, end of a tick. */
    public static void onServerTickEnd(IntegratedServer server) {
        if (!serverFrozen) {
            KeepLoaded.tick(server);
            Party.tick(server);
        }
        Save save = requested.get();
        // One at a time: a quiet one may still be on its way to your game.
        if (save == null || serverFrozen || awaitingClient != null || recording != null) return;
        if (save.quiet && !settled(server)) {
            requested.compareAndSet(save, null);
            return;
        }
        long start = System.nanoTime();
        save.serverNanos = Util.getNanos();
        save.serverTickDelayNanos = Access.tickStartTimeNanos(server) - save.serverNanos;
        if (!save.reopened) save.madeAt = LocalDateTime.now();
        save.server = ServerState.capture(server, save);
        save.worldNanos = System.nanoTime() - start;
        Tidy.world(save.server.takeCopies());
        if (!save.reopened && !save.quiet) {
            ServerPlayer you = you(server);
            save.openScreen = you == null ? null : OpenScreen.onServer(you);
        }
        Saves.active.add(save);
        Journals.started();
        awaitingClient = save;
        recording = save;
        // Only now, so there's never a moment where this looks like no save is being made. Another one may be next already.
        requested.compareAndSet(save, null);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (Party.isGuest(p.connection)) continue;
            p.connection.send(Signal.SAVE.ping(save.number));
            Access.flush(p.connection);
        }
        Party.saved(save);
        if (save.quiet) return;
        if (!checking && !save.reopened) StoredSaves.queue(server, save);
        Retake.LOG.info("Save {}: the world stood still for {} ms", save.number, (System.nanoTime() - start) / 1_000_000);
    }

    static @Nullable ServerPlayer you(IntegratedServer server) {
        return server.getPlayerList().getPlayer(Minecraft.getInstance().getUser().getProfileId());
    }

    /** Server thread: whether you're alive, and in the world you see. It takes your game a moment to follow you through a portal. */
    private static boolean settled(IntegratedServer server) {
        ServerPlayer you = you(server);
        ClientLevel seen = Minecraft.getInstance().level;
        return you != null && !you.isDeadOrDying() && !you.isRemoved() && seen != null && you.level().dimension() == seen.dimension();
    }

    /** Server thread: a packet from your game, or a friend's, is about to be handled. */
    public static void onServerApply(PacketListener listener, Packet<?> packet) {
        if (Party.isGuest(listener)) {
            Party.onApply(listener, packet);
            return;
        }
        Save save = recording;
        if (save == null) return;
        if (packet instanceof ServerboundPongPacket pong && isPongMarker(pong)) {
            if (Signal.value(pong.getId()) == save.number) {
                save.toServerDone = true;
                recording = null;
            }
            return;
        }
        save.toServer.add(new Save.Pending(listener, packet));
    }

    /**
     * A rewind asked for mid-frame; it happens at the start of the next frame, where saves are taken too.
     *
     * @param target asked for only then, because a quiet save can be let go of until the last moment
     * @param key    holds the saved frame for as long as it's down
     * @param stay   whether the saved frame stays until something is pressed
     */
    private record Wish(Supplier<@Nullable Save> target, KeyMapping key, boolean stay, long since) {
    }

    private static @Nullable Wish wish;
    /** The key that holds the saved frame of the last rewind. */
    private static @Nullable KeyMapping holding;
    /** A save that's being made is finished before the rewind, which takes a frame or two. This is for when something's wrong. */
    private static final long MAX_WAIT_FOR_SAVE_NANOS = 250_000_000;

    static void requestRewind(Save save, boolean stay) {
        requestRewind(() -> save, Retake.rewindKey, stay);
    }

    static void requestRewind(Supplier<@Nullable Save> target, KeyMapping key, boolean stay) {
        wish = new Wish(target, key, stay, System.nanoTime());
    }

    /** The saved frame stays on screen until a key or a mouse button is pressed. */
    private static boolean staying;
    /** What was pressed. It still does what it always does, or the first thing you do would go missing. */
    private static InputConstants.@Nullable Key pressed;
    /** The second click of a double click in the menu isn't meant for the saved frame. */
    private static final long DOUBLE_CLICK_NANOS = 300_000_000;

    /** A key or a mouse button went down. */
    public static void onPress(InputConstants.Key key) {
        if (!staying || !showing) return;
        if (key.getType() == InputConstants.Type.MOUSE && Util.getNanos() - shownNanos < DOUBLE_CLICK_NANOS) return;
        staying = false;
        pressed = key;
    }

    /** Whether a save is being made that somebody still wants after the rewind. */
    private static boolean savingFirst(Wish wish) {
        Save now = inProgress();
        return now != null && !now.quiet && System.nanoTime() - wish.since < MAX_WAIT_FOR_SAVE_NANOS;
    }

    public static boolean isPongMarker(ServerboundPongPacket packet) {
        return Signal.of(packet.getId()) == Signal.SAVED;
    }

    /** Render thread, start of every frame. */
    static void onFrameStart(Minecraft client) {
        if (wish != null && !savingFirst(wish)) {
            Save target = wish.target.get();
            holding = wish.key;
            staying = wish.stay;
            pressed = null;
            wish = null;
            if (target == null) {
                Retake.LOG.info("There's nothing to go back to yet");
            } else if (!target.quiet && !Saves.all.contains(target)) {
                Retake.LOG.warn("Save {} was deleted before the rewind", target.number);
            } else if (target.complete()) {
                rewind(client, target, false);
            } else if (target.stored != null) {
                // From an earlier session: through the world's files.
                MenuHold.leave();
                Curtain.rewind(target, staying);
            }
        }
        Save save = awaitingClient;
        if (save != null && client.level != null) {
            Queue<?> queue = Access.entries(client.packetProcessor());
            List<Save.Pending> before = new ArrayList<>();
            boolean found = false;
            for (Object o : queue) {
                Packet<?> p = Access.entryPacket(o);
                if (isMarker(p, save)) {
                    found = true;
                    break;
                }
                before.add(new Save.Pending(Access.entryListener(o), p));
            }
            if (found) captureClient(client, save, before);
        }
        if (frozenAt != null) whileFrozen(client);
    }

    /** True while your game must stop handling messages at our marker (so it can be saved at a frame start). */
    public static boolean holdAtMarker(Packet<?> packet) {
        Save save = awaitingClient;
        return save != null && isMarker(packet, save);
    }

    private static boolean isMarker(Packet<?> packet, Save save) {
        return Signal.of(packet) == Signal.SAVE && Signal.value(packet) == save.number;
    }

    /** Copies your game's half. The notes on it come after that, or it would take longer. */
    static SoundState copyGame(Minecraft client, Save save, List<Save.Pending> before) {
        // The game's clock counts in milliseconds, and the notes have to say exactly what it did.
        long start = Util.getMillis();
        save.clientNanos = start * 1_000_000;
        save.realNanos = SlowMotion.real(save.clientNanos);
        if (!save.reopened) save.clock = GameClock.read(client);
        else if (save.clock != null) GameClock.set(client, save.clock);
        save.behind = GameClock.behind();
        save.at = GameClock.read(client);
        // First of all, because it's the one thing that goes on while the rest is being copied.
        SoundState sound = SoundState.mark(client);
        // A reopened save carries on from what the clock said back then.
        if (save.patternClock == null) save.patternClock = RealClock.pattern(Util.getMillis());
        else RealClock.runPatterns(save.patternClock);
        save.toClient.addAll(before);
        save.client = ClientState.capture(client, save, sound);
        save.client.savedMillis = start;
        save.frameTimer = new FrameTimer(client.getDeltaTracker());
        save.dimension = client.level.dimension().identifier().getPath();
        return sound;
    }

    private static void captureClient(Minecraft client, Save save, List<Save.Pending> before) {
        long startNanos = System.nanoTime();
        SoundState sound = copyGame(client, save, before);
        // The world was copied a little earlier, but both go on from the same moment.
        save.serverTickDelayNanos += save.serverNanos - save.clientNanos;
        if (!save.reopened && !save.quiet) {
            save.heldKeys = HeldKeys.now(client);
            save.openScreen = OpenScreen.onClient(client, save.openScreen);
            save.sounds = SoundNotes.of(client, sound);
        }
        if (!save.reopened && !save.quiet) Thumbnails.take(client, save);
        awaitingClient = null;
        ClientPacketListener handler = client.getConnection();
        if (handler != null) handler.send(Signal.SAVED.pong(save.number));
        if (!save.quiet) Saves.finished(save);
        Trail.add(save);
        afterCopy(client, save);
        if (save.quiet) {
            Trail.Cost.add(System.nanoTime() - startNanos, save.worldNanos);
            return;
        }
        Retake.LOG.info("Save {}: the picture stood still for {} ms ({})", save.number, SlowMotion.realMillisSince(save.clientNanos), ClientState.TIMING.finish("picture and notes"));
        Hitches.watch("Save " + save.number);
        ClientState.countLater(save.client);
    }

    /** Your game was just copied, which took a moment. */
    static void afterCopy(Minecraft client, Save save) {
        Tidy.game(save.client.takeCopies());
        long took = Util.getMillis() - save.client.savedMillis;
        // The game doesn't notice a quiet save, it just runs on. Standing still would cost a bit of every turn of the mouse.
        if (!save.reopened && (!save.quiet || took >= NOTICED_MILLIS)) {
            save.stood = standStill(client, save, took);
            save.resumedNanos = SlowMotion.real(save.clientNanos + save.stood * 1_000_000);
            // Nearly no quiet save is ever gone back to. The cutter hears of one once it is, or if it left a gap.
            if (!checking && (!save.quiet || save.stood > 0)) TakeLog.saved(save);
        }
        // The cutter knows when it was really made, long ago.
        if (save.reopened) save.noted = true;
    }

    /**
     * Copying took a moment, and normally the game would catch up on it in one leap. Instead the next frame carries on
     * from the last one. A short moment is made up for bit by bit after that (see {@link GameClock}), and of a long one
     * most never happened. The world waits for that part too, or it would run ahead of the screen. In a friend's world it
     * can't, so there it's all made up for.
     *
     * @return how many milliseconds never happened
     */
    private static long standStill(Minecraft client, Save save, long millis) {
        IntegratedServer server = client.getSingleplayerServer();
        long gone = server == null ? 0 : GameClock.wholeSteps(millis);
        GameClock.setBehind(save.behind + millis - gone);
        FrameTimer.leaveOut(client.getDeltaTracker(), millis);
        RealClock.shift(client, millis);
        RealClock.runPatterns(save.patternClock);
        save.client.restoreFades(client, millis);
        Access.leaveOutMouse(client, SlowMotion.realMillisSince(save.clientNanos));
        if (gone > 0 && alive(server)) {
            server.execute(() -> {
                Access.setTickStartTimeNanos(server, Access.tickStartTimeNanos(server) + gone * 1_000_000);
                Access.shiftStopwatches(server, gone);
            });
        }
        return gone;
    }

    // ================================================================ rewinding

    /** Rewinds to {@code save} and carries on from it, or stays frozen on its frame for the checker. Returns false (with a reason shown) if it can't. */
    static boolean rewind(Minecraft client, Save save, boolean freeze) {
        IntegratedServer server = client.getSingleplayerServer();
        if (!alive(server) || !save.complete() || client.level == null) return false;
        boolean inScreen = halt(client, save);
        serverFrozen = true;
        // Let the server finish the tick it may be in the middle of.
        server.submit(() -> { }).join();
        dropUnfinished();
        // Before anything is put back, or every quiet save from the take that's thrown away would write down all of it.
        Trail.goBackTo(save);
        Tidy.finish();

        server.submit(() -> {
            StoredSaves.beforeRewind();
            Party.stop(server, save);
            Party.clear(Access.entries(server.packetProcessor()));
            save.server.restore(server, save);
            for (ServerPlayer p : server.getPlayerList().getPlayers()) Access.flush(p.connection);
        }).join();
        // Messages the server sent before (or while) being put back are still on their way: let them land, then drop.
        drainNetwork(client, server);
        Access.entries(client.packetProcessor()).clear();

        long worldBack = Util.getNanos();
        putBack(client, save, inScreen);
        Retake.LOG.info("Rewind to {}: world {} ms ({}), screen {} ms ({})", save,
                SlowMotion.realMillisSince(rewindStart) - SlowMotion.realMillisSince(worldBack), ServerState.TIMING, SlowMotion.realMillisSince(worldBack), ClientState.TIMING);
        // Going back a few seconds doesn't change which save the rewind key goes back to.
        if (!save.quiet && holding() == Retake.rewindKey) Saves.rewoundTo(save);
        if (!freeze) resume(client);
        return true;
    }

    /** The same in a friend's world, which they put back. Your game's half stays on the saved moment until they carry on. */
    static void goBackWithHost(Minecraft client, Save save) {
        boolean inScreen = halt(client, save);
        Tidy.finish();
        putBack(client, save, inScreen);
        Retake.LOG.info("The host went back to {}: screen {} ms ({})", save, SlowMotion.realMillisSince(rewindStart), ClientState.TIMING);
        resume(client);
    }

    /** Returns whether a screen was open. */
    private static boolean halt(Minecraft client, Save save) {
        // Closing the death screen has to wait until you're alive again, or the game opens a new one.
        boolean dead = client.player != null && client.player.isDeadOrDying();
        boolean inScreen = client.gui.screen() != null;
        if (inScreen && !dead) client.gui.setScreen(null);
        MenuHold.leave();
        crossing = !save.client.sameWorld(client);
        rewindStart = Util.getNanos();
        clientFrozen = true;
        client.getSoundManager().pauseAllExcept();
        return inScreen;
    }

    private static void putBack(Minecraft client, Save save, boolean inScreen) {
        redraws = save.client.restore(client, save);
        if (inScreen) Access.catchUp(client, holding());
        RealClock.shift(client, Util.getMillis() - save.client.savedMillis);
        RealClock.holdPatterns(save.patternClock);
        save.frameTimer.freezeOn(client.getDeltaTracker());
        Access.setPaused(client, true);
        frozenAt = save;
        resumeWaitFrames = -1;
    }

    /** A rewind in a friend's world went wrong, or they're gone. The game just goes on. */
    static void letGo(Minecraft client) {
        clientFrozen = false;
        frozenAt = null;
        showing = false;
        resumeWaitFrames = -1;
        RealClock.reset();
        Access.setPaused(client, false);
        SoundState.release(client);
    }

    /**
     * A save your game hasn't copied its half of yet never gets it: the message it was waiting for is thrown away by the
     * rewind. It would look like one is being made from then on, and no other one ever would be.
     */
    private static void dropUnfinished() {
        for (Save save : new Save[]{awaitingClient, recording}) {
            if (save == null) continue;
            Saves.active.remove(save);
            save.release();
        }
        awaitingClient = null;
        recording = null;
    }

    /** The key that holds the saved frame. Rewinding from the menu goes by the rewind key too. */
    private static KeyMapping holding() {
        return holding == null ? Retake.rewindKey : holding;
    }

    /** A server that crashed or is closing never answers, and waiting for it would hang the game. */
    static boolean alive(@Nullable IntegratedServer server) {
        return server != null && server.isRunning() && !server.isStopped();
    }

    private static void drainNetwork(Minecraft client, IntegratedServer server) {
        List<Connection> connections = new ArrayList<>();
        if (client.getConnection() != null) connections.add(client.getConnection().getConnection());
        for (ServerPlayer p : server.getPlayerList().getPlayers()) connections.add(Access.connection(p.connection));
        for (int round = 0; round < 3; round++) {
            for (Connection c : connections) Access.barrier(c);
        }
    }

    private static void whileFrozen(Minecraft client) {
        Save save = frozenAt;
        // Clock-driven bits of the screen (toasts, subtitles, the heart blink) are held still.
        save.client.reapply(client);
        RealClock.shift(client, Util.getMillis() - save.client.savedMillis);
        if (resumeWaitFrames >= 0) {
            if (!showing) Access.finishDrawing();
            // Chunks are handed out for redrawing a few per frame, so one quiet frame doesn't mean it's finished.
            quietFrames = Access.terrainReady(client.levelRenderer) ? quietFrames + 1 : 0;
            if (quietFrames <= 1) quietSince = Util.getMillis();
            int calm = crossing ? 4 : 1;
            boolean ready = showing || resumeWaitFrames++ >= (redraws ? MIN_WAIT_FRAMES : 1) && quietFrames >= QUIET_FRAMES * calm
                    && (!redraws || Util.getMillis() - quietSince >= QUIET_MILLIS * calm) && SoundState.ready()
                    && Party.everyoneBack(Util.getMillis() - resumeWaitStart);
            if (ready || Util.getMillis() - resumeWaitStart > (crossing ? MAX_WAIT_CROSSING_MILLIS : MAX_WAIT_MILLIS)) {
                long now = Util.getMillis();
                // Going on is a matter of the right moment, and the next one is never further away than a frame or two.
                long clock = save.client.savedMillis + GameClock.wholeSteps(now - save.client.savedMillis);
                boolean held = Follower.goingBack() ? Follower.waits(client) : !checking && (staying || Access.reallyPressed(holding()));
                if (!held && clock <= lastFrozenFrame) {
                    lastFrozenFrame = now;
                    return;
                }
                if (client.gui.screen() != null) Access.catchUp(client, holding());
                if (!showing) shownNanos = Util.getNanos();
                if (held) {
                    showing = true;
                    lastFrozenFrame = now;
                    return;
                }
                if (!showing) Retake.LOG.info("Rewind to {}: carried on after {} ms, {}", save, SlowMotion.realMillisSince(rewindStart), redraws ? "with chunks drawn again" : "nothing to draw again");
                showing = false;
                resumeWaitFrames = -1;
                finishResume(client, save, clock);
            } else {
                lastFrozenFrame = Util.getMillis();
            }
        }
    }

    /** Asks the held game to carry on as soon as the changed chunks are redrawn. */
    static void resume(Minecraft client) {
        if (frozenAt == null) return;
        if (client.gui.screen() != null && client.gui.screen() != frozenAt.client.screen()) client.gui.setScreen(null);
        showing = false;
        resumeWaitFrames = 0;
        quietFrames = 0;
        resumeWaitStart = lastFrozenFrame = Util.getMillis();
        whileFrozen(client);
    }

    /** True while frames are drawn but not shown, so half-redrawn chunks never reach the screen. */
    public static boolean hidingFrames() {
        return frozenAt != null && resumeWaitFrames >= 0 && !showing;
    }

    /** @param clock the moment that takes the place of the save's own one, in milliseconds */
    private static void finishResume(Minecraft client, Save save, long clock) {
        long shift = clock - save.client.savedMillis;
        save.client.reapply(client);
        RealClock.shift(client, shift);
        RealClock.runPatterns(save.patternClock, clock);
        save.client.restoreFades(client, shift);
        save.frameTimer.resumeOn(client.getDeltaTracker(), shift);
        GameClock.setBehind(save.behind);
        Access.clearKeyPresses();
        if (pressed != null && client.gui.screen() == null) Access.press(pressed, Retake.keys());
        pressed = null;
        staying = false;
        Access.setPaused(client, false);

        // Your game's side first: once the server runs again, everything it sends has to land behind these.
        PacketProcessor toClient = client.packetProcessor();
        if (Follower.goingBack()) {
            Follower.carryOn(client, save);
        } else {
            Access.entries(toClient).clear();
            for (Save.Pending p : save.toClient) Access.add(toClient, p.listener(), p.packet());
        }

        LongSet onScreen = Access.chunksOnScreen(client.level);
        for (Save.Pending p : save.toClient) {
            if (p.packet() instanceof ClientboundLevelChunkWithLightPacket chunk) onScreen.add(ChunkPos.pack(chunk.x(), chunk.z()));
        }

        IntegratedServer server = client.getSingleplayerServer();
        if (alive(server)) {
            server.submit(() -> {
                PacketProcessor toServer = server.packetProcessor();
                Party.clear(Access.entries(toServer));
                for (Save.Pending p : save.toServer) if (Party.isHost(p.listener())) Access.add(toServer, p.listener(), p.packet());
                Access.setTickStartTimeNanos(server, clock * 1_000_000 + save.serverTickDelayNanos);
                for (ServerPlayer p : server.getPlayerList().getPlayers()) Access.freshKeepAlive(p.connection, Party.isHost(p.connection));
                Access.shiftStopwatches(server, shift);
                ServerState.restorePlaces(server, save);
                Party.goOn(save);
                save.server.sendMissingChunks(server, onScreen);
                save.server.introduce(server);
                ServerState.showUnseen();
                ServerState.restoreOrder(server, save);
                serverFrozen = false;
                Party.chatGoesOn();
            }).join();
        }
        clientFrozen = false;
        frozenAt = null;
        SoundState.release(client);
        Hitches.watch("Rewind to " + save);
        if (!checking) TakeLog.rewound(save, rewindStart, shownNanos, Util.getNanos(), clock * 1_000_000);
        if (checking) Checker.afterResume(client, save);
    }

    static boolean isFrozen() {
        return frozenAt != null;
    }

    static void setChecking(boolean on) {
        checking = on;
    }

    /** Leaving the world: drop everything. */
    static void reset() {
        RealClock.reset();
        requested.set(null);
        awaitingClient = null;
        recording = null;
        saveNext = false;
        wish = null;
        staying = false;
        pressed = null;
        frozenAt = null;
        clientFrozen = false;
        serverFrozen = false;
        showing = false;
        resumeWaitFrames = -1;
        GameClock.setBehind(0);
        Trail.clear();
        Tidy.forget();
    }

}
