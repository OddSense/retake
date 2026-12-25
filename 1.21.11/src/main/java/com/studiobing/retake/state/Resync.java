package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BossBarS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.network.packet.s2c.play.CloseScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.DifficultyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityAttributesS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExperienceBarUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.GameStateChangeS2CPacket;
import net.minecraft.network.packet.s2c.play.LightUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerAbilitiesS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerActionResponseS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.network.packet.s2c.play.RemoveEntityStatusEffectS2CPacket;
import net.minecraft.network.packet.s2c.play.ScoreboardObjectiveUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.TeamS2CPacket;
import net.minecraft.network.packet.s2c.play.UnloadChunkS2CPacket;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import net.minecraft.network.packet.s2c.play.WaypointS2CPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.Team;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.chunk.light.LightingProvider;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Catches up a friend whose game can't go back by itself: it's told everything that's different after a rewind, in the
 * game's own words. They see a jump, but from then on what's on their screen is what's really there.
 *
 * <p>Server thread.
 */
public final class Resync {
    /**
     * What their game shows, from right before the world is put back.
     *
     * @param changed chunks with blocks in them that will be others in a moment
     * @param away    tells their game to take away what the save may not have, like the bar of a boss
     */
    public record Known(RegistryKey<World> world, IntList entities, LongSet chunks, LongSet changed, List<Packet<?>> away,
                        boolean container, boolean dead) {
    }

    public static Known look(ServerPlayerEntity player, Save save) {
        ServerWorld world = player.getEntityWorld();
        MinecraftServer server = world.getServer();
        WorldJournal wj = save.journals.get(world);
        List<Packet<?>> away = new ArrayList<>();
        for (ServerBossBar bar : Access.bossBars(server)) {
            if (bar.getPlayers().contains(player)) away.add(BossBarS2CPacket.remove(bar.getUuid()));
        }
        for (StatusEffectInstance effect : player.getStatusEffects()) away.add(new RemoveEntityStatusEffectS2CPacket(player.getId(), effect.getEffectType()));
        for (UUID id : Access.onLocatorBar(player)) away.add(WaypointS2CPacket.untrack(id));
        for (Team team : server.getScoreboard().getTeams()) away.add(TeamS2CPacket.updateRemovedTeam(team));
        Set<ScoreboardObjective> objectives = new HashSet<>();
        for (ScoreboardDisplaySlot slot : ScoreboardDisplaySlot.values()) {
            ScoreboardObjective objective = server.getScoreboard().getObjectiveForSlot(slot);
            if (objective != null && objectives.add(objective)) away.add(new ScoreboardObjectiveUpdateS2CPacket(objective, ScoreboardObjectiveUpdateS2CPacket.REMOVE_MODE));
        }
        return new Known(world.getRegistryKey(), Access.shownTo(player), Access.chunksSent(player),
                wj == null ? LongSets.EMPTY_SET : new LongOpenHashSet(wj.sections.keySet()), away,
                player.currentScreenHandler != player.playerScreenHandler, player.isDead());
    }

    /** @param known null if there's no telling what their game shows. It starts from nothing then. */
    public static void tell(ServerPlayerEntity player, @Nullable Known known) {
        ServerWorld world = player.getEntityWorld();
        MinecraftServer server = world.getServer();
        PlayerManager manager = server.getPlayerManager();
        ServerPlayNetworkHandler handler = player.networkHandler;

        // Blocks they just placed or broke, which nobody will ever hear of.
        handler.sendPacket(new PlayerActionResponseS2CPacket(Integer.MAX_VALUE));
        if (known != null) {
            if (!known.entities.isEmpty()) handler.sendPacket(new EntitiesDestroyS2CPacket(known.entities));
            known.away.forEach(handler::sendPacket);
        }
        if (player.currentScreenHandler != player.playerScreenHandler) player.closeHandledScreen();
        else if (known == null || known.container) handler.sendPacket(new CloseScreenS2CPacket(0));

        boolean elsewhere = known == null || known.world != world.getRegistryKey();
        boolean respawn = elsewhere || known.dead && !player.isDead();
        if (known == null) {
            // Only going to another world makes their game forget this one.
            for (ServerWorld other : server.getWorlds()) {
                if (other == world) continue;
                handler.sendPacket(new PlayerRespawnS2CPacket(player.createCommonPlayerSpawnInfo(other), (byte) 0));
                break;
            }
        }
        if (respawn) handler.sendPacket(new PlayerRespawnS2CPacket(player.createCommonPlayerSpawnInfo(world), (byte) 0));
        Access.setAlive(handler, respawn, player.isDead());

        handler.sendPacket(PlayerListS2CPacket.entryFromPlayer(manager.getPlayerList()));
        handler.sendPacket(new DifficultyS2CPacket(world.getDifficulty(), world.getLevelProperties().isDifficultyLocked()));
        handler.sendPacket(new GameStateChangeS2CPacket(GameStateChangeS2CPacket.GAME_MODE_CHANGED, player.getGameMode().getIndex()));
        handler.sendPacket(new PlayerAbilitiesS2CPacket(player.getAbilities()));
        handler.requestTeleport(player.getX(), player.getY(), player.getZ(), player.getYaw(), player.getPitch());
        handler.syncWithPlayerPosition();
        manager.sendWorldInfo(player, world);
        handler.sendPacket(new GameStateChangeS2CPacket(world.isRaining() ? GameStateChangeS2CPacket.RAIN_STARTED : GameStateChangeS2CPacket.RAIN_STOPPED, 0));
        handler.sendPacket(new GameStateChangeS2CPacket(GameStateChangeS2CPacket.RAIN_GRADIENT_CHANGED, world.getRainGradient(1)));
        handler.sendPacket(new GameStateChangeS2CPacket(GameStateChangeS2CPacket.THUNDER_GRADIENT_CHANGED, world.getThunderGradient(1)));

        tellChunks(player, elsewhere ? LongSets.EMPTY_SET : known.chunks, known == null ? LongSets.EMPTY_SET : known.changed);

        handler.sendPacket(new EntityAttributesS2CPacket(player.getId(), player.getAttributes().getAttributesToSend()));
        handler.sendPacket(new EntityTrackerUpdateS2CPacket(player.getId(), Access.allData(player)));
        handler.sendPacket(new ExperienceBarUpdateS2CPacket(player.experienceProgress, player.totalExperience, player.experienceLevel));
        manager.sendStatusEffects(player);
        manager.sendCommandTree(player);
        Access.sendScoreboard(player);
        player.getRecipeBook().sendInitRecipesPacket(player);
        for (ServerBossBar bar : Access.bossBars(server)) {
            if (bar.isVisible() && bar.getPlayers().contains(player)) handler.sendPacket(BossBarS2CPacket.add(bar));
        }
        manager.sendPlayerStatus(player);
    }

    private static void tellChunks(ServerPlayerEntity player, LongSet known, LongSet changed) {
        ServerWorld world = player.getEntityWorld();
        ServerPlayNetworkHandler handler = player.networkHandler;
        ServerChunkLoadingManager manager = world.getChunkManager().chunkLoadingManager;
        LightingProvider light = world.getLightingProvider();
        LongSet waiting = Access.askForChunks(player);
        LongSet lit = new LongOpenHashSet();
        for (long key : known) {
            ChunkPos pos = new ChunkPos(key);
            WorldChunk chunk = manager.getPostProcessedChunk(key);
            if (!player.getChunkFilter().isWithinDistance(pos.x, pos.z) || chunk == null) {
                handler.sendPacket(new UnloadChunkS2CPacket(pos));
                continue;
            }
            waiting.remove(key);
            if (changed.contains(key)) {
                handler.sendPacket(new ChunkDataS2CPacket(chunk, light, null, null));
                continue;
            }
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                Packet<?> packet = be.toUpdatePacket();
                if (packet != null) handler.sendPacket(packet);
            }
            // A torch lights up the chunks next to it as well.
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (changed.contains(ChunkPos.toLong(pos.x + x, pos.z + z))) lit.add(key);
        }
        for (long key : lit) handler.sendPacket(new LightUpdateS2CPacket(new ChunkPos(key), light, null, null));
    }

    /** Everything stood still for a while, and what a friend's game did in the meantime doesn't count. */
    public static void steady(ServerPlayerEntity player) {
        ServerPlayNetworkHandler handler = player.networkHandler;
        handler.sendPacket(new PlayerActionResponseS2CPacket(Integer.MAX_VALUE));
        handler.requestTeleport(player.getX(), player.getY(), player.getZ(), player.getYaw(), player.getPitch());
        handler.syncWithPlayerPosition();
        handler.sendPacket(new PlayerAbilitiesS2CPacket(player.getAbilities()));
        handler.sendPacket(new UpdateSelectedSlotS2CPacket(player.getInventory().getSelectedSlot()));
        player.currentScreenHandler.syncState();
    }

    /** Who's on their locator bar, for a game that was put back halfway. */
    public static void tellLocatorBar(ServerPlayerEntity player, Set<UUID> known) {
        Access.startLocatorBarOver(player, known);
    }

    private Resync() {
    }
}
