package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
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
    public record Known(ResourceKey<Level> world, IntList entities, LongSet chunks, LongSet changed, List<Packet<?>> away,
                        boolean container, boolean dead) {
    }

    public static Known look(ServerPlayer player, Save save) {
        ServerLevel world = player.level();
        MinecraftServer server = world.getServer();
        WorldJournal wj = save.journals.get(world);
        List<Packet<?>> away = new ArrayList<>();
        for (ServerBossEvent bar : WorldAccess.bossBars(server)) {
            if (bar.getPlayers().contains(player)) away.add(ClientboundBossEventPacket.createRemovePacket(bar.getId()));
        }
        for (Identifier group : WorldAccess.cooldowns(player).keySet()) away.add(new ClientboundCooldownPacket(group, 0));
        for (MobEffectInstance effect : player.getActiveEffects()) away.add(new ClientboundRemoveMobEffectPacket(player.getId(), effect.getEffect()));
        for (UUID id : WorldAccess.onLocatorBar(player)) away.add(ClientboundTrackedWaypointPacket.removeWaypoint(id));
        for (PlayerTeam team : server.getScoreboard().getPlayerTeams()) away.add(ClientboundSetPlayerTeamPacket.createRemovePacket(team));
        Set<Objective> objectives = new HashSet<>();
        for (DisplaySlot slot : DisplaySlot.values()) {
            Objective objective = server.getScoreboard().getDisplayObjective(slot);
            if (objective != null && objectives.add(objective)) away.add(new ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_REMOVE));
        }
        return new Known(world.dimension(), WorldAccess.shownTo(player), WorldAccess.chunksSent(player),
                wj == null ? LongSets.EMPTY_SET : new LongOpenHashSet(wj.sections.keySet()), away,
                player.containerMenu != player.inventoryMenu, player.isDeadOrDying());
    }

    /** @param known null if there's no telling what their game shows. It starts from nothing then. */
    public static void tell(ServerPlayer player, @Nullable Known known) {
        ServerLevel world = player.level();
        MinecraftServer server = world.getServer();
        PlayerList manager = server.getPlayerList();
        ServerGamePacketListenerImpl handler = player.connection;

        // Blocks they just placed or broke, which nobody will ever hear of.
        handler.send(new ClientboundBlockChangedAckPacket(Integer.MAX_VALUE));
        if (known != null) {
            if (!known.entities.isEmpty()) handler.send(new ClientboundRemoveEntitiesPacket(known.entities));
            known.away.forEach(handler::send);
        }
        // A record that's playing may never have been put in. Music isn't part of the world.
        for (SoundSource category : SoundSource.values()) {
            if (category != SoundSource.MASTER && category != SoundSource.MUSIC && category != SoundSource.UI) handler.send(new ClientboundStopSoundPacket(null, category));
        }
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        // The death screen's button only works once, and they may have pressed it already. Closed while dead, a new one opens.
        else if (known == null || known.container || player.isDeadOrDying()) handler.send(new ClientboundContainerClosePacket(0));

        boolean elsewhere = known == null || known.world != world.dimension();
        boolean respawn = elsewhere || known.dead && !player.isDeadOrDying();
        if (known == null) {
            // Only going to another world makes their game forget this one.
            for (ServerLevel other : server.getAllLevels()) {
                if (other == world) continue;
                handler.send(new ClientboundRespawnPacket(player.createCommonSpawnInfo(other), (byte) 0));
                break;
            }
        }
        if (respawn) handler.send(new ClientboundRespawnPacket(player.createCommonSpawnInfo(world), (byte) 0));
        WorldAccess.setAlive(handler, respawn, player.isDeadOrDying());
        if (known == null) {
            // It may have put these back to what they were at the save before it gave up.
            handler.send(new ClientboundSetChunkCacheRadiusPacket(manager.getViewDistance()));
            handler.send(new ClientboundSetSimulationDistancePacket(manager.getSimulationDistance()));
        }

        handler.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(manager.getPlayers()));
        handler.send(new ClientboundChangeDifficultyPacket(world.getDifficulty(), world.getLevelData().isDifficultyLocked()));
        handler.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.CHANGE_GAME_MODE, player.gameMode().getId()));
        handler.send(new ClientboundPlayerAbilitiesPacket(player.getAbilities()));
        handler.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
        handler.resetPosition();
        manager.sendLevelInfo(player, world);
        handler.send(new ClientboundGameEventPacket(world.isRaining() ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0));
        handler.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, world.getRainLevel(1)));
        handler.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, world.getThunderLevel(1)));

        tellChunks(player, elsewhere ? LongSets.EMPTY_SET : known.chunks, known == null ? LongSets.EMPTY_SET : known.changed);

        handler.send(new ClientboundUpdateAttributesPacket(player.getId(), player.getAttributes().getSyncableAttributes()));
        handler.send(new ClientboundSetEntityDataPacket(player.getId(), WorldAccess.allData(player)));
        handler.send(new ClientboundSetExperiencePacket(player.experienceProgress, player.totalExperience, player.experienceLevel));
        manager.sendActivePlayerEffects(player);
        WorldAccess.cooldowns(player).forEach((group, ticks) -> handler.send(new ClientboundCooldownPacket(group, ticks)));
        GameRules rules = world.getGameRules();
        handler.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.IMMEDIATE_RESPAWN, rules.get(GameRules.IMMEDIATE_RESPAWN) ? 1 : 0));
        handler.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.LIMITED_CRAFTING, rules.get(GameRules.LIMITED_CRAFTING) ? 1 : 0));
        handler.send(new ClientboundEntityEventPacket(player, rules.get(GameRules.REDUCED_DEBUG_INFO) ? EntityEvent.REDUCED_DEBUG_INFO : EntityEvent.FULL_DEBUG_INFO));
        WorldAccess.startNotesOver(player);
        manager.sendPlayerPermissionLevel(player);
        WorldAccess.sendScoreboard(player);
        player.getRecipeBook().sendInitialRecipeBook(player);
        // Bars made with a command are for whoever is on their list, even if they weren't here back then.
        server.getCustomBossEvents().onPlayerConnect(player);
        for (ServerBossEvent bar : WorldAccess.bossBars(server)) {
            if (bar.isVisible() && bar.getPlayers().contains(player)) handler.send(ClientboundBossEventPacket.createAddPacket(bar));
        }
        manager.sendAllPlayerInfo(player);
    }

    private static void tellChunks(ServerPlayer player, LongSet known, LongSet changed) {
        ServerLevel world = player.level();
        ServerGamePacketListenerImpl handler = player.connection;
        ChunkMap manager = world.getChunkSource().chunkMap;
        LevelLightEngine light = world.getLightEngine();
        LongSet waiting = WorldAccess.askForChunks(player);
        LongSet lit = new LongOpenHashSet();
        for (long key : known) {
            ChunkPos pos = ChunkPos.unpack(key);
            LevelChunk chunk = manager.getChunkToSend(key);
            if (!player.getChunkTrackingView().contains(pos.x(), pos.z()) || chunk == null) {
                handler.send(new ClientboundForgetLevelChunkPacket(pos));
                continue;
            }
            waiting.remove(key);
            if (changed.contains(key)) {
                handler.send(new ClientboundLevelChunkWithLightPacket(chunk, light, null, null));
                continue;
            }
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                Packet<?> packet = be.getUpdatePacket();
                if (packet != null) handler.send(packet);
            }
            // A torch lights up the chunks next to it as well.
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (changed.contains(ChunkPos.pack(pos.x() + x, pos.z() + z))) lit.add(key);
        }
        for (long key : lit) handler.send(new ClientboundLightUpdatePacket(ChunkPos.unpack(key), light, null, null));
    }

    /** Who's on their locator bar, for a game that was put back halfway. */
    public static void tellLocatorBar(ServerPlayer player, Set<UUID> known) {
        WorldAccess.startLocatorBarOver(player, known);
    }

    private Resync() {
    }
}
