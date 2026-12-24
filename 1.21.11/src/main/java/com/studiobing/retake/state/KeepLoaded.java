package com.studiobing.retake.state;

import com.studiobing.retake.Saves;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * A second after you die, the game takes you out of the world and starts to unload everything around you. A rewind from
 * the death screen had to load all of it again, and then your game got every chunk sent anew, which slowed down each
 * later rewind to that save too.
 *
 * <p>So while you're dead, the chunks around you stay loaded. Only loaded: the game decides separately where things move
 * and grow, and that ends when it always does.
 */
public final class KeepLoaded {
    /** Loads, but doesn't bring to life. Never written to the world's files. */
    private static final ChunkTicketType KEPT = new ChunkTicketType(ChunkTicketType.NO_EXPIRATION, ChunkTicketType.FOR_LOADING);
    /** After a rewind the game takes a few ticks to load everything for you again by itself. */
    private static final int TICKS_AFTER = 100;

    private static @Nullable MinecraftServer of;
    private static final Map<ServerWorld, Long2IntMap> kept = new IdentityHashMap<>();
    private static final Set<ServerPlayerEntity> dead = Collections.newSetFromMap(new IdentityHashMap<>());
    private static int alive;

    /** Server thread, end of every tick. */
    public static void tick(MinecraftServer server) {
        if (of != server) {
            of = server;
            kept.clear();
            dead.clear();
        }
        if (Saves.active.isEmpty() && kept.isEmpty()) return;
        dead.removeIf(player -> !player.isDead() || !server.getPlayerManager().getPlayerList().contains(player));
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (player.isDead() && !player.isRemoved() && dead.add(player)) keep(player.getEntityWorld());
        }
        if (!dead.isEmpty()) {
            alive = 0;
        } else if (!kept.isEmpty() && ++alive > TICKS_AFTER) {
            kept.forEach((world, chunks) -> chunks.long2IntEntrySet().forEach(e -> Access.letGo(world, e.getLongKey(), KEPT, e.getIntValue())));
            kept.clear();
        }
    }

    private static void keep(ServerWorld world) {
        Long2IntMap chunks = kept.computeIfAbsent(world, w -> new Long2IntOpenHashMap());
        Access.loadedForPlayers(world).long2IntEntrySet().forEach(e -> {
            Access.keep(world, e.getLongKey(), KEPT, e.getIntValue());
            chunks.put(e.getLongKey(), e.getIntValue());
        });
    }

    private KeepLoaded() {
    }
}
