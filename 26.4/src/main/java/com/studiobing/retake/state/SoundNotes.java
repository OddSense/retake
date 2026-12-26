package com.studiobing.retake.state;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.studiobing.retake.Retake;
import com.studiobing.retake.copy.Copier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.BeeAggressiveSoundInstance;
import net.minecraft.client.resources.sounds.BeeFlyingSoundInstance;
import net.minecraft.client.resources.sounds.BiomeAmbientSoundsHandler;
import net.minecraft.client.resources.sounds.ElytraOnPlayerSoundInstance;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.MinecartSoundInstance;
import net.minecraft.client.resources.sounds.RidingEntitySoundInstance;
import net.minecraft.client.resources.sounds.RidingMinecartSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SnifferSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.resources.sounds.UnderLiquidAmbientSoundInstance;
import net.minecraft.client.resources.sounds.UnderLiquidSubSound;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.sniffer.Sniffer;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * What was playing at a save, written down so it can go on after the world was closed. The game never saves sounds: a
 * reopened world is silent until something new happens in it.
 *
 * <p>These fields are what's in the save's notes.
 */
public final class SoundNotes {
    /** Loops that belong to something in the world, and that the game makes itself. */
    private static final String ELYTRA = "elytra", UNDERWATER = "underwater", UNDERWATER_EXTRA = "underwater extra",
            BIOME = "biome", MINECART = "minecart", IN_MINECART = "in minecart", RIDING = "riding", BEE = "bee",
            ANGRY_BEE = "angry bee", SNIFFER = "sniffer", ENTITY = "entity", PLAIN = "plain";

    List<Entry> playing = new ArrayList<>();
    /** How far music and the like had faded out, by kind of sound. */
    Map<String, Float> volumes = new HashMap<>();
    float musicVolume = 1;
    int nextSong;
    boolean songShown;
    boolean underwater;
    /** How close the next cave sound was. */
    float mood;

    static final class Entry {
        String kind;
        String event;
        String category;
        boolean linear;
        /** Its volume, pitch, spot in the world and so on, the way {@link Copier#numbers} gives them. */
        long[] numbers;
        /** Which recording of the event it was, if it was playing already. */
        @Nullable String file;
        float fileVolume, filePitch;
        boolean fileStreamed;
        int fileDistance;
        @Nullable String entity;
        /** The jukebox it came from. */
        int @Nullable [] jukebox;
        boolean music;
        /** Not playing yet: starts after this many ticks. */
        int wait;

        int pieces, offset;
        boolean paused, over;
        transient @Nullable CompletableFuture<SoundState.@Nullable Spot> spot;
    }

    // ================================================================ saving

    /** Render thread, at the save. */
    public static @Nullable SoundNotes of(Minecraft client, SoundState state) {
        SoundEngine sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds) || client.player == null) return null;
        SoundNotes notes = new SoundNotes();
        SoundInstance song = Access.song(client.getMusicManager());
        Map<BlockPos, SoundInstance> songs = Access.jukeboxSongs(client.level);
        for (SoundState.Playing p : state.playing) {
            Entry e = write(client, p.sound(), 0);
            if (e == null) continue;
            e.spot = p.spot();
            e.music = p.sound() == song;
            for (Map.Entry<BlockPos, SoundInstance> box : songs.entrySet()) {
                if (box.getValue() == p.sound()) e.jukebox = new int[]{box.getKey().getX(), box.getKey().getY(), box.getKey().getZ()};
            }
            notes.playing.add(e);
        }
        for (Map.Entry<SoundInstance, Integer> later : Access.soundsLater(sounds).entrySet()) {
            Entry e = write(client, later.getKey(), Math.max(1, later.getValue() - Access.soundTicks(sounds)));
            if (e != null) notes.playing.add(e);
        }
        Access.volumes(sounds).forEach((category, volume) -> notes.volumes.put(category.getName(), volume));
        notes.musicVolume = Access.musicVolume(client.getMusicManager());
        notes.nextSong = Access.nextSong(client.getMusicManager());
        notes.songShown = Access.songShown(client.getMusicManager());
        notes.underwater = client.player.isUnderWater();
        BiomeAmbientSoundsHandler biome = Access.biomeSounds(client.player);
        if (biome != null) notes.mood = biome.getMoodiness();
        return notes;
    }

    private static final Gson GSON = new Gson();

    /** For the save's notes. Off the render thread, and some frames after the save. */
    public JsonElement toJson() {
        return GSON.toJsonTree(finished());
    }

    /** What the notes say, or null if there's nothing in them. */
    public static @Nullable SoundNotes read(@Nullable JsonElement json) {
        try {
            return GSON.fromJson(json, SoundNotes.class);
        } catch (JsonParseException e) {
            Retake.LOG.warn("Couldn't read what was playing", e);
            return null;
        }
    }

    /** Fills in the spots, which the sound thread told us in the meantime. */
    private synchronized SoundNotes finished() {
        for (Iterator<Entry> it = playing.iterator(); it.hasNext(); ) {
            Entry e = it.next();
            if (e.spot == null) continue;
            SoundState.Spot spot = e.spot.getNow(null);
            e.spot = null;
            if (spot != null) {
                e.pieces = spot.pieces();
                e.offset = spot.offset();
                e.paused = spot.paused();
            } else if (e.music) {
                e.over = true;
            } else {
                it.remove();
            }
        }
        return this;
    }

    private static @Nullable Entry write(Minecraft client, SoundInstance sound, int wait) {
        String kind = kind(sound);
        Sound file = sound.getSound();
        // Which recording it's going to be is only picked once it starts.
        if (kind == null || file == null && wait == 0) return null;
        Entry e = new Entry();
        e.wait = wait;
        e.kind = kind;
        e.event = sound.getIdentifier().toString();
        e.category = sound.getSource().getName();
        e.linear = sound.getAttenuation() == SoundInstance.Attenuation.LINEAR;
        e.numbers = Copier.numbers(sound, layout(kind, sound));
        if (file != null) {
            e.file = file.getLocation().toString();
            // Dice of their own, so writing this down doesn't roll the ones of the sound.
            e.fileVolume = file.getVolume().sample(RandomSource.create(0));
            e.filePitch = file.getPitch().sample(RandomSource.create(0));
            e.fileStreamed = file.shouldStream();
            e.fileDistance = file.getAttenuationDistance();
        }
        Entity owner = PLAIN.equals(kind) ? null : Copier.firstOf(sound, Entity.class, client.player);
        e.entity = owner == null ? null : owner.getStringUUID();
        return e;
    }

    private static Class<?> layout(String kind, SoundInstance sound) {
        return PLAIN.equals(kind) ? AbstractSoundInstance.class : sound.getClass();
    }

    /** Null for something that can't be brought back, like a loop of another mod. */
    private static @Nullable String kind(SoundInstance sound) {
        return switch (sound) {
            case ElytraOnPlayerSoundInstance s -> ELYTRA;
            case UnderLiquidAmbientSoundInstance s -> UNDERWATER;
            case UnderLiquidSubSound s -> UNDERWATER_EXTRA;
            case BiomeAmbientSoundsHandler.LoopSoundInstance s -> BIOME;
            case MinecartSoundInstance s -> MINECART;
            case RidingMinecartSoundInstance s -> IN_MINECART;
            case RidingEntitySoundInstance s -> RIDING;
            case BeeFlyingSoundInstance s -> BEE;
            case BeeAggressiveSoundInstance s -> ANGRY_BEE;
            case SnifferSoundInstance s -> SNIFFER;
            case EntityBoundSoundInstance s -> ENTITY;
            case TickableSoundInstance s when s.isLooping() -> null;
            case AbstractSoundInstance s -> PLAIN;
            default -> null;
        };
    }

    // ================================================================ the world is open again

    /** Render thread, while the world is still covered. The sounds wait at their spot until it isn't. */
    public void play(Minecraft client) {
        SoundEngine sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds) || client.player == null) return;
        // The game has started some of the loops by itself, from the beginning. It has to stay the same ones, because it
        // still tells them when to stop.
        List<SoundInstance> made = new ArrayList<>(SoundState.early);
        made.addAll(Access.soundsNextTick(sounds));
        SoundState.early.clear();

        Map<SoundSource, Float> loud = new EnumMap<>(SoundSource.class);
        for (SoundSource c : SoundSource.values()) if (volumes.containsKey(c.getName())) loud.put(c, volumes.get(c.getName()));
        SoundState.stopAll(sounds, loud);

        // The game takes a player who's underwater for one who just dived in, splash and all.
        Access.setUnderwater(client.player, underwater);
        BiomeAmbientSoundsHandler biome = Access.biomeSounds(client.player);
        if (biome != null) Access.setMood(biome, mood);

        SoundInstance song = null;
        for (Entry e : playing) {
            try {
                SoundInstance sound = read(client, e, made);
                if (sound == null) continue;
                if (e.wait > 0) {
                    sounds.playDelayed(sound, e.wait);
                    continue;
                }
                if (e.music) song = sound;
                if (e.over || !SoundState.start(sounds, sound, new SoundState.Spot(e.pieces, e.offset, e.paused))) continue;
                if (e.jukebox != null) Access.jukeboxPlays(client.level, new BlockPos(e.jukebox[0], e.jukebox[1], e.jukebox[2]), sound);
            } catch (RuntimeException ex) {
                Retake.LOG.warn("Couldn't play {} again", e.event, ex);
            }
        }
        // One that's over is still handed to the game, which then sees that it's over and picks the next one.
        Access.setMusic(client.getMusicManager(), song, musicVolume, nextSong, songShown);
        // Every bee and minecart has a sound, even while it's quiet.
        for (SoundInstance s : made) {
            String kind = kind(s);
            if (BEE.equals(kind) || ANGRY_BEE.equals(kind) || MINECART.equals(kind)) SoundState.early.add(s);
        }
    }

    private static @Nullable SoundInstance read(Minecraft client, Entry e, List<SoundInstance> made) {
        Identifier id = Identifier.tryParse(e.event), file = e.file == null ? null : Identifier.tryParse(e.file);
        if (id == null || file == null && e.wait == 0 || e.numbers == null) return null;
        Entity owner = null;
        if (e.entity != null) {
            UUID uuid = UUID.fromString(e.entity);
            for (Entity there : client.level.entitiesForRendering()) if (there.getUUID().equals(uuid)) owner = there;
            if (owner == null) return null;
        }
        AbstractSoundInstance sound = null;
        for (SoundInstance s : made) {
            if (!e.kind.equals(kind(s)) || PLAIN.equals(e.kind) || !s.getIdentifier().equals(id)) continue;
            if (owner != null && Copier.firstOf(s, Entity.class, client.player) != owner) continue;
            sound = (AbstractSoundInstance) s;
        }
        if (sound != null) made.remove(sound);
        else sound = make(client, e, id, owner);
        if (sound == null || !Copier.setNumbers(sound, layout(e.kind, sound), e.numbers)) return null;
        // It stops if you've gotten on something else since, which the game keeps a count for.
        if (sound instanceof RidingEntitySoundInstance riding) Access.stillRiding(client.player, riding);
        if (file != null) Access.setSound(sound, new Sound(file, ConstantFloat.of(e.fileVolume), ConstantFloat.of(e.filePitch),
                1, Sound.Type.FILE, e.fileStreamed, false, e.fileDistance));
        return sound;
    }

    /** The numbers are filled in afterwards, so they don't matter here. */
    private static @Nullable AbstractSoundInstance make(Minecraft client, Entry e, Identifier id, @Nullable Entity owner) {
        LocalPlayer you = client.player;
        SoundEvent event = SoundEvent.createVariableRangeEvent(id);
        SoundSource category = SoundSource.MASTER;
        for (SoundSource c : SoundSource.values()) if (c.getName().equals(e.category)) category = c;
        return switch (e.kind) {
            case ELYTRA -> new ElytraOnPlayerSoundInstance(you);
            case UNDERWATER -> UnderLiquidAmbientSoundInstance.underwater(you);
            case UNDERWATER_EXTRA -> new UnderLiquidSubSound(you, event);
            case BIOME -> {
                BiomeAmbientSoundsHandler.LoopSoundInstance loop = new BiomeAmbientSoundsHandler.LoopSoundInstance(event);
                BiomeAmbientSoundsHandler player = Access.biomeSounds(you);
                if (player != null) BuiltInRegistries.SOUND_EVENT.get(id).ifPresent(key -> Access.biomeLoops(player).put(key, loop));
                yield loop;
            }
            case MINECART -> owner instanceof AbstractMinecart cart ? new MinecartSoundInstance(cart) : null;
            case IN_MINECART -> owner instanceof AbstractMinecart cart
                    ? new RidingMinecartSoundInstance(you, 0, cart, false, event, 0, 0, 0) : null;
            case RIDING -> owner == null ? null : new RidingEntitySoundInstance(you, 0, owner, false, event, category, 0, 0, 0);
            case BEE -> owner instanceof Bee bee ? new BeeFlyingSoundInstance(bee) : null;
            case ANGRY_BEE -> owner instanceof Bee bee ? new BeeAggressiveSoundInstance(bee) : null;
            case SNIFFER -> owner instanceof Sniffer sniffer ? new SnifferSoundInstance(sniffer) : null;
            case ENTITY -> new EntityBoundSoundInstance(event, category, 1, 1, owner == null ? you : owner, 0);
            case PLAIN -> new SimpleSoundInstance(id, category, 1, 1, SoundInstance.createUnseededRandom(), false, 0,
                    e.linear ? SoundInstance.Attenuation.LINEAR : SoundInstance.Attenuation.NONE, 0, 0, 0, false);
            default -> null;
        };
    }
}
