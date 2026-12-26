package com.studiobing.retake.state;

import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.entity.EntityTrackingSection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Who goes first. All mobs in a world roll the same dice, so if they take their turns in another order, every one of
 * them gets another one's roll. Something that was gone and is put back by a rewind would go last instead of where it was.
 */
final class Order {
    static void capture(ServerWorld world, WorldJournal wj) {
        world.entityList.forEach(e -> wj.turns.put(e.getUuid(), wj.turns.size()));
        for (Entity e : WorldAccess.allEntities(world)) wj.places.put(e.getUuid(), wj.places.size());
        world.blockEntityTickers.forEach(t -> {
            if (t.getPos() != null) wj.blockTurns.putIfAbsent(t.getPos().toImmutable(), wj.blockTurns.size());
        });
    }

    static void restore(ServerWorld world, WorldJournal wj) {
        List<Entity> turns = new ArrayList<>();
        world.entityList.forEach(turns::add);
        List<Entity> sorted = sorted(turns, wj.turns, Entity::getUuid);
        // Taken out and put back one by one the game's own way, because other mods keep their own lists next to these.
        if (sorted != null) {
            for (Entity e : sorted) {
                world.entityList.remove(e);
                world.entityList.add(e);
            }
        }
        for (long chunk : world.entityManager.cache.getChunkPositions()) {
            world.entityManager.cache.getTrackingSections(chunk).forEach(section -> restore(section, wj.places));
        }
        var tickers = sorted(new ArrayList<>(world.blockEntityTickers), wj.blockTurns, t -> t.getPos());
        if (tickers != null) {
            world.blockEntityTickers.clear();
            world.blockEntityTickers.addAll(tickers);
        }
    }

    private static void restore(EntityTrackingSection<Entity> section, Map<UUID, Integer> places) {
        List<Entity> sorted = sorted(section.stream().toList(), places, Entity::getUuid);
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
