package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.EntityStatuses;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BossBarS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkDataS2CPacket;
import net.minecraft.network.packet.s2c.play.ChunkLoadDistanceS2CPacket;
import net.minecraft.network.packet.s2c.play.CloseScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.CooldownUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.DifficultyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityAttributesS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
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
import net.minecraft.network.packet.s2c.play.SimulationDistanceS2CPacket;
import net.minecraft.network.packet.s2c.play.StopSoundS2CPacket;
import net.minecraft.network.packet.s2c.play.TeamS2CPacket;
import net.minecraft.network.packet.s2c.play.UnloadChunkS2CPacket;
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
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.chunk.light.LightingProvider;
import net.minecraft.world.rule.GameRules;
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
        for (ServerBossBar bar : WorldAccess.bossBars(server)) {
            if (bar.getPlayers().contains(player)) away.add(BossBarS2CPacket.remove(bar.getUuid()));
        }
        for (Identifier group : WorldAccess.cooldowns(player).keySet()) away.add(new CooldownUpdateS2CPacket(group, 0));
        for (StatusEffectInstance effect : player.getStatusEffects()) away.add(new RemoveEntityStatusEffectS2CPacket(player.getId(), effect.getEffectType()));
        for (UUID id : WorldAccess.onLocatorBar(player)) away.add(WaypointS2CPacket.untrack(id));
        for (Team team : server.getScoreboard().getTeams()) away.add(TeamS2CPacket.updateRemovedTeam(team));
        Set<ScoreboardObjective> objectives = new HashSet<>();
        for (ScoreboardDisplaySlot slot : ScoreboardDisplaySlot.values()) {
            ScoreboardObjective objective = server.getScoreboard().getObjectiveForSlot(slot);
            if (objective != null && objectives.add(objective)) away.add(new ScoreboardObjectiveUpdateS2CPacket(objective, ScoreboardObjectiveUpdateS2CPacket.REMOVE_MODE));
        }
        return new Known(world.getRegistryKey(), WorldAccess.shownTo(player), WorldAccess.chunksSent(player),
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
        // A record that's playing may never have been put in. Music isn't part of the world.
        for (SoundCategory category : SoundCategory.values()) {
            if (category != SoundCategory.MASTER && category != SoundCategory.MUSIC && category != SoundCategory.UI) handler.sendPacket(new StopSoundS2CPacket(null, category));
        }
        if (player.currentScreenHandler != player.playerScreenHandler) player.closeHandledScreen();
        // The death screen's button only works once, and they may have pressed it already. Closed while dead, a new one opens.
        else if (known == null || known.container || player.isDead()) handler.sendPacket(new CloseScreenS2CPacket(0));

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
        WorldAccess.setAlive(handler, respawn, player.isDead());
        if (known == null) {
            // It may have put these back to what they were at the save before it gave up.
            handler.sendPacket(new ChunkLoadDistanceS2CPacket(manager.getViewDistance()));
            handler.sendPacket(new SimulationDistanceS2CPacket(manager.getSimulationDistance()));
        }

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
        handler.sendPacket(new EntityTrackerUpdateS2CPacket(player.getId(), WorldAccess.allData(player)));
        handler.sendPacket(new ExperienceBarUpdateS2CPacket(player.experienceProgress, player.totalExperience, player.experienceLevel));
        manager.sendStatusEffects(player);
        WorldAccess.cooldowns(player).forEach((group, ticks) -> handler.sendPacket(new CooldownUpdateS2CPacket(group, ticks)));
        GameRules rules = world.getGameRules();
        handler.sendPacket(new GameStateChangeS2CPacket(GameStateChangeS2CPacket.IMMEDIATE_RESPAWN, rules.getValue(GameRules.DO_IMMEDIATE_RESPAWN) ? 1 : 0));
        handler.sendPacket(new GameStateChangeS2CPacket(GameStateChangeS2CPacket.LIMITED_CRAFTING_TOGGLED, rules.getValue(GameRules.LIMITED_CRAFTING) ? 1 : 0));
        handler.sendPacket(new EntityStatusS2CPacket(player, rules.getValue(GameRules.REDUCED_DEBUG_INFO) ? EntityStatuses.USE_REDUCED_DEBUG_INFO : EntityStatuses.USE_FULL_DEBUG_INFO));
        WorldAccess.startNotesOver(player);
        manager.sendCommandTree(player);
        WorldAccess.sendScoreboard(player);
        player.getRecipeBook().sendInitRecipesPacket(player);
        // Bars made with a command are for whoever is on their list, even if they weren't here back then.
        server.getBossBarManager().onPlayerConnect(player);
        for (ServerBossBar bar : WorldAccess.bossBars(server)) {
            if (bar.isVisible() && bar.getPlayers().contains(player)) handler.sendPacket(BossBarS2CPacket.add(bar));
        }
        manager.sendPlayerStatus(player);
    }

    private static void tellChunks(ServerPlayerEntity player, LongSet known, LongSet changed) {
        ServerWorld world = player.getEntityWorld();
        ServerPlayNetworkHandler handler = player.networkHandler;
        ServerChunkLoadingManager manager = world.getChunkManager().chunkLoadingManager;
        LightingProvider light = world.getLightingProvider();
        LongSet waiting = WorldAccess.askForChunks(player);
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

    /** Who's on their locator bar, for a game that was put back halfway. */
    public static void tellLocatorBar(ServerPlayerEntity player, Set<UUID> known) {
        WorldAccess.startLocatorBarOver(player, known);
    }

    private Resync() {
    }
}
