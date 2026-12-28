package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.FirstTicks;
import com.studiobing.retake.state.Journals;
import com.studiobing.retake.state.KeepLoaded;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.SoundNotes;
import com.studiobing.retake.state.SoundState;
import com.studiobing.retake.state.YourBody;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.PacketApplyBatcher;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;
import net.minecraft.util.math.ChunkPos;
import org.jspecify.annotations.Nullable;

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

    static void requestSave(MinecraftClient client) {
        // Without this, Save would do nothing if it's pressed while the game happens to make its own one.
        Save now = inProgress();
        saveNext = now != null && (now.initial || now.joined != null);
        requestSave(client, false);
    }

    /** A save nobody asked for, so it only happens if nothing else is going on. */
    static void requestQuiet(MinecraftClient client) {
        if (inProgress() == null && canSave(client)) requested.compareAndSet(null, new Save(Trail.nextNumber(), true));
    }

    private static boolean canSave(MinecraftClient client) {
        // While someone else is the moderator, theirs is the game that counts, and you can be dead for as long as you like.
        return client.getServer() != null && client.world != null && client.player != null && (!client.player.isDead() || !Moderator.you());
    }

    /** Returns false if no save can be made right now. */
    static boolean requestSave(MinecraftClient client, boolean initial) {
        return request(client, initial ? Saves::createInitial : Saves::create);
    }

    private static boolean request(MinecraftClient client, Supplier<Save> make) {
        Save now = inProgress();
        // A quiet save doesn't get in the way. If it hasn't begun yet this one takes its place, and otherwise its turn is next.
        if (!canSave(client) || now != null && !now.quiet) return false;
        requested.set(make.get());
        return true;
    }

    /** Save was pressed while the game made one by itself, so it has to wait its turn. */
    private static boolean saveNext;

    /** The save that's being made right now. */
    static @Nullable Save inProgress() {
        // In this order, which is the one a save goes through them in, or one that's moving on could be missed.
        Save save = requested.get();
        if (save == null) save = awaitingClient;
        return save != null ? save : recording;
    }

    /** Whether what's on screen right now is still going to be in a save. */
    static boolean saving() {
        return saveNext || requested.get() != null || awaitingClient != null;
    }

    /** Render thread, end of a tick. */
    static void tick(MinecraftClient client) {
        if (saveNext && inProgress() == null && !MenuHold.on()) requestSave(client);
        // The menu you invited them from would be in the picture, and still be open after every rewind to it.
        boolean inMenu = MenuHold.on() || client.currentScreen != null && client.currentScreen.shouldPause();
        Party.Guest friend = inMenu ? null : Party.newcomer();
        if (friend != null && request(client, () -> Saves.createJoined(friend.person.name()))) friend.welcomed = true;
    }

    /** A reopened save whose world is in its {@link FirstTicks}, and how many of them are left before it's copied. Server thread. */
    private static volatile @Nullable Save waking;
    private static int ticksLeft;

    /** Server thread: copies a reopened save's moment after its {@link FirstTicks}. Its files and picture are already there. */
    static void remember(MinecraftServer server, Save save) {
        waking = save;
        ticksLeft = FirstTicks.COUNT;
        FirstTicks.begin(server, save.sky, save.places);
    }

    /**
     * The picture of a reopened save goes away. If its world was too slow to be copied by then, it never is, because by now you
     * may have moved. Its files are still there. Server thread.
     */
    static void uncovered(MinecraftServer server, @Nullable Save save) {
        if (save == null) return;
        if (waking == save) {
            waking = null;
            FirstTicks.finish(server);
        }
        if (save.reopened) requested.compareAndSet(save, null);
    }

    private static void awake(IntegratedServer server) {
        Save save = waking;
        if (save == null || --ticksLeft > 0) return;
        waking = null;
        FirstTicks.finish(server);
        Curtain.release(server);
        if (awaitingClient != null || recording != null) return;
        save.reopened = true;
        requested.set(save);
    }

    /** Server thread, end of a tick. */
    public static void onServerTickEnd(IntegratedServer server) {
        if (!Side.frozen) {
            KeepLoaded.tick(server);
            Party.tick(server);
            awake(server);
        }
        Save save = requested.get();
        // One at a time: a quiet one may still be on its way to your game.
        if (save == null || Side.frozen || awaitingClient != null || recording != null) return;
        if (save.quiet && !settled(server)) {
            requested.compareAndSet(save, null);
            return;
        }
        long start = System.nanoTime();
        try {
            save.copyWorld(server);
        } catch (RuntimeException | LinkageError | VirtualMachineError e) {
            // Something of another mod's, most likely. The game goes on.
            Retake.LOG.error("Couldn't copy the world for {}", save, e);
            requested.compareAndSet(save, null);
            MinecraftClient.getInstance().execute(() -> {
                Trail.failed(save);
                Saves.failed(save);
            });
            return;
        }
        if (!save.reopened && !save.quiet) {
            ServerPlayerEntity you = Side.here.you(server);
            save.openScreen = you == null ? null : OpenScreen.onServer(you);
        }
        Saves.active.add(save);
        Journals.started();
        awaitingClient = save;
        recording = save;
        // Only now, so there's never a moment where this looks like no save is being made. Another one may be next already.
        requested.compareAndSet(save, null);
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (Party.isGuest(p.networkHandler)) continue;
            p.networkHandler.sendPacket(Signal.SAVE.ping(save.number));
            Access.flush(p.networkHandler);
        }
        Party.saved(save);
        if (save.quiet) return;
        if (!checking && !save.reopened) StoredSaves.queue(server, save);
        Retake.LOG.info("Save {}: the world stood still for {} ms", save.number, (System.nanoTime() - start) / 1_000_000);
    }

    /** Server thread: whether you're alive, and in the world you see. It takes your game a moment to follow you through a portal. */
    private static boolean settled(IntegratedServer server) {
        ServerPlayerEntity you = Side.here.you(server);
        ClientWorld seen = MinecraftClient.getInstance().world;
        boolean alive = you != null && !you.isDead() && !you.isRemoved();
        return you != null && (alive || !Moderator.you()) && seen != null && you.getEntityWorld().getRegistryKey() == seen.getRegistryKey();
    }

    /** Server thread: a packet from your game, or a friend's, is about to be handled. */
    static void onServerApply(PacketListener listener, Packet<?> packet) {
        if (Party.isGuest(listener)) {
            Party.onApply(listener, packet);
            return;
        }
        Save save = recording;
        if (save == null) return;
        if (packet instanceof CommonPongC2SPacket pong && Signal.of(pong.getParameter()) == Signal.SAVED) {
            if (Signal.value(pong.getParameter()) == save.number) {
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
     * @param remote whether that's up to a friend's keys and not yours
     */
    private record Wish(Supplier<@Nullable Save> target, KeyBinding key, boolean stay, boolean remote, long since) {
    }

    private static @Nullable Wish wish;
    /** The key that holds the saved frame of the last rewind. */
    private static @Nullable KeyBinding holding;
    /**
     * A save that's being made is finished before the rewind, which takes a frame or two. This is for when something's wrong.
     * By the game's clock, because in slow motion a tick can take a whole second.
     */
    static final long MAX_WAIT_FOR_SAVE_NANOS = 1_000_000_000;

    static void requestRewind(Save save, boolean stay) {
        requestRewind(() -> save, RetakeClient.rewindKey, stay, false);
    }

    static void requestRewind(Supplier<@Nullable Save> target, KeyBinding key, boolean stay, boolean remote) {
        wish = new Wish(target, key, stay, remote, Util.getMeasuringTimeNano());
    }

    /** You asked for a rewind in a friend's world (see {@link Remote}), and it's on its way. */
    static void expectRewind(@Nullable KeyBinding key, boolean stay) {
        holding = key;
        staying = stay;
        pressed = null;
    }

    /** Whether you still want to look at the saved frame. */
    static boolean looks(MinecraftClient client) {
        if (client.currentScreen != null) Access.catchUp(client, holding());
        return staying || Access.reallyPressed(holding());
    }

    /** It's up to a friend how long the saved frame stays. */
    private static boolean remote;
    /** The saved frame stays on screen until a key or a mouse button is pressed. */
    private static boolean staying;
    /** What was pressed. It still does what it always does, or the first thing you do would go missing. */
    private static InputUtil.@Nullable Key pressed;
    /** The second click of a double click in the menu isn't meant for the saved frame. */
    private static final long DOUBLE_CLICK_NANOS = 300_000_000;

    /** A key or a mouse button went down. */
    public static void onPress(InputUtil.Key key) {
        if (!staying || !showing) return;
        if (key.getCategory() == InputUtil.Type.MOUSE && Util.getMeasuringTimeNano() - shownNanos < DOUBLE_CLICK_NANOS) return;
        staying = false;
        pressed = key;
    }

    /** Whether a save is being made that somebody still wants after the rewind. */
    private static boolean savingFirst(Wish wish) {
        Save now = inProgress();
        return (saveNext || now != null && !now.quiet) && Util.getMeasuringTimeNano() - wish.since < MAX_WAIT_FOR_SAVE_NANOS;
    }

    /** Render thread, start of every frame. */
    static void onFrameStart(MinecraftClient client) {
        if (wish != null && !savingFirst(wish)) {
            Save target = wish.target.get();
            holding = wish.key;
            remote = wish.remote;
            staying = wish.stay && !remote;
            boolean stays = wish.stay;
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
                Curtain.rewind(target, stays);
            }
        }
        Save save = awaitingClient;
        if (save != null && client.world != null) {
            Queue<?> queue = Access.entries(client.getPacketApplyBatcher());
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
            // A world that was just opened has a few last things to say about you. They're handled this frame, and the marker holds.
            if (found && (before.isEmpty() || !save.reopened)) captureClient(client, save, before);
        }
        if (frozenAt != null) whileFrozen(client);
    }

    /** True while your game must stop handling messages at our marker (so it can be saved at a frame start). */
    static boolean holdAtMarker(Packet<?> packet) {
        Save save = awaitingClient;
        return save != null && isMarker(packet, save);
    }

    private static boolean isMarker(Packet<?> packet, Save save) {
        return Signal.of(packet) == Signal.SAVE && Signal.value(packet) == save.number;
    }

    /** Copies your game's half. The notes on it come after that, or it would take longer. */
    static SoundState copyGame(MinecraftClient client, Save save, List<Save.Pending> before) {
        // The game's clock counts in milliseconds, and the notes have to say exactly what it did.
        long start = Util.getMeasuringTimeMs();
        save.clientNanos = start * 1_000_000;
        save.realNanos = SlowMotion.real(save.clientNanos);
        if (save.reopened) {
            // As late as this, because the world has just told your game a few last things about you.
            YourBody.settle(client);
            if (save.stance != null) YourBody.take(client, save.stance);
        } else if (!save.quiet) {
            save.stance = YourBody.now(client);
        }
        if (!save.reopened) save.clock = GameClock.read(client);
        else if (save.clock != null) GameClock.set(client, save.clock);
        save.behind = GameClock.behind();
        save.at = GameClock.read(client);
        // First of all, because it's the one thing that goes on while the rest is being copied.
        SoundState sound = SoundState.mark(client);
        // A reopened save carries on from what the clock said back then.
        if (save.patternClock == null) save.patternClock = RealClock.pattern(Util.getMeasuringTimeMs());
        else RealClock.runPatterns(save.patternClock);
        save.toClient.addAll(before);
        save.client = ClientState.capture(client, save, sound);
        save.client.savedMillis = start;
        save.frameTimer = new FrameTimer(client.getRenderTickCounter());
        save.dimension = client.world.getRegistryKey().getValue().getPath();
        return sound;
    }

    private static void captureClient(MinecraftClient client, Save save, List<Save.Pending> before) {
        long startNanos = System.nanoTime();
        SoundState sound;
        try {
            sound = copyGame(client, save, before);
        } catch (RuntimeException | LinkageError | VirtualMachineError e) {
            // Something of another mod's, most likely. The game goes on, and the save is whatever gets to the disk.
            Retake.LOG.error("Couldn't copy your game for {}", save, e);
            dropCopy(save);
            Trail.failed(save);
            awaitingClient = null;
            recording = null;
            return;
        }
        // The world was copied a little earlier, but both go on from the same moment.
        save.serverTickDelayNanos += save.serverNanos - save.clientNanos;
        if (!save.reopened && !save.quiet) {
            save.heldKeys = HeldKeys.now(client);
            try {
                save.openScreen = SeenScreen.onClient(client, save.openScreen);
                SoundNotes sounds = SoundNotes.of(client, sound);
                save.sounds = sounds == null ? null : sounds::toJson;
                Thumbnails.take(client, save);
            } catch (RuntimeException | LinkageError | VirtualMachineError e) {
                // Those are only for later, once the world was closed.
                Retake.LOG.error("Couldn't write everything down for {}", save, e);
            }
        }
        awaitingClient = null;
        ClientPlayNetworkHandler handler = client.getNetworkHandler();
        if (handler != null) handler.sendPacket(Signal.SAVED.pong(save.number));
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
    static void afterCopy(MinecraftClient client, Save save) {
        Tidy.game(save.client.takeCopies());
        long took = Util.getMeasuringTimeMs() - save.client.savedMillis;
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
    private static long standStill(MinecraftClient client, Save save, long millis) {
        IntegratedServer server = client.getServer();
        long gone = server == null ? 0 : GameClock.wholeSteps(millis);
        GameClock.setBehind(save.behind + millis - gone);
        FrameTimer.leaveOut(client.getRenderTickCounter(), millis);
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
    static boolean rewind(MinecraftClient client, Save save, boolean freeze) {
        IntegratedServer server = client.getServer();
        if (!alive(server) || !save.complete() || client.world == null) return false;
        boolean inScreen = halt(client, save);
        Side.frozen = true;
        // Let the server finish the tick it may be in the middle of.
        server.submit(() -> { }).join();
        dropUnfinished();
        // Before anything is put back, or every quiet save from the take that's thrown away would write down all of it.
        Trail.goBackTo(save);
        Tidy.finish();

        server.submit(() -> {
            StoredSaves.beforeRewind();
            Party.stop(server, save);
            Party.clear(Access.entries(server.getPacketApplyBatcher()));
            save.server.restore(server, save);
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) Access.flush(p.networkHandler);
        }).join();
        // Messages the server sent before (or while) being put back are still on their way: let them land, then drop.
        drainNetwork(client, server);
        Access.entries(client.getPacketApplyBatcher()).clear();

        long worldBack = Util.getMeasuringTimeNano();
        putBack(client, save, inScreen);
        Retake.LOG.info("Rewind to {}: world {} ms ({}), screen {} ms ({})", save,
                SlowMotion.realMillisSince(rewindStart) - SlowMotion.realMillisSince(worldBack), ServerState.TIMING, SlowMotion.realMillisSince(worldBack), ClientState.TIMING);
        // Going back a few seconds doesn't change which save the rewind key goes back to.
        if (!save.quiet && holding() == RetakeClient.rewindKey) Saves.rewoundTo(save);
        if (!freeze) resume(client);
        return true;
    }

    /** The same in a friend's world, which they put back. Your game's half stays on the saved moment until they carry on. */
    static void goBackWithHost(MinecraftClient client, Save save) {
        boolean inScreen = halt(client, save);
        Tidy.finish();
        putBack(client, save, inScreen);
        Retake.LOG.info("The host went back to {}: screen {} ms ({})", save, SlowMotion.realMillisSince(rewindStart), ClientState.TIMING);
        resume(client);
    }

    /** Returns whether a screen was open. */
    private static boolean halt(MinecraftClient client, Save save) {
        // Closing the death screen has to wait until you're alive again, or the game opens a new one.
        boolean dead = client.player != null && client.player.isDead();
        boolean inScreen = client.currentScreen != null;
        if (inScreen && !dead) client.setScreen(null);
        MenuHold.leave();
        crossing = !save.client.sameWorld(client);
        rewindStart = Util.getMeasuringTimeNano();
        clientFrozen = true;
        client.getSoundManager().pauseAllExcept();
        return inScreen;
    }

    private static void putBack(MinecraftClient client, Save save, boolean inScreen) {
        redraws = save.client.restore(client, save);
        if (inScreen) Access.catchUp(client, holding());
        RealClock.shift(client, Util.getMeasuringTimeMs() - save.client.savedMillis);
        RealClock.holdPatterns(save.patternClock);
        save.frameTimer.freezeOn(client.getRenderTickCounter());
        Access.setPaused(client, true);
        frozenAt = save;
        resumeWaitFrames = -1;
    }

    /** A rewind in a friend's world went wrong, or they're gone. The game just goes on. */
    static void letGo(MinecraftClient client) {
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
        // One that hasn't even begun would be made after the rewind. Those that come by themselves may be.
        Save next = requested.get();
        if (next != null && !next.initial && next.joined == null && requested.compareAndSet(next, null) && !next.quiet && !next.reopened) Saves.failed(next);
        saveNext = false;
        for (Save save : new Save[]{awaitingClient, recording}) {
            if (save != null) dropCopy(save);
        }
        awaitingClient = null;
        recording = null;
    }

    private static void dropCopy(Save save) {
        Saves.active.remove(save);
        save.release();
    }

    /** The key that holds the saved frame. Rewinding from the menu goes by the rewind key too. */
    private static KeyBinding holding() {
        return holding == null ? RetakeClient.rewindKey : holding;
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
            long waited = Util.getMeasuringTimeMs() - resumeWaitStart;
            boolean ready = showing || resumeWaitFrames++ >= (redraws ? MIN_WAIT_FRAMES : 1) && quietFrames >= QUIET_FRAMES * calm
                    && (!redraws || Util.getMeasuringTimeMs() - quietSince >= QUIET_MILLIS * calm) && SoundState.ready()
                    || waited > (crossing ? MAX_WAIT_CROSSING_MILLIS : MAX_WAIT_MILLIS);
            // How long everyone else's game may take isn't up to yours.
            if (showing || ready && Party.everyoneBack(waited)) {
                long now = Util.getMeasuringTimeMs();
                // Going on is a matter of the right moment, and the next one is never further away than a frame or two.
                long clock = save.client.savedMillis + GameClock.wholeSteps(now - save.client.savedMillis);
                boolean held = Follower.goingBack() ? Follower.waits(client)
                        : !checking && (remote ? Moderator.looking() : staying || Access.reallyPressed(holding()));
                // While the answer from a friend's world is on its way the picture would stand still, and be in the recording.
                boolean soon = held && !showing && Follower.answerIsDue() && !looks(client);
                if (soon || !held && clock <= lastFrozenFrame) {
                    lastFrozenFrame = now;
                    return;
                }
                if (client.currentScreen != null) Access.catchUp(client, holding());
                if (!showing) shownNanos = Util.getMeasuringTimeNano();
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
        if (pressed != null && client.currentScreen == null) Access.press(pressed, RetakeClient.keys());
        pressed = null;
        staying = false;
        Access.setPaused(client, false);

        // Your game's side first: once the server runs again, everything it sends has to land behind these.
        PacketApplyBatcher toClient = client.getPacketApplyBatcher();
        if (Follower.goingBack()) {
            Follower.carryOn(client, save);
        } else {
            Access.entries(toClient).clear();
            for (Save.Pending p : save.toClient) Access.add(toClient, p.listener(), p.packet());
        }

        LongSet onScreen = Access.chunksOnScreen(client.world);
        for (Save.Pending p : save.toClient) {
            if (p.packet() instanceof ChunkDataS2CPacket chunk) onScreen.add(ChunkPos.toLong(chunk.getChunkX(), chunk.getChunkZ()));
        }

        IntegratedServer server = client.getServer();
        if (alive(server)) {
            server.submit(() -> Side.goOn(server, save, clock * 1_000_000, onScreen)).join();
        }
        clientFrozen = false;
        frozenAt = null;
        SoundState.release(client);
        Hitches.watch("Rewind to " + save);
        if (!checking) TakeLog.rewound(save, rewindStart, shownNanos, Util.getMeasuringTimeNano(), clock * 1_000_000);
        if (checking) Checker.afterResume(client, save);
    }

    static boolean isFrozen() {
        return frozenAt != null;
    }

    static void setChecking(boolean on) {
        checking = on;
    }

    /**
     * You're leaving in the middle of a rewind, so the world has to go on without you. It only closes in a tick of its own, and
     * what it writes down has to be all of the save and not half of it.
     */
    static void leave(MinecraftClient client) {
        Save save = frozenAt;
        IntegratedServer server = client.getServer();
        if (save == null || !Side.frozen || !alive(server)) return;
        try {
            server.submit(() -> Side.goOn(server, save, Util.getMeasuringTimeNano(), LongSets.EMPTY_SET)).join();
        } catch (RuntimeException e) {
            Retake.LOG.error("Couldn't finish the rewind before leaving", e);
        }
    }

    /** Leaving the world: drop everything. */
    static void reset() {
        RealClock.reset();
        requested.set(null);
        waking = null;
        dropUnfinished();
        saveNext = false;
        wish = null;
        holding = null;
        remote = false;
        staying = false;
        pressed = null;
        frozenAt = null;
        clientFrozen = false;
        Side.frozen = false;
        showing = false;
        resumeWaitFrames = -1;
        GameClock.setBehind(0);
        Trail.clear();
        Tidy.forget();
    }

}
