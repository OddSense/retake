package com.studiobing.retake.state;

import com.google.gson.JsonParseException;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.studiobing.retake.Retake;
import com.studiobing.retake.copy.Copier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.sound.AbstractSoundInstance;
import net.minecraft.client.sound.AggressiveBeeSoundInstance;
import net.minecraft.client.sound.AmbientSoundLoops;
import net.minecraft.client.sound.BiomeEffectSoundPlayer;
import net.minecraft.client.sound.ElytraSoundInstance;
import net.minecraft.client.sound.EntityRidingSoundInstance;
import net.minecraft.client.sound.EntityTrackingSoundInstance;
import net.minecraft.client.sound.MinecartInsideSoundInstance;
import net.minecraft.client.sound.MovingMinecartSoundInstance;
import net.minecraft.client.sound.PassiveBeeSoundInstance;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SnifferDigSoundInstance;
import net.minecraft.client.sound.Sound;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.client.sound.TickableSoundInstance;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.BeeEntity;
import net.minecraft.entity.passive.SnifferEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.floatprovider.ConstantFloatProvider;
import net.minecraft.util.math.random.Random;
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
    public static @Nullable SoundNotes of(MinecraftClient client, SoundState state) {
        SoundSystem sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds) || client.player == null) return null;
        SoundNotes notes = new SoundNotes();
        SoundInstance song = Access.song(client.getMusicTracker());
        Map<BlockPos, SoundInstance> songs = Access.jukeboxSongs(client.world);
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
        notes.musicVolume = Access.musicVolume(client.getMusicTracker());
        notes.nextSong = Access.nextSong(client.getMusicTracker());
        notes.songShown = Access.songShown(client.getMusicTracker());
        notes.underwater = client.player.isSubmergedInWater();
        BiomeEffectSoundPlayer biome = Access.biomeSounds(client.player);
        if (biome != null) notes.mood = biome.getMoodPercentage();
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

    private static @Nullable Entry write(MinecraftClient client, SoundInstance sound, int wait) {
        String kind = kind(sound);
        Sound file = sound.getSound();
        // Which recording it's going to be is only picked once it starts.
        if (kind == null || file == null && wait == 0) return null;
        Entry e = new Entry();
        e.wait = wait;
        e.kind = kind;
        e.event = sound.getId().toString();
        e.category = sound.getCategory().getName();
        e.linear = sound.getAttenuationType() == SoundInstance.AttenuationType.LINEAR;
        e.numbers = Copier.numbers(sound, layout(kind, sound));
        if (file != null) {
            e.file = file.getIdentifier().toString();
            // Dice of their own, so writing this down doesn't roll the ones of the sound.
            e.fileVolume = file.getVolume().get(Random.create(0));
            e.filePitch = file.getPitch().get(Random.create(0));
            e.fileStreamed = file.isStreamed();
            e.fileDistance = file.getAttenuation();
        }
        Entity owner = PLAIN.equals(kind) ? null : Copier.firstOf(sound, Entity.class, client.player);
        e.entity = owner == null ? null : owner.getUuidAsString();
        return e;
    }

    private static Class<?> layout(String kind, SoundInstance sound) {
        return PLAIN.equals(kind) ? AbstractSoundInstance.class : sound.getClass();
    }

    /** Null for something that can't be brought back, like a loop of another mod. */
    private static @Nullable String kind(SoundInstance sound) {
        return switch (sound) {
            case ElytraSoundInstance s -> ELYTRA;
            case AmbientSoundLoops.Underwater s -> UNDERWATER;
            case AmbientSoundLoops.MusicLoop s -> UNDERWATER_EXTRA;
            case BiomeEffectSoundPlayer.MusicLoop s -> BIOME;
            case MovingMinecartSoundInstance s -> MINECART;
            case MinecartInsideSoundInstance s -> IN_MINECART;
            case EntityRidingSoundInstance s -> RIDING;
            case PassiveBeeSoundInstance s -> BEE;
            case AggressiveBeeSoundInstance s -> ANGRY_BEE;
            case SnifferDigSoundInstance s -> SNIFFER;
            case EntityTrackingSoundInstance s -> ENTITY;
            case TickableSoundInstance s when s.isRepeatable() -> null;
            case AbstractSoundInstance s -> PLAIN;
            default -> null;
        };
    }

    // ================================================================ the world is open again

    /** Render thread, while the world is still covered. The sounds wait at their spot until it isn't. */
    public void play(MinecraftClient client) {
        SoundSystem sounds = Access.soundSystem(client.getSoundManager());
        if (!Access.started(sounds) || client.player == null) return;
        // The game has started some of the loops by itself, from the beginning. It has to stay the same ones, because it
        // still tells them when to stop.
        List<SoundInstance> made = new ArrayList<>(SoundState.early);
        made.addAll(Access.soundsNextTick(sounds));
        SoundState.early.clear();

        Map<SoundCategory, Float> loud = new EnumMap<>(SoundCategory.class);
        for (SoundCategory c : SoundCategory.values()) if (volumes.containsKey(c.getName())) loud.put(c, volumes.get(c.getName()));
        SoundState.stopAll(sounds, loud);

        // The game takes a player who's underwater for one who just dived in, splash and all.
        Access.setUnderwater(client.player, underwater);
        BiomeEffectSoundPlayer biome = Access.biomeSounds(client.player);
        if (biome != null) Access.setMood(biome, mood);

        SoundInstance song = null;
        for (Entry e : playing) {
            try {
                SoundInstance sound = read(client, e, made);
                if (sound == null) continue;
                if (e.wait > 0) {
                    sounds.play(sound, e.wait);
                    continue;
                }
                if (e.music) song = sound;
                if (e.over || !SoundState.start(sounds, sound, new SoundState.Spot(e.pieces, e.offset, e.paused))) continue;
                if (e.jukebox != null) Access.jukeboxPlays(client.world, new BlockPos(e.jukebox[0], e.jukebox[1], e.jukebox[2]), sound);
            } catch (RuntimeException ex) {
                Retake.LOG.warn("Couldn't play {} again", e.event, ex);
            }
        }
        // One that's over is still handed to the game, which then sees that it's over and picks the next one.
        Access.setMusic(client.getMusicTracker(), song, musicVolume, nextSong, songShown);
        // Every bee and minecart has a sound, even while it's quiet.
        for (SoundInstance s : made) {
            String kind = kind(s);
            if (BEE.equals(kind) || ANGRY_BEE.equals(kind) || MINECART.equals(kind)) SoundState.early.add(s);
        }
    }

    private static @Nullable SoundInstance read(MinecraftClient client, Entry e, List<SoundInstance> made) {
        Identifier id = Identifier.tryParse(e.event), file = e.file == null ? null : Identifier.tryParse(e.file);
        if (id == null || file == null && e.wait == 0 || e.numbers == null) return null;
        Entity owner = null;
        if (e.entity != null) {
            UUID uuid = UUID.fromString(e.entity);
            for (Entity there : client.world.getEntities()) if (there.getUuid().equals(uuid)) owner = there;
            if (owner == null) return null;
        }
        AbstractSoundInstance sound = null;
        for (SoundInstance s : made) {
            if (!e.kind.equals(kind(s)) || PLAIN.equals(e.kind) || !s.getId().equals(id)) continue;
            if (owner != null && Copier.firstOf(s, Entity.class, client.player) != owner) continue;
            sound = (AbstractSoundInstance) s;
        }
        if (sound != null) made.remove(sound);
        else sound = make(client, e, id, owner);
        if (sound == null || !Copier.setNumbers(sound, layout(e.kind, sound), e.numbers)) return null;
        if (file != null) Access.setSound(sound, new Sound(file, ConstantFloatProvider.create(e.fileVolume), ConstantFloatProvider.create(e.filePitch),
                1, Sound.RegistrationType.FILE, e.fileStreamed, false, e.fileDistance));
        return sound;
    }

    /** The numbers are filled in afterwards, so they don't matter here. */
    private static @Nullable AbstractSoundInstance make(MinecraftClient client, Entry e, Identifier id, @Nullable Entity owner) {
        ClientPlayerEntity you = client.player;
        SoundEvent event = SoundEvent.of(id);
        SoundCategory category = SoundCategory.MASTER;
        for (SoundCategory c : SoundCategory.values()) if (c.getName().equals(e.category)) category = c;
        return switch (e.kind) {
            case ELYTRA -> new ElytraSoundInstance(you);
            case UNDERWATER -> new AmbientSoundLoops.Underwater(you);
            case UNDERWATER_EXTRA -> new AmbientSoundLoops.MusicLoop(you, event);
            case BIOME -> {
                BiomeEffectSoundPlayer.MusicLoop loop = new BiomeEffectSoundPlayer.MusicLoop(event);
                BiomeEffectSoundPlayer player = Access.biomeSounds(you);
                if (player != null) Registries.SOUND_EVENT.getEntry(id).ifPresent(key -> Access.biomeLoops(player).put(key, loop));
                yield loop;
            }
            case MINECART -> owner instanceof AbstractMinecartEntity cart ? new MovingMinecartSoundInstance(cart) : null;
            case IN_MINECART -> owner instanceof AbstractMinecartEntity cart
                    ? new MinecartInsideSoundInstance(you, cart, false, event, 0, 0, 0) : null;
            case RIDING -> owner == null ? null : new EntityRidingSoundInstance(you, owner, false, event, category, 0, 0, 0);
            case BEE -> owner instanceof BeeEntity bee ? new PassiveBeeSoundInstance(bee) : null;
            case ANGRY_BEE -> owner instanceof BeeEntity bee ? new AggressiveBeeSoundInstance(bee) : null;
            case SNIFFER -> owner instanceof SnifferEntity sniffer ? new SnifferDigSoundInstance(sniffer) : null;
            case ENTITY -> new EntityTrackingSoundInstance(event, category, 1, 1, owner == null ? you : owner, 0);
            case PLAIN -> new PositionedSoundInstance(id, category, 1, 1, SoundInstance.createRandom(), false, 0,
                    e.linear ? SoundInstance.AttenuationType.LINEAR : SoundInstance.AttenuationType.NONE, 0, 0, 0, false);
            default -> null;
        };
    }
}
