package com.studiobing.retake.state;

import com.studiobing.retake.Saves;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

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
    private static final Map<ServerPlayerEntity, Kept> kept = new IdentityHashMap<>();

    /** The chunks around someone who died. */
    private static final class Kept {
        final ServerWorld world;
        final Long2IntMap chunks = new Long2IntOpenHashMap();
        /** Ticks since they came back, or left. */
        int over;

        Kept(ServerWorld world) {
            this.world = world;
        }
    }

    /** Server thread, end of every tick. */
    public static void tick(MinecraftServer server) {
        if (of != server) {
            of = server;
            kept.clear();
        }
        if (Saves.active.isEmpty() && kept.isEmpty()) return;
        List<ServerPlayerEntity> here = server.getPlayerManager().getPlayerList();
        for (ServerPlayerEntity player : here) {
            if (!player.isDead() || player.isRemoved()) continue;
            Kept last = kept.get(player);
            if (last != null && last.over == 0) continue;
            kept.put(player, keep(player, server.getPlayerManager().getViewDistance() + 1));
            if (last != null) letGo(last);
        }
        if (kept.isEmpty()) return;
        List<Kept> over = new ArrayList<>();
        kept.entrySet().removeIf(e -> {
            if (e.getKey().isDead() && here.contains(e.getKey()) || ++e.getValue().over <= TICKS_AFTER) return false;
            return over.add(e.getValue());
        });
        over.forEach(KeepLoaded::letGo);
    }

    /** The worlds are gone, but the server isn't. */
    public static void forget() {
        of = null;
        kept.clear();
    }

    /** @param far how many chunks away the game loads anything for a player */
    private static Kept keep(ServerPlayerEntity player, int far) {
        Kept now = new Kept(player.getEntityWorld());
        ChunkPos middle = player.getChunkPos();
        WorldAccess.loadedForPlayers(now.world).long2IntEntrySet().forEach(e -> {
            if (middle.getChebyshevDistance(new ChunkPos(e.getLongKey())) > far) return;
            WorldAccess.keep(now.world, e.getLongKey(), KEPT, e.getIntValue());
            now.chunks.put(e.getLongKey(), e.getIntValue());
        });
        return now;
    }

    /** Two who died in the same place share what's kept there. */
    private static void letGo(Kept old) {
        old.chunks.long2IntEntrySet().forEach(e -> {
            for (Kept other : kept.values()) {
                if (other.world == old.world && other.chunks.getOrDefault(e.getLongKey(), -1) == e.getIntValue()) return;
            }
            WorldAccess.letGo(old.world, e.getLongKey(), KEPT, e.getIntValue());
        });
    }

    private KeepLoaded() {
    }
}
