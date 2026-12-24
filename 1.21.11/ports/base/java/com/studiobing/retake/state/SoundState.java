package com.studiobing.retake.state;

import com.mojang.blaze3d.audio.Channel;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.copy.Copier;
import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;

/**
 * Every sound playing at the save, and how far into each one it was.
 *
 * <p>On a rewind every sound is stopped and the saved ones are started again from their saved spot, with the same
 * variant picked as before (a sound event with several recordings would otherwise pick a new one). While the game is
 * frozen they wait at that spot, and the moment it carries on they all start together.
 */
public final class SoundState {
    /** How many whole pieces of a sound were played (only long ones come in pieces), and how many samples since. */
    public record Spot(int pieces, int offset, boolean paused) {
    }

    /** Where each source of a rewind begins. Stays until it's let go, so a save made before that knows it too. */
    public static final Map<Channel, Spot> SEEKS = new ConcurrentHashMap<>();
    /** Sources that must wait to start (the game is mid-rewind). */
    private static final Map<Channel, ChannelAccess.ChannelHandle> HOLD = new ConcurrentHashMap<>();
    /** Held sources that were already asked to start. Whatever isn't in here yet will start by itself. */
    private static final Set<Channel> WAITING = ConcurrentHashMap.newKeySet();
    /** Set while the saved sounds are being started again, so they keep the variant they had. */
    public static volatile boolean replaying;
    /** How long a rewind waits for a sound that's still being read. */
    private static final long MAX_WAIT_NANOS = 1_500_000_000L;
    private static long heldSince;

    /** The spot is filled in by the sound thread a moment later. Waiting for it would hold up the frame. */
    record Playing(SoundInstance sound, ChannelAccess.ChannelHandle manager, CompletableFuture<@Nullable Spot> spot) {
    }

    final List<Playing> playing = new ArrayList<>();
    private final Map<SoundInstance, Copier.Node> copies = new IdentityHashMap<>();
    private final Object2FloatMap<SoundSource> volumes = new Object2FloatOpenHashMap<>();
    private Copier.@Nullable Node system;

    // ================================================================ saving

    /** Notes the spot of every sound, all in one go. Comes before anything else is copied, because sound doesn't stand still for it. */
    public static SoundState mark(Minecraft client) {
        SoundState s = new SoundState();
        SoundEngine system = Access.soundSystem(client.getSoundManager());
        if (!Access.started(system)) return s;
        // Behind a menu that pauses the game, sounds are paused too, and have to be again.
        boolean paused = client.isPaused();
        for (Map.Entry<SoundInstance, ChannelAccess.ChannelHandle> e : Access.sources(system).entrySet()) {
            s.playing.add(new Playing(e.getKey(), e.getValue(), new CompletableFuture<>()));
        }
        Access.soundExecutor(system).execute(() -> {
            for (Playing p : s.playing) {
                Channel src = Access.source(p.manager);
                Spot spot = src == null ? null : ((SourceDuck) src).retake$spot();
                p.spot.complete(spot != null && spot.paused && !paused ? new Spot(spot.pieces, spot.offset, false) : spot);
            }
        });
        return s;
    }

    /** Copies the sounds themselves and the sound engine's own bookkeeping: which ones tick, which are delayed, when each one ends. */
    void copy(Minecraft client, Copier.Capture capture) {
        SoundEngine sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds)) return;
        for (Playing p : playing) copies.put(p.sound, capture.root(p.sound));
        volumes.putAll(Access.volumes(sounds));
        system = capture.shallow(sounds, Access.soundCollections(sounds));
    }

    // ================================================================ rewinding

    /** Sounds being started again by a rewind, and where each one should begin. Read by the sound system mixin. */
    private static final Map<SoundInstance, Spot> WANTED = new IdentityHashMap<>();

    /** Stops everything and starts the saved sounds again, waiting at their saved spot. */
    void restore(Minecraft client, Copier.Restore restore) {
        SoundEngine sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds) || system == null) return;
        stopAll(sounds, volumes);
        List<Playing> over = new ArrayList<>();
        for (Playing p : playing) {
            restore.root(copies.get(p.sound));
            Spot spot = p.spot.getNow(null);
            if (spot == null || !start(sounds, p.sound, spot)) over.add(p);
        }
        // Put the engine's lists back exactly (playing a sound adds to them).
        restore.root(system);
        // A sound that ended right at the save isn't heard again, but the game still has to find out that it did. It
        // waits for that before it starts another song.
        for (Playing p : over) {
            if (!p.manager.isStopped()) continue;
            Access.sources(sounds).put(p.sound, p.manager);
            Access.soundEnds(sounds).putIfAbsent(p.sound, Access.soundTicks(sounds));
        }
    }

    /** Silence, with every kind of sound as loud as it was: music fades out in between. */
    static void stopAll(SoundEngine sounds, Map<SoundSource, Float> volumes) {
        sounds.stopAll();
        SEEKS.clear();
        HOLD.clear();
        WAITING.clear();
        heldSince = System.nanoTime();
        Access.volumes(sounds).putAll(volumes);
    }

    /** Gets a sound ready at its spot. Returns false if the game won't play it. */
    static boolean start(SoundEngine sounds, SoundInstance sound, Spot spot) {
        replaying = true;
        WANTED.put(sound, spot);
        try {
            return sounds.play(sound) != SoundEngine.PlayResult.NOT_STARTED;
        } finally {
            WANTED.clear();
            replaying = false;
        }
    }

    /**
     * The sound system just gave {@code sound} its source and hasn't asked it to load or play yet: this is the one
     * moment a start point can be set with no race against the sound thread.
     */
    public static void onSourceAssigned(SoundEngine system, SoundInstance sound) {
        if (!replaying) return;
        Spot spot = WANTED.get(sound);
        if (spot == null) return;
        ChannelAccess.ChannelHandle manager = Access.sources(system).get(sound);
        Channel src = manager == null ? null : Access.source(manager);
        if (src == null) return;
        SEEKS.put(src, spot);
        HOLD.put(src, manager);
    }

    /** Whether every sound is at its spot. If one can't get there, the game goes on without it after a while. */
    public static boolean ready() {
        return WAITING.containsAll(HOLD.keySet()) || System.nanoTime() - heldSince > MAX_WAIT_NANOS;
    }

    /** Called once the rewind is resumed: every held sound carries on, all in the same instant. */
    public static void release(Minecraft client) {
        Map<Channel, ChannelAccess.ChannelHandle> held = new IdentityHashMap<>(HOLD);
        HOLD.clear();
        if (held.isEmpty()) return;
        Access.soundExecutor(Access.soundSystem(client.getSoundManager())).execute(() -> {
            List<Integer> go = new ArrayList<>();
            for (Map.Entry<Channel, ChannelAccess.ChannelHandle> e : held.entrySet()) {
                Channel src = e.getKey();
                // One that isn't ready yet starts by itself, at its spot.
                if (!WAITING.remove(src)) continue;
                Spot spot = SEEKS.remove(src);
                if (Access.source(e.getValue()) != src) continue;
                int number = ((SourceDuck) src).retake$number();
                if (spot != null && spot.paused) waitPaused(number, spot);
                else go.add(number);
            }
            if (!go.isEmpty()) AL10.alSourcePlayv(go.stream().mapToInt(Integer::intValue).toArray());
        });
    }

    /** The game only lets sounds carry on that were paused, and only ones that play can be. So this one plays, unheard, for no time at all. */
    private static void waitPaused(int number, Spot spot) {
        float volume = AL10.alGetSourcef(number, AL10.AL_GAIN);
        AL10.alSourcef(number, AL10.AL_GAIN, 0);
        AL10.alSourcePlay(number);
        AL10.alSourcePause(number);
        AL10.alSourcei(number, AL11.AL_SAMPLE_OFFSET, spot.offset);
        AL10.alSourcef(number, AL10.AL_GAIN, volume);
    }

    /** Sound thread: whether a source asked to start has to wait for {@link #release}. */
    public static boolean holdBack(Channel src) {
        if (!HOLD.containsKey(src)) return false;
        WAITING.add(src);
        return true;
    }

    // ================================================================ slow motion

    /** The game gets slower or faster in {@code nanos}, and every sound that's playing has to do so along with it. */
    public static void changeSpeed(Minecraft client, long nanos) {
        SoundEngine sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds)) return;
        ChannelAccess channel = Access.channel(sounds);
        // Not on the sound thread, which would keep every other sound waiting until then.
        CompletableFuture.delayedExecutor(nanos, TimeUnit.NANOSECONDS, Runnable::run)
                .execute(() -> channel.executeOnChannels(all -> all.forEach(source -> ((SourceDuck) source).retake$changeSpeed())));
    }

    // ================================================================ reopening a world

    /**
     * Sounds the game started by itself while the world was still covered: the ones that go on and on, like a minecart's,
     * and anything from after the saved moment.
     */
    static final List<SoundInstance> early = new ArrayList<>();

    /** Whether a sound has to stay quiet because the world it's in is still being reopened. */
    public static boolean keepQuiet(SoundInstance sound) {
        if (replaying || !Curtain.up()) return false;
        if (sound instanceof TickableSoundInstance || Curtain.running()) early.add(sound);
        return true;
    }

    /** The world is about to be reopened. */
    public static void quiet() {
        early.clear();
    }

    /** The world is on screen again. */
    public static void uncover(Minecraft client) {
        release(client);
        for (SoundInstance sound : early) {
            if (sound instanceof TickableSoundInstance ticking) client.getSoundManager().queueTickingSound(ticking);
            else client.getSoundManager().play(sound);
        }
        early.clear();
    }
}
