package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.entity.EntityTrackingSection;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;

/**
 * Lithium keeps a list per world of which mobs are walking somewhere, and only tells those when a block changes. It keeps
 * the list up as mobs start and stop, which a rewind does behind its back, so the list is made again from the mobs
 * themselves. Done by name, so Lithium stays optional.
 */
final class LithiumLists {
    private static @Nullable Method data;
    private static @Nullable Method walking;
    private static @Nullable Method navigation;
    private static @Nullable Field pushable;

    static {
        if (FabricLoader.getInstance().isModLoaded("lithium")) {
            String at = "net.caffeinemc.mods.lithium.common.";
            try {
                data = Class.forName(at + "world.LithiumData").getMethod("lithium$getData");
                walking = data.getReturnType().getMethod("activeNavigations");
                Class<?> walker = Class.forName(at + "entity.NavigatingEntity");
                // Lithium's own settings can turn this part off, and then there's no list to keep right.
                if (walker.isAssignableFrom(MobEntity.class)) navigation = walker.getMethod("lithium$getRegisteredNavigation");
            } catch (ReflectiveOperationException e) {
                walking = null;
                Retake.LOG.warn("This Lithium version isn't known, so mobs may walk into changed blocks after a rewind", e);
            }
            for (Field f : EntityTrackingSection.class.getDeclaredFields()) {
                if (!f.getType().getName().equals(at + "util.collections.ReferenceMaskedList")) continue;
                f.setAccessible(true);
                pushable = f;
            }
        }
    }

    /** Runs on the server thread once every mob is back where it was. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void refresh(ServerWorld world) {
        try {
            if (walking != null && navigation != null) {
                Collection list = (Collection) walking.invoke(data.invoke(world));
                list.clear();
                for (MobEntity mob : world.loadedMobs) {
                    Object registered = navigation.invoke(mob);
                    if (registered != null && mob.getNavigation().getCurrentPath() != null) list.add(registered);
                }
            }
            if (pushable != null) {
                // Which mobs can be pushed around in a crowd. Lithium fills this in again by itself when it's missing.
                for (long chunk : world.entityManager.cache.getChunkPositions()) {
                    for (EntityTrackingSection<?> section : world.entityManager.cache.getTrackingSections(chunk).toList()) pushable.set(section, null);
                }
            }
        } catch (ReflectiveOperationException e) {
            Retake.LOG.warn("Couldn't tell Lithium about the mobs", e);
        }
    }

    private LithiumLists() {
    }
}
