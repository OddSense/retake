package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.chunk.WorldChunk;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Xaero's maps only look at a chunk again when a message about it arrives. A rewind changes chunks without any message, so a
 * block placed after the save would stay on the map. They keep a mark on every chunk they're done with, and taking that off
 * is all it needs. Done by name, so both of them stay optional.
 */
final class MapChunks {
    private static final List<Field> DONE = new ArrayList<>();

    static {
        for (String name : new String[]{"xaero_chunkClean", "xaero_wm_chunkClean"}) {
            try {
                Field f = WorldChunk.class.getDeclaredField(name);
                f.setAccessible(true);
                if (f.getType() == boolean.class) DONE.add(f);
            } catch (NoSuchFieldException e) {
                // That map isn't there.
            }
        }
    }

    /** With the ones around it, because height differences are shaded across the edge. */
    static void lookAgain(ClientWorld world, int x, int z) {
        if (DONE.isEmpty()) return;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                WorldChunk chunk = world.getChunkManager().getWorldChunk(x + dx, z + dz, false);
                if (chunk == null) continue;
                try {
                    for (Field f : DONE) f.setBoolean(chunk, false);
                } catch (IllegalAccessException e) {
                    Retake.LOG.warn("Couldn't tell a map about a chunk", e);
                }
            }
        }
    }

    private MapChunks() {
    }
}
