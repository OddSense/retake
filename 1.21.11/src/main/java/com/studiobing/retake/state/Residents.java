package com.studiobing.retake.state;

import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.world.entity.EntityLike;

import java.util.ArrayList;
import java.util.List;

/**
 * Everyone who lives in a world. The game's usual list only has the entities of chunks in use. A chunk that's about to
 * be unloaded, or was only just brought back, still holds its entities, and the game refuses a second one with the
 * same id. So a save or a rewind that goes by the usual list misses them.
 */
public final class Residents {
    public static <T extends EntityLike> List<T> all(ServerEntityManager<T> manager) {
        List<T> out = new ArrayList<>();
        for (long chunk : manager.cache.getChunkPositions()) {
            manager.cache.getTrackingSections(chunk).forEach(section -> section.stream().forEach(out::add));
        }
        return out;
    }

    private Residents() {
    }
}
