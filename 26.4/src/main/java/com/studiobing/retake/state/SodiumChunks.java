package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Method;

/**
 * Sodium keeps its own list of which chunks can be drawn, filled in as chunk messages arrive. A rewind puts chunks back
 * without any message, so Sodium has to be told, or it leaves a hole there. Done by name, so Sodium stays optional.
 */
final class SodiumChunks {
    /** Sodium's marks for "has blocks" and "has light". */
    private static final int BLOCKS_AND_LIGHT = 3;
    private static @Nullable Method tracker;
    private static @Nullable Method added;

    static {
        if (FabricLoader.getInstance().isModLoaded("sodium")) {
            try {
                String at = "net.caffeinemc.mods.sodium.client.render.chunk.map.";
                tracker = Class.forName(at + "ChunkTrackerHolder").getMethod("get", ClientLevel.class);
                added = Class.forName(at + "ChunkTracker").getMethod("onChunkStatusAdded", int.class, int.class, int.class);
            } catch (ReflectiveOperationException e) {
                Retake.LOG.warn("This Sodium version isn't known, so rewinds may leave chunks undrawn", e);
            }
        }
    }

    static void chunkIsBack(ClientLevel world, int x, int z) {
        if (tracker == null || added == null) return;
        try {
            added.invoke(tracker.invoke(null, world), x, z, BLOCKS_AND_LIGHT);
        } catch (ReflectiveOperationException e) {
            Retake.LOG.warn("Couldn't tell Sodium about a chunk", e);
        }
    }

    private SodiumChunks() {
    }
}
