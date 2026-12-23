package com.studiobing.retake.state;

import com.mojang.blaze3d.audio.Channel;
import com.studiobing.retake.Retake;
import com.studiobing.retake.copy.Copier;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;

/**
 * Every sound playing at the save, and how far into each one it was.
 *
 * <p>On a rewind every sound is stopped and the saved ones are started again from their saved spot, with the same
 * variant picked as before (a sound event with several recordings would otherwise pick a new one). While the game is
 * frozen they wait paused at that spot, so they carry on from it the moment the rewind is resumed.
 */
public final class SoundState {
    /** Where each newly started source should begin, read by the {@code Source} mixin on the sound thread. */
    public static final Map<Channel, Float> SEEKS = new ConcurrentHashMap<>();
    /** Sources that must wait to start (the game is mid-rewind). */
    private static final Map<Channel, ChannelAccess.ChannelHandle> HOLD = new ConcurrentHashMap<>();
    /** Held sources that were already asked to start. Whatever isn't in here yet will start by itself. */
    private static final Set<Channel> WAITING = ConcurrentHashMap.newKeySet();
    /** Set while the saved sounds are being started again, so they keep the variant they had. */
    public static volatile boolean replaying;

    /** The spot is filled in by the sound thread a moment later. Waiting for it would hold up the frame. */
    private record Playing(SoundInstance sound, CompletableFuture<Float> seconds) {
    }

    private final List<Playing> playing = new ArrayList<>();
    private final List<Copier.Node> roots = new ArrayList<>();

    static SoundState capture(Minecraft client, Copier.Capture capture) {
        SoundState s = new SoundState();
        SoundEngine system = Access.soundSystem(client.getSoundManager());
        if (!Access.started(system)) return s;

        Map<SoundInstance, ChannelAccess.ChannelHandle> sources = Access.sources(system);
        for (Map.Entry<SoundInstance, ChannelAccess.ChannelHandle> e : sources.entrySet()) {
            if (e.getValue().isStopped()) continue;
            CompletableFuture<Float> f = new CompletableFuture<>();
            e.getValue().execute(src -> f.complete(((SourceDuck) src).retake$seconds()));
            s.playing.add(new Playing(e.getKey(), f));
            s.roots.add(capture.root(e.getKey()));
        }
        // The sound engine's own bookkeeping: which sounds tick, which are delayed, when each one ends.
        s.roots.add(capture.shallow(system, Access.soundCollections(system)));
        return s;
    }

    /** Sounds being started again by a rewind, and where each one should begin. Read by the sound system mixin. */
    private static final Map<SoundInstance, Float> WANTED = new IdentityHashMap<>();

    /** Stops everything and starts the saved sounds again, paused at their saved spot. */
    void restore(Minecraft client, Copier.Restore restore) {
        SoundEngine system = Access.soundSystem(client.getSoundManager());
        if (!Access.started(system)) return;
        system.stopAll();
        SEEKS.clear();
        HOLD.clear();
        WAITING.clear();
        try {
            replaying = true;
            for (Playing p : playing) {
                for (Copier.Node n : roots) if (n.target == p.sound) restore.root(n);
                Float seconds = p.seconds.getNow(null);
                if (seconds == null) continue; // it ended right at the save
                WANTED.put(p.sound, seconds);
                system.play(p.sound);
            }
        } finally {
            replaying = false;
            WANTED.clear();
        }
        // Put the engine's lists back exactly (playing a sound adds to them).
        for (Copier.Node n : roots) restore.root(n);
    }

    /**
     * The sound system just gave {@code sound} its source and hasn't asked it to load or play yet: this is the one
     * moment a start point can be set with no race against the sound thread.
     */
    public static void onSourceAssigned(SoundEngine system, SoundInstance sound) {
        if (!replaying) return;
        Float seconds = WANTED.get(sound);
        if (seconds == null) return;
        ChannelAccess.ChannelHandle manager = Access.sources(system).get(sound);
        Channel src = manager == null ? null : Access.source(manager);
        if (src == null) return;
        SEEKS.put(src, seconds);
        HOLD.put(src, manager);
    }

    /** Called once the rewind is resumed: every held sound carries on. */
    public static void release(Minecraft client) {
        List<ChannelAccess.ChannelHandle> held = new ArrayList<>(HOLD.values());
        HOLD.clear();
        for (ChannelAccess.ChannelHandle manager : held) {
            manager.execute(src -> {
                if (WAITING.remove(src)) src.play();
            });
        }
        client.getSoundManager().resume();
    }

    /** Sound thread: whether a source asked to start has to wait for {@link #release}. */
    public static boolean holdBack(Channel src) {
        if (!HOLD.containsKey(src)) return false;
        WAITING.add(src);
        return true;
    }

    public static @Nullable Float takeSeek(Channel src) {
        return SEEKS.remove(src);
    }

    static void log(String what) {
        Retake.LOG.debug("Sound: {}", what);
    }
}
