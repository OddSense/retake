package com.studiobing.retake;

import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.SharedStates;
import com.studiobing.retake.state.SoundNotes;
import com.studiobing.retake.state.WorldJournal;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;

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
    public Set<net.minecraft.client.KeyMapping> heldKeys = Set.of();

    /** The name it was given, or null while it's just "Save 3". */
    public volatile @Nullable String name;
    /** Made by itself when the world was opened (see {@link InitialJoin}). */
    volatile boolean initial;

    public String title() {
        if (name != null) return name;
        return (initial ? Component.translatable("retake.saves.initial") : Component.translatable("retake.saves.label", number)).getString();
    }

    /** Where this save is kept in the world's folder, once it's fully written. */
    public volatile @Nullable Path stored;
    /** The screen that was open, for when the world was closed since. */
    volatile @Nullable OpenScreen openScreen;
    /** What was playing, for the same reason. */
    volatile @Nullable SoundNotes sounds;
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

    void comesAfter(@Nullable Save save) {
        before = save;
    }

    /** The one before it that's still there. */
    @Nullable Save before() {
        while (before != null && before.released) before = before.before;
        return before;
    }

    /** For the log. */
    @Override
    public String toString() {
        return quiet ? "a quiet save" : "save " + number;
    }

    /** Whether there's any way back to it: the running game's own copy, or the one in the world's folder. */
    public boolean canRewind() {
        return complete() || stored != null;
    }

    /** Whether the running game still has its own copy, for a seamless rewind. */
    public boolean complete() {
        return server != null && client != null && toServerDone;
    }

    public record Pending(PacketListener listener, Packet<?> packet) {
    }

    void release() {
        released = true;
        Party.forget(this);
        if (thumbnail != null) {
            thumbnail.close();
            thumbnail = null;
        }
        journals.clear();
        shared = null;
        server = null;
        client = null;
        toClient.clear();
        toServer.clear();
    }
}
