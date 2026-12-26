package com.studiobing.retake.state;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntitySection;

/**
 * Who goes first. All mobs in a world roll the same dice, so if they take their turns in another order, every one of
 * them gets another one's roll. Something that was gone and is put back by a rewind would go last instead of where it was.
 */
final class Order {
    static void capture(ServerLevel world, WorldJournal wj) {
        world.entityTickList.forEach(e -> wj.turns.put(e.getUUID(), wj.turns.size()));
        for (Entity e : WorldAccess.allEntities(world)) wj.places.put(e.getUUID(), wj.places.size());
        world.blockEntityTickers.forEach(t -> {
            if (t.getPos() != null) wj.blockTurns.putIfAbsent(t.getPos().immutable(), wj.blockTurns.size());
        });
    }

    static void restore(ServerLevel world, WorldJournal wj) {
        List<Entity> turns = new ArrayList<>();
        world.entityTickList.forEach(turns::add);
        List<Entity> sorted = sorted(turns, wj.turns, Entity::getUUID);
        // Taken out and put back one by one the game's own way, because other mods keep their own lists next to these.
        if (sorted != null) {
            for (Entity e : sorted) {
                world.entityTickList.remove(e);
                world.entityTickList.add(e);
            }
        }
        for (long chunk : world.entityManager.sectionStorage.getAllChunksWithExistingSections()) {
            world.entityManager.sectionStorage.getExistingSectionsInChunk(chunk).forEach(section -> restore(section, wj.places));
        }
        var tickers = sorted(new ArrayList<>(world.blockEntityTickers), wj.blockTurns, t -> t.getPos());
        if (tickers != null) {
            world.blockEntityTickers.clear();
            world.blockEntityTickers.addAll(tickers);
        }
    }

    private static void restore(EntitySection<Entity> section, Map<UUID, Integer> places) {
        List<Entity> sorted = sorted(section.getEntities().toList(), places, Entity::getUUID);
        if (sorted == null) return;
        for (Entity e : sorted) {
            section.remove(e);
            section.add(e);
        }
    }

    /** Sorted the way it was, with everything new behind that in the order it has now. Null if it's in order already. */
    static <T, K> @Nullable List<T> sorted(List<T> now, Map<K, Integer> before, Function<T, K> key) {
        int last = -1;
        boolean inOrder = true;
        for (T t : now) {
            int at = before.getOrDefault(key.apply(t), Integer.MAX_VALUE);
            if (at < last) inOrder = false;
            last = at;
        }
        if (inOrder) return null;
        List<T> out = new ArrayList<>(now);
        out.sort(Comparator.comparingInt(t -> before.getOrDefault(key.apply(t), Integer.MAX_VALUE)));
        return out;
    }

    private Order() {
    }
}
