package com.studiobing.retake;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import net.minecraft.server.network.ServerPlayerEntity;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * What one player on a server had going on at a save, for when the server was restarted since. The world's files know nothing
 * about it. These fields are what's in the save's notes.
 */
final class Theirs {
    private static final Gson GSON = new Gson();

    /** The container they had open, and what was on their cursor. The server knows that much by itself. */
    @Nullable OpenScreen screen;
    /** The rest their game has to say (see {@link YourNotes}), and only their game reads it again. */
    @Nullable JsonObject game;
    /** It's asked once for each save. */
    private boolean heard;

    static Theirs of(ServerPlayerEntity player) {
        Theirs theirs = new Theirs();
        theirs.screen = OpenScreen.onServer(player);
        // Until their game says what it really is.
        if (theirs.screen.container != null) theirs.screen.kind = OpenScreen.CONTAINER;
        return theirs;
    }

    /** Returns whether it made any sense. */
    boolean hear(String said) {
        if (heard) return false;
        heard = true;
        try {
            JsonObject now = GSON.fromJson(said, JsonObject.class);
            if (now == null) return false;
            game = now;
            JsonElement open = now.get("screen");
            if (open == null || !open.isJsonObject()) {
                // It was just closing. What was in it is still nowhere else.
                if (screen != null) screen.kind = screen.container = null;
                if (screen != null && screen.items.isEmpty() && screen.held == null) screen = null;
            } else if (screen != null && open.getAsJsonObject().get("kind") instanceof JsonPrimitive kind) screen.kind = kind.getAsString();
            return true;
        } catch (JsonParseException e) {
            Retake.LOG.warn("Couldn't read what a game had to say about a save", e);
            return false;
        }
    }

    /** There are nine of them, and none has a long name. Whatever else a game says could be anything. */
    private static final int MOST_KEYS = 16, LONGEST_KEY = 64;

    /** The ones they held. */
    List<String> keys() {
        List<String> keys = new ArrayList<>();
        if (game != null && game.get("keys") instanceof JsonArray all) for (JsonElement key : all) {
            if (keys.size() < MOST_KEYS && key instanceof JsonPrimitive && key.getAsString().length() <= LONGEST_KEY) keys.add(key.getAsString());
        }
        return keys;
    }

    /** What their game gets to hear once the world is back at the save. Which chest it was, only the server knew. */
    String tell() {
        if (game == null) return "";
        JsonObject all = game.deepCopy();
        if (screen != null && screen.where != null && all.get("screen") instanceof JsonObject open) open.add("where", GSON.toJsonTree(screen.where));
        return all.toString();
    }
}
