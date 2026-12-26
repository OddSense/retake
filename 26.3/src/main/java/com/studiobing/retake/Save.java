package com.studiobing.retake;

import com.google.gson.JsonElement;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.FirstTicks;
import com.studiobing.retake.state.Place;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.SharedStates;
import com.studiobing.retake.state.Stance;
import com.studiobing.retake.state.WorldAccess;
import com.studiobing.retake.state.WorldJournal;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * One moment you can rewind to: the server half, the client half, and the packets that were on their way between the
 * two at that instant.
 */
public final class Save {
    public final int number;
    /** Made by itself every second or so, to go back a number of seconds (see {@link Trail}). Not in the menu, and never stored. */
    public final boolean quiet;
    /** Copy-on-write journals, one per world. Server worlds are added on the server thread, the drawn world on ours. */
    public final Map<Level, WorldJournal> journals = new ConcurrentHashMap<>();

    /** The saved data all dimensions share. */
    public volatile @Nullable SharedStates shared;

    public volatile @Nullable ServerState server;
    public @Nullable ClientState client;

    /** Packets the client had received but not handled yet when it was saved. */
    public final List<Pending> toClient = new ArrayList<>();
    /** Packets the server handled after its save but that the client sent before its own. Friends' ones can still come in while yours are complete. */
    public final List<Pending> toServer = Collections.synchronizedList(new ArrayList<>());
    public volatile boolean toServerDone;

    /** Friends whose game has a copy too, and ones that were asked to make one and haven't answered yet (see {@link Party}). */
    final Set<PacketListener> copied = ConcurrentHashMap.newKeySet(), asked = ConcurrentHashMap.newKeySet();
    /** When they were asked. */
    long askedAt;

    /** When each half was taken, on the game's own clock (nanoseconds). */
    public long serverNanos;
    public long clientNanos;
    /** How long the server still had to wait for its next tick when your half was taken. */
    public long serverTickDelayNanos;
    /** What {@link GameClock#read} said, or null for a stored save from before 0.40.0. */
    volatile @Nullable Double clock;
    /** How far the game was behind at the save, from the one before it. */
    long behind;
    /** The same clock again, in ticks. It stops while the game is paused, and a rewind sets it back too. */
    double at;
    /** For how many milliseconds the game stood still while your half was taken, and when that really began and ended. For the cutter. */
    long stood, realNanos, resumedNanos;
    /** How long the world stood still for it. */
    volatile long worldNanos;
    /** Whether the cutter knows about it. */
    boolean noted;
    /** The save that came before it, for as long as that one is there. */
    private @Nullable Save before;
    /** For how many ticks since that one you were dead. */
    private double missed;
    /** It's deleted, or was too long ago. */
    private volatile boolean released;
    /** Real-world date and time of the save, for the menu. */
    public LocalDateTime madeAt = LocalDateTime.now();
    public String dimension = "";
    /** What the clock of the moving patterns said (see {@link RealClock}), or null for a stored save from before 0.32.0. */
    volatile @Nullable Long patternClock;

    /** The frame timer at the save, so the frozen frame and the first frame after it match the recording. */
    public @Nullable FrameTimer frameTimer;
    /** Movement and click keys held at the save, to show on its picture. */
    public List<String> heldKeys = List.of();

    /** The name it was given, or null while it's just "Save 3". */
    public volatile @Nullable String name;
    /** Made by itself when the world was opened (see {@link InitialJoin}). */
    volatile boolean initial;
    /** Made by itself when a player with this name came in, or null. Going back to it can't take them out of the world again. */
    volatile @Nullable String joined;
    /** Everyone who was in the world. Whoever isn't one of them has to leave when it goes back here. Null if nobody knows. */
    volatile @Nullable Set<UUID> people;
    /** Which of them were operators. That doesn't go back, but what their game knows of it does. */
    private Set<UUID> operators = Set.of();

    public String title() {
        if (name != null) return name;
        if (joined != null) return Component.translatable("retake.saves.join", joined).getString();
        return (initial ? Component.translatable("retake.saves.initial") : Component.translatable("retake.saves.label", number)).getString();
    }

    /** Where this save is kept in the world's folder, once it's fully written. */
    public volatile @Nullable Path stored;
    /** The screen that was open, for when the world was closed since. */
    volatile @Nullable OpenScreen openScreen;
    /** How you were moving, and how far everything that glides had come. */
    volatile @Nullable Stance stance;
    /** How far the rain was, where it was just starting or stopping (see {@link FirstTicks#sky}). */
    volatile Map<String, float[]> sky = Map.of();
    /** Who shared a ride or was in bed. */
    volatile List<Place> places = List.of();
    /** What was playing, for the same reason. Only a game can read it, and it may not be all there right away. */
    volatile @Nullable Supplier<@Nullable JsonElement> sounds;
    /** The same and more for everyone on a server, by who it is. */
    final Map<UUID, Theirs> theirs = new ConcurrentHashMap<>();
    /** Not one of yours, but one in the menu of a friend's world you're the moderator of. Whether the host can go back to it. */
    boolean there;
    /** The host was asked for its picture. */
    boolean pictureAsked;
    /** It came from an earlier session, and the running game copied it when it was opened again. */
    volatile boolean reopened;
    volatile CompletableFuture<Void> writing = CompletableFuture.completedFuture(null);
    /** The picture as a file, ready some frames after the save. */
    final CompletableFuture<byte[]> picture = new CompletableFuture<>();

    public @Nullable DynamicTexture thumbnail;
    public @Nullable Identifier thumbnailId;
    public int thumbWidth, thumbHeight;

    public Save(int number) {
        this(number, false);
    }

    Save(int number, boolean quiet) {
        this.number = number;
        this.quiet = quiet;
    }

    void comesAfter(@Nullable Save save, double missed) {
        before = save;
        this.missed = missed;
    }

    /** The one before it that's still there. */
    @Nullable Save before() {
        while (before != null && before.released) {
            missed += before.missed;
            before = before.before;
        }
        return before;
    }

    /** What doesn't count of the time since {@link #before()}, in ticks. */
    double missed() {
        before();
        return missed;
    }

    /** For the log. */
    @Override
    public String toString() {
        return quiet ? "a quiet save" : "save " + number;
    }

    /** Whether there's any way back to it: the running game's own copy, or the one in the world's folder. */
    public boolean canRewind() {
        return complete() || stored != null || there;
    }

    /** On a server there's nothing but the world to copy. */
    volatile boolean worldOnly;

    /** Whether the running game still has its own copy, for a seamless rewind. */
    public boolean complete() {
        return server != null && (worldOnly || client != null && toServerDone);
    }

    /** Whether the running game had its own copy, but the one on the disk is all that's left. */
    boolean movedOut() {
        return released && stored != null;
    }

    /** How many chunks were loaded after it, all of which would have to be there again for a rewind. */
    int landSince() {
        int all = 0;
        for (WorldJournal journal : journals.values()) all += journal.loadedSince.size();
        return all;
    }

    /** The one moment both halves go on from, on the game's clock (nanoseconds). */
    long moment() {
        return worldOnly ? serverNanos : clientNanos;
    }

    /** Server thread, end of a tick: copies the world's half, and keeps track of every change to it from here on. */
    void copyWorld(MinecraftServer now) {
        long start = System.nanoTime();
        serverNanos = Util.getNanos();
        serverTickDelayNanos = WorldAccess.tickStartTimeNanos(now) - serverNanos;
        if (!reopened) madeAt = LocalDateTime.now();
        sky = FirstTicks.sky(now);
        // Not everyone may be back by then, and the files are still the ones from the first time.
        if (!reopened) places = Place.all(now);
        Set<UUID> here = new HashSet<>(), mayDoMore = new HashSet<>();
        for (ServerPlayer player : now.getPlayerList().getPlayers()) {
            here.add(player.getUUID());
            if (WorldAccess.isOperator(player)) mayDoMore.add(player.getUUID());
        }
        operators = mayDoMore;
        // Whoever came in while the world was being opened again still wasn't there back then.
        if (!reopened || people == null) people = here;
        WorldAccess.sendBlockUpdates(now);
        ServerState copy = ServerState.capture(now, this);
        server = copy;
        worldNanos = System.nanoTime() - start;
        Tidy.world(copy.takeCopies());
    }

    /** Server thread, after a rewind. */
    void tellOperators(MinecraftServer now) {
        for (ServerPlayer player : now.getPlayerList().getPlayers()) {
            if (WorldAccess.isOperator(player) != operators.contains(player.getUUID())) now.getPlayerList().sendPlayerPermissionLevel(player);
        }
    }

    public record Pending(PacketListener listener, Packet<?> packet) {
    }

    void release() {
        released = true;
        Party.forget(this);
        journals.clear();
        shared = null;
        server = null;
        client = null;
        toClient.clear();
        toServer.clear();
    }
}
