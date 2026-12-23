package com.studiobing.retake.state;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

/**
 * Everyone who lives in a world. The game's usual list only has the entities of chunks in use. A chunk that's about to
 * be unloaded, or was only just brought back, still holds its entities, and the game refuses a second one with the
 * same id. So a save or a rewind that goes by the usual list misses them.
 */
public final class Residents {
    public static <T extends EntityAccess> List<T> all(PersistentEntitySectionManager<T> manager) {
        List<T> out = new ArrayList<>();
        for (long chunk : manager.sectionStorage.getAllChunksWithExistingSections()) {
            manager.sectionStorage.getExistingSectionsInChunk(chunk).forEach(section -> section.getEntities().forEach(out::add));
        }
        return out;
    }

    private Residents() {
    }
}
