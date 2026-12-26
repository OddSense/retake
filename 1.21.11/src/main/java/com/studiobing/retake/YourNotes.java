package com.studiobing.retake;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.studiobing.retake.state.Stance;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * What only your game knows about a save in a server's world: which screen was open, what was playing and what its clocks said. The
 * server keeps it with the save (see {@link Theirs}), and your game gets it back if the server was started again since. It's
 * what {@link StoredSaves} writes down by itself in a world of your own.
 */
final class YourNotes {
    private static final Gson GSON = new Gson();

    /** By the clock of this computer. It's how the cutter knows the save. */
    @Nullable String madeAt;
    @Nullable Double clock;
    @Nullable Long patternClock;
    @Nullable OpenScreen screen;
    @Nullable JsonElement sounds;
    @Nullable Stance stance;
    List<String> keys = List.of();

    /** Returns false if there's no picture yet, so it has to be asked again a little later. */
    static boolean tell(MinecraftClient client, Wire.Wanted wanted) {
        Save save = Follower.copy(wanted.number());
        if (save == null) return true;
        if (wanted.picture() && !save.picture.isDone()) return false;
        Util.getMainWorkerExecutor().execute(() -> {
            YourNotes notes = new YourNotes();
            notes.madeAt = save.madeAt.toString();
            notes.clock = save.clock;
            notes.patternClock = save.patternClock;
            notes.screen = save.openScreen;
            notes.sounds = save.sounds == null ? null : save.sounds.get();
            notes.stance = save.stance;
            notes.keys = save.heldKeys;
            // What someone was about to write is nobody else's business. The moderator is who the save is for.
            if (!wanted.picture() && notes.screen != null) {
                if (OpenScreen.CHAT.equals(notes.screen.kind)) notes.screen.text = "";
                notes.screen.lines = null;
            }
            List<Wire.Parcel> parcels = new ArrayList<>(Wire.Parcel.of(save.number, false, GSON.toJson(notes).getBytes(StandardCharsets.UTF_8)));
            byte[] picture = wanted.picture() ? Thumbnails.small(save.picture.getNow(new byte[0])) : new byte[0];
            if (picture.length > 0) parcels.addAll(Wire.Parcel.of(save.number, true, picture));
            client.execute(() -> {
                ClientPlayNetworkHandler handler = client.getNetworkHandler();
                if (handler != null) for (Wire.Parcel parcel : parcels) handler.sendPacket(new CustomPayloadC2SPacket(parcel));
            });
        });
        return true;
    }

    /** A save that's just like the one your game had back then, as far as that can be written down. */
    static Save read(int number, String said) {
        Save save = new Save(number);
        save.reopened = true;
        try {
            YourNotes notes = GSON.fromJson(said, YourNotes.class);
            if (notes == null) return save;
            if (notes.madeAt != null) save.madeAt = LocalDateTime.parse(notes.madeAt);
            save.clock = notes.clock;
            save.patternClock = notes.patternClock;
            save.openScreen = notes.screen;
            JsonElement sounds = notes.sounds;
            save.sounds = sounds == null ? null : () -> sounds;
            save.stance = notes.stance;
        } catch (JsonParseException | DateTimeException e) {
            Retake.LOG.warn("Couldn't read what this game knew about save {}", number, e);
        }
        return save;
    }
}
