package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.KeepLoaded;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.SoundNotes;
import com.studiobing.retake.state.SoundState;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.PacketApplyBatcher;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.s2c.common.CommonPingS2CPacket;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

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
 */
public final class Timeline {
    /** Our marker pings carry this in their top bits, the rest is the save's number. */
    static final int PING_MARK = 0x5274_0000;
    static final int PONG_MARK = 0x5275_0000;
    private static final int MARK_MASK = 0xFFFF_0000;

    /** Stops server ticks. Set and cleared on the render thread, read on the server thread. */
    public static volatile boolean serverFrozen;
    /** Stops your game's ticks, input, sounds and animations. Render thread only. */
    public static boolean clientFrozen;

    /** A save the server should take at the end of its next tick. */
    static volatile @Nullable Save requested;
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

    // ================================================================ saving

    static void requestSave(MinecraftClient client) {
        // Without this, Save would do nothing if it's pressed while the game happens to make its own one.
        Save now = inProgress();
        saveNext = now != null && now.initial;
        requestSave(client, false);
    }

    /** Returns false if no save can be made right now. */
    static boolean requestSave(MinecraftClient client, boolean initial) {
        if (client.getServer() == null || client.world == null || client.player == null || client.player.isDead()) return false;
        if (inProgress() != null) return false;
        requested = initial ? Saves.createInitial() : Saves.create();
        return true;
    }

    /** Save was pressed during Initial Join, so it has to wait its turn. */
    private static boolean saveNext;

    /** The save that's being made right now. */
    static @Nullable Save inProgress() {
        // In this order, which is the one a save goes through them in, or one that's moving on could be missed.
        Save save = requested;
        if (save == null) save = awaitingClient;
        return save != null ? save : recording;
    }

    /** Render thread, end of a tick. */
    static void tick(MinecraftClient client) {
        if (saveNext && inProgress() == null) requestSave(client);
    }

    /** Server thread: copies a reopened save's moment at the end of the next tick. Its files and picture are already there. */
    static void remember(Save save) {
        if (awaitingClient != null || recording != null) return;
        save.reopened = true;
        requested = save;
    }

    /** Server thread, end of a tick. */
    public static void onServerTickEnd(IntegratedServer server) {
        if (!serverFrozen) KeepLoaded.tick(server);
        Save save = requested;
        if (save == null || serverFrozen) return;
        save.serverNanos = Util.getMeasuringTimeNano();
        save.serverTickDelayNanos = Access.tickStartTimeNanos(server) - save.serverNanos;
        if (!save.reopened) save.madeAt = LocalDateTime.now();
        save.server = ServerState.capture(server, save);
        if (!save.reopened) {
            ServerPlayerEntity you = server.getPlayerManager().getPlayer(MinecraftClient.getInstance().getSession().getUuidOrNull());
            save.openScreen = you == null ? null : OpenScreen.onServer(you);
        }
        Saves.active.add(save);
        awaitingClient = save;
        recording = save;
        // Only now, so there's never a moment where this looks like no save is being made.
        requested = null;
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            p.networkHandler.sendPacket(new CommonPingS2CPacket(PING_MARK | save.number));
            Access.flush(p.networkHandler);
        }
        if (!checking && !save.reopened) StoredSaves.queue(server, save);
        Retake.LOG.info("Save {}: the world stood still for {} ms", save.number, SlowMotion.realMillisSince(save.serverNanos));
    }

    /** Server thread: a packet from your game is about to be handled. */
    public static void onServerApply(PacketListener listener, Packet<?> packet) {
        Save save = recording;
        if (save == null) return;
        if (packet instanceof CommonPongC2SPacket pong && (pong.getParameter() & MARK_MASK) == PONG_MARK) {
            if ((pong.getParameter() & ~MARK_MASK) == save.number) {
                save.toServerDone = true;
                recording = null;
            }
            return;
        }
        save.toServer.add(new Save.Pending(listener, packet));
    }

    /** A rewind asked for mid-frame; it happens at the start of the next frame, where saves are taken too. */
    private static @Nullable Save pendingRewind;

    static void requestRewind(Save save) {
        pendingRewind = save;
    }

    public static boolean isPongMarker(CommonPongC2SPacket packet) {
        return (packet.getParameter() & MARK_MASK) == PONG_MARK;
    }

    /** Render thread, start of every frame. */
    static void onFrameStart(MinecraftClient client) {
        if (pendingRewind != null) {
            Save target = pendingRewind;
            pendingRewind = null;
            if (!Saves.all.contains(target)) {
                Retake.LOG.warn("Save {} was deleted before the rewind", target.number);
            } else if (target.complete()) {
                rewind(client, target, false);
            } else if (target.stored != null) {
                // From an earlier session: through the world's files.
                MenuHold.leave();
                Curtain.rewind(target);
            }
        }
        Save save = awaitingClient;
        if (save != null && client.world != null) {
            Queue<?> queue = Access.entries(client.getPacketApplyBatcher());
            List<Save.Pending> before = new ArrayList<>();
            boolean found = false;
            for (Object o : queue) {
                Packet<?> p = Access.entryPacket(o);
                if (p instanceof CommonPingS2CPacket ping && ping.getParameter() == (PING_MARK | save.number)) {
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
        return save != null && packet instanceof CommonPingS2CPacket ping && ping.getParameter() == (PING_MARK | save.number);
    }

    private static void captureClient(MinecraftClient client, Save save, List<Save.Pending> before) {
        // The game's clock counts in milliseconds, and the notes have to say exactly what it did.
        long start = Util.getMeasuringTimeMs();
        save.clientNanos = start * 1_000_000;
        // The world was copied a little earlier, but both go on from the same moment.
        save.serverTickDelayNanos += save.serverNanos - save.clientNanos;
        if (!save.reopened) save.clock = GameClock.read(client);
        else if (save.clock != null) GameClock.set(client, save.clock);
        save.behind = GameClock.behind();
        // First of all, because it's the one thing that goes on while the rest is being copied.
        SoundState sound = SoundState.mark(client);
        // A reopened save carries on from what the clock said back then.
        if (save.patternClock == null) save.patternClock = RealClock.pattern(Util.getMeasuringTimeMs());
        else RealClock.runPatterns(save.patternClock);
        save.toClient.addAll(before);
        save.client = ClientState.capture(client, save, sound);
        save.client.savedMillis = start;
        save.frameTimer = new FrameTimer(client.getRenderTickCounter());
        if (!save.reopened) {
            save.heldKeys = HeldKeys.now(client);
            save.openScreen = OpenScreen.onClient(client, save.openScreen);
            save.sounds = SoundNotes.of(client, sound);
        }
        save.dimension = client.world.getRegistryKey().getValue().getPath();
        if (!save.reopened) Thumbnails.take(client, save);
        awaitingClient = null;
        ClientPlayNetworkHandler handler = client.getNetworkHandler();
        if (handler != null) handler.sendPacket(new CommonPongC2SPacket(PONG_MARK | save.number));
        Saves.finished(save);
        if (!save.reopened) {
            long stood = standStill(client, save, Util.getMeasuringTimeMs() - start);
            if (!checking) TakeLog.saved(save, save.clientNanos, stood);
        }
        Retake.LOG.info("Save {}: the picture stood still for {} ms ({})", save.number, SlowMotion.realMillisSince(save.clientNanos), ClientState.TIMING.finish("picture and notes"));
        Hitches.watch("Save " + save.number);
        ClientState.countLater(save.client);
    }

    /**
     * Copying took a moment, and normally the game would catch up on it in one leap. Instead the next frame carries on
     * from the last one. A short moment is made up for bit by bit after that (see {@link GameClock}), and of a long one
     * most never happened. The world waits for that part too, or it would run ahead of the screen.
     *
     * @return how many milliseconds never happened
     */
    private static long standStill(MinecraftClient client, Save save, long millis) {
        long gone = GameClock.wholeSteps(millis);
        GameClock.setBehind(save.behind + millis - gone);
        FrameTimer.leaveOut(client.getRenderTickCounter(), millis);
        RealClock.shift(client, millis);
        RealClock.runPatterns(save.patternClock);
        save.client.restoreFades(client, millis);
        Access.leaveOutMouse(client, SlowMotion.realMillisSince(save.clientNanos));
        IntegratedServer server = client.getServer();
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
    static boolean rewind(MinecraftClient client, Save save, boolean freeze) {
        IntegratedServer server = client.getServer();
        if (!alive(server) || !save.complete() || client.world == null) return false;
        // Closing the death screen has to wait until you're alive again, or the game opens a new one.
        boolean dead = client.player != null && client.player.isDead();
        boolean inScreen = client.currentScreen != null;
        if (inScreen && !dead) client.setScreen(null);
        MenuHold.leave();
        crossing = !save.client.sameWorld(client);

        rewindStart = Util.getMeasuringTimeNano();
        clientFrozen = true;
        serverFrozen = true;
        client.getSoundManager().pauseAllExcept();
        // Let the server finish the tick it may be in the middle of.
        server.submit(() -> { }).join();

        server.submit(() -> {
            StoredSaves.beforeRewind();
            Access.entries(server.getPacketApplyBatcher()).clear();
            save.server.restore(server, save);
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) Access.flush(p.networkHandler);
        }).join();
        // Messages the server sent before (or while) being put back are still on their way: let them land, then drop.
        drainNetwork(client, server);
        Access.entries(client.getPacketApplyBatcher()).clear();

        long worldBack = Util.getMeasuringTimeNano();
        redraws = save.client.restore(client, save);
        if (inScreen) Access.catchUp(client, Retake.rewindKey);
        Retake.LOG.info("Rewind to save {}: world {} ms ({}), screen {} ms ({})", save.number,
                SlowMotion.realMillisSince(rewindStart) - SlowMotion.realMillisSince(worldBack), ServerState.TIMING, SlowMotion.realMillisSince(worldBack), ClientState.TIMING);
        RealClock.shift(client, Util.getMeasuringTimeMs() - save.client.savedMillis);
        RealClock.holdPatterns(save.patternClock);
        save.frameTimer.freezeOn(client.getRenderTickCounter());
        Access.setPaused(client, true);
        Saves.rewoundTo(save);
        frozenAt = save;
        resumeWaitFrames = -1;
        if (!freeze) resume(client);
        return true;
    }

    /** A server that crashed or is closing never answers, and waiting for it would hang the game. */
    static boolean alive(@Nullable IntegratedServer server) {
        return server != null && server.isRunning() && !server.isStopped();
    }

    private static void drainNetwork(MinecraftClient client, IntegratedServer server) {
        List<ClientConnection> connections = new ArrayList<>();
        if (client.getNetworkHandler() != null) connections.add(client.getNetworkHandler().getConnection());
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) connections.add(Access.connection(p.networkHandler));
        for (int round = 0; round < 3; round++) {
            for (ClientConnection c : connections) Access.barrier(c);
        }
    }

    private static void whileFrozen(MinecraftClient client) {
        Save save = frozenAt;
        // Clock-driven bits of the screen (toasts, subtitles, the heart blink) are held still.
        save.client.reapply(client);
        RealClock.shift(client, Util.getMeasuringTimeMs() - save.client.savedMillis);
        if (resumeWaitFrames >= 0) {
            if (!showing) Access.finishDrawing();
            // Chunks are handed out for redrawing a few per frame, so one quiet frame doesn't mean it's finished.
            quietFrames = Access.terrainReady(client.worldRenderer) ? quietFrames + 1 : 0;
            if (quietFrames <= 1) quietSince = Util.getMeasuringTimeMs();
            int calm = crossing ? 4 : 1;
            boolean ready = showing || resumeWaitFrames++ >= (redraws ? MIN_WAIT_FRAMES : 1) && quietFrames >= QUIET_FRAMES * calm
                    && (!redraws || Util.getMeasuringTimeMs() - quietSince >= QUIET_MILLIS * calm) && SoundState.ready();
            if (ready || Util.getMeasuringTimeMs() - resumeWaitStart > (crossing ? MAX_WAIT_CROSSING_MILLIS : MAX_WAIT_MILLIS)) {
                long now = Util.getMeasuringTimeMs();
                // Going on is a matter of the right moment, and the next one is never further away than a frame or two.
                long clock = save.client.savedMillis + GameClock.wholeSteps(now - save.client.savedMillis);
                boolean held = !checking && Access.reallyPressed(Retake.rewindKey);
                if (!held && clock <= lastFrozenFrame) {
                    lastFrozenFrame = now;
                    return;
                }
                if (client.currentScreen != null) Access.catchUp(client, Retake.rewindKey);
                if (!showing) shownNanos = Util.getMeasuringTimeNano();
                if (held) {
                    showing = true;
                    lastFrozenFrame = now;
                    return;
                }
                if (!showing) Retake.LOG.info("Rewind to save {}: carried on after {} ms, {}", save.number, SlowMotion.realMillisSince(rewindStart), redraws ? "with chunks drawn again" : "nothing to draw again");
                showing = false;
                resumeWaitFrames = -1;
                finishResume(client, save, clock);
            } else {
                lastFrozenFrame = Util.getMeasuringTimeMs();
            }
        }
    }

    /** Asks the held game to carry on as soon as the changed chunks are redrawn. */
    static void resume(MinecraftClient client) {
        if (frozenAt == null) return;
        if (client.currentScreen != null && client.currentScreen != frozenAt.client.screen()) client.setScreen(null);
        showing = false;
        resumeWaitFrames = 0;
        quietFrames = 0;
        resumeWaitStart = lastFrozenFrame = Util.getMeasuringTimeMs();
        whileFrozen(client);
    }

    /** True while frames are drawn but not shown, so half-redrawn chunks never reach the screen. */
    public static boolean hidingFrames() {
        return frozenAt != null && resumeWaitFrames >= 0 && !showing;
    }

    /** @param clock the moment that takes the place of the save's own one, in milliseconds */
    private static void finishResume(MinecraftClient client, Save save, long clock) {
        long shift = clock - save.client.savedMillis;
        save.client.reapply(client);
        RealClock.shift(client, shift);
        RealClock.runPatterns(save.patternClock, clock);
        save.client.restoreFades(client, shift);
        save.frameTimer.resumeOn(client.getRenderTickCounter(), shift);
        GameClock.setBehind(save.behind);
        Access.clearKeyPresses();
        Access.setPaused(client, false);

        // Your game's side first: once the server runs again, everything it sends has to land behind these.
        PacketApplyBatcher toClient = client.getPacketApplyBatcher();
        Access.entries(toClient).clear();
        for (Save.Pending p : save.toClient) Access.add(toClient, p.listener(), p.packet());

        LongSet onScreen = Access.chunksOnScreen(client.world);
        for (Save.Pending p : save.toClient) {
            if (p.packet() instanceof ChunkDataS2CPacket chunk) onScreen.add(ChunkPos.toLong(chunk.getChunkX(), chunk.getChunkZ()));
        }

        IntegratedServer server = client.getServer();
        if (alive(server)) {
            server.submit(() -> {
                PacketApplyBatcher toServer = server.getPacketApplyBatcher();
                Access.entries(toServer).clear();
                for (Save.Pending p : save.toServer) Access.add(toServer, p.listener(), p.packet());
                Access.setTickStartTimeNanos(server, clock * 1_000_000 + save.serverTickDelayNanos);
                for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) Access.freshKeepAlive(p.networkHandler);
                Access.shiftStopwatches(server, shift);
                ServerState.restorePlaces(server, save);
                ServerState.sendMissingChunks(server, onScreen);
                ServerState.showUnseen();
                ServerState.restoreOrder(server, save);
                serverFrozen = false;
            }).join();
        }
        clientFrozen = false;
        frozenAt = null;
        SoundState.release(client);
        Hitches.watch("Rewind to save " + save.number);
        if (!checking) TakeLog.rewound(save, rewindStart, shownNanos, Util.getMeasuringTimeNano(), clock * 1_000_000);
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
        requested = null;
        awaitingClient = null;
        recording = null;
        saveNext = false;
        pendingRewind = null;
        frozenAt = null;
        clientFrozen = false;
        serverFrozen = false;
        showing = false;
        resumeWaitFrames = -1;
        GameClock.setBehind(0);
    }

}
