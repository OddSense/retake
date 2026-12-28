package com.studiobing.retake.state;

import com.google.common.collect.ImmutableList;
import com.mojang.serialization.Dynamic;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.mixin.server.ChunkSender;
import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.bossevents.CustomBossEvents;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkMap.TrackedEntity;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.util.Util;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.worldupdate.UpgradeProgress;
import net.minecraft.world.Difficulty;
import net.minecraft.world.RandomSequences;
import net.minecraft.world.Stopwatch;
import net.minecraft.world.Stopwatches;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.UpdateInterval;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.gamerules.GameRuleMap;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.saveddata.WeatherData;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.WorldData;
import net.minecraft.world.level.timers.TimerQueue;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * Small doors into private fields of the world's half of the game, opened by the access widener ({@code retake.accesswidener}).
 * Nothing in here knows about screens, because a server has no such thing. Your game's half is in {@link Access}.
 */
public class WorldAccess {
    // ================================================================ server

    public static int serverTicks(MinecraftServer server) {
        return server.tickCount;
    }

    public static void setServerTicks(MinecraftServer server, int ticks) {
        server.tickCount = ticks;
    }

    public static int ticksUntilAutosave(MinecraftServer server) {
        return server.ticksUntilAutosave;
    }

    public static void setTicksUntilAutosave(MinecraftServer server, int ticks) {
        server.ticksUntilAutosave = ticks;
    }

    public static long tickStartTimeNanos(MinecraftServer server) {
        return server.nextTickTimeNanos;
    }

    public static void setTickStartTimeNanos(MinecraftServer server, long nanos) {
        server.nextTickTimeNanos = nanos;
    }

    /** The number the next new entity gets. Shared by all dimensions, so it's saved once. */
    public static int nextEntityId() {
        return ServerLevel.ENTITY_COUNTER.get();
    }

    public static void setNextEntityId(int id) {
        ServerLevel.ENTITY_COUNTER.set(id);
    }

    public static Collection<ChunkHolder> chunkHolders(ChunkMap manager) {
        return new ArrayList<>(manager.updatingChunkMap.values());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Map<Integer, Object> trackers(ChunkMap manager) {
        return (Map) manager.entityMap;
    }

    /** Parts of a world that are bookkeeping for the live game (which entities are loaded, who is listening). */
    public static Set<Object> worldSkips(Level world) {
        Set<Object> skip = Collections.newSetFromMap(new IdentityHashMap<>());
        skip.add(world.blockEntityTickers);
        skip.add(world.pendingBlockEntityTickers);
        if (world instanceof ServerLevel sw) {
            skip.add(sw.players);
            skip.add(sw.entityTickList);
            skip.add(sw.entityManager);
            skip.add(sw.navigatingMobs);
            skip.add(sw.dragonParts);
            skip.add(sw.debugSynchronizers);
            skip.add(sw.waypointManager);
            skip.add(sw.gameEventDispatcher);
            skip.add(sw.structureCheck);
        }
        skip.remove(null);
        return skip;
    }

    /** Loaded saved data, except which chunks are loaded (the live game's business) and the world's settings (they never change). */
    public static List<SavedData> persistentStates(SavedDataStorage storage) {
        List<SavedData> out = new ArrayList<>();
        for (Optional<SavedData> o : storage.cache.values()) {
            if (o.isPresent() && !(o.get() instanceof TicketStorage) && !(o.get() instanceof WorldGenSettings)) out.add(o.get());
        }
        return out;
    }

    /**
     * Does this as if it were one of the server's own tasks. In your game a rewind is one, but on a server it comes between
     * two ticks, and there the server leaves its queue alone once a tick's time is over. Whatever waits for something in
     * the queue would wait for nothing.
     */
    private static void asTask(MinecraftServer server, Runnable what) {
        server.managedBlock(() -> {
            what.run();
            return true;
        });
    }

    /**
     * Waits (pumping the server's own work queue) until the entities of every listed chunk have been read. Also waits
     * a moment for the chunks to be in use again. Entities put into one that isn't yet would show up on screen a bit later.
     */
    public static void waitForEntities(ServerLevel world, LongSet chunks) {
        asTask(world.getServer(), () -> untilEntitiesAreRead(world, chunks));
    }

    private static void untilEntitiesAreRead(ServerLevel world, LongSet chunks) {
        long start = System.nanoTime();
        long deadline = start + 5_000_000_000L;
        long inUseDeadline = start + 100_000_000L;
        while (System.nanoTime() < deadline) {
            while (world.getServer().pollTask()) { }
            world.entityManager.processPendingLoads();
            boolean all = true;
            for (long key : chunks) {
                if (!world.entityManager.areEntitiesLoaded(key) || System.nanoTime() < inUseDeadline
                        && world.entityManager.chunkVisibility.get(key) == Visibility.HIDDEN) {
                    all = false;
                    break;
                }
            }
            if (all) return;
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Going back a long way, chunks around you have to come to life again. The game does that over the next ticks, and
     * their mobs would miss those turns. Waits a moment for it instead.
     */
    public static void waitForTicking(ServerLevel world, LongSet chunks) {
        asTask(world.getServer(), () -> untilTicking(world, chunks));
    }

    private static void untilTicking(ServerLevel world, LongSet chunks) {
        long deadline = System.nanoTime() + 150_000_000L;
        while (System.nanoTime() < deadline) {
            boolean all = true;
            for (long key : chunks) {
                if (!world.entityManager.canPositionTick(ChunkPos.unpack(key))) {
                    all = false;
                    break;
                }
            }
            if (all) return;
            if (world.getServer().pollTask()) continue;
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public static boolean isManagerOf(PersistentEntitySectionManager<?> manager, Level world) {
        return world instanceof ServerLevel sw && sw.entityManager == manager;
    }

    public static List<Entity> allEntities(ServerLevel world) {
        return Residents.all(world.entityManager);
    }

    /** Whether the entity's chunk is in use, rather than about to be unloaded. */
    public static boolean isInUse(ServerLevel world, Entity e) {
        return world.entityManager.visibleEntityStorage.getEntity(e.getId()) == e;
    }

    public static boolean isInWorld(ServerLevel world, Entity e) {
        return !e.isRemoved() && world.getEntity(e.getUUID()) == e;
    }

    /** Replaces an entity's tracker with a new one that no player has been shown yet. */
    public static @Nullable Object freshTracker(ServerLevel world, Entity e) {
        world.getChunkSource().removeEntity(e);
        world.getChunkSource().addEntity(e);
        ChunkMap.TrackedEntity tracker = world.getChunkSource().chunkMap.entityMap.get(e.getId());
        if (tracker != null) for (ServerPlayer p : world.players()) tracker.removePlayer(p);
        return tracker;
    }

    public static void showTo(Object tracker, List<ServerPlayer> players) {
        ((ChunkMap.TrackedEntity) tracker).updatePlayers(players);
    }

    public static void updateSection(Entity e) {
        e.levelCallback.onMove();
    }

    /** Wardens and allays are signed up in the chunk they're in to hear what happens there. The chunk doesn't go back, so they have to. */
    static void deafen(Entity e) {
        e.updateDynamicGameEventListener(DynamicGameEventListener::remove);
    }

    static void hearAgain(Entity e) {
        e.updateDynamicGameEventListener((ears, world) -> {
            ears.lastSection = null;
            ears.move(world);
        });
    }

    /** Whatever changed late in this tick would only be sent in the next one. The players' games are about to be copied, and have to know. */
    public static void sendBlockUpdates(MinecraftServer server) {
        for (ServerLevel world : server.getAllLevels()) world.getChunkSource().broadcastChangedChunks(Profiler.get());
    }

    public static void addEntity(ServerLevel world, Entity e) {
        if (e.isRemoved()) e.unsetRemoved();
        world.addWithUUID(e);
    }

    /** Puts {@code then} in the place of {@code now}, who is the same player after a respawn. Neither is in a world. */
    public static void replacePlayer(MinecraftServer server, ServerPlayer now, ServerPlayer then) {
        PlayerList manager = server.getPlayerList();
        manager.players.set(manager.players.indexOf(now), then);
        manager.playersByUUID.put(then.getUUID(), then);
        // Leaving and coming back makes new ones of these too.
        manager.stats.put(then.getUUID(), then.getStats());
        manager.advancements.put(then.getUUID(), then.getAdvancements());
        if (now.getAdvancements() != then.getAdvancements()) now.getAdvancements().clearTriggers();
        then.getAdvancements().setPlayer(then);
        then.updateOptions(now.clientInformation());
        then.setChatSession(now.getChatSession());
        then.connection = now.connection;
        then.connection.player = then;
    }

    // ---- friends in the world

    /** The chunks this player's game has, out of the ones it's supposed to. */
    static LongSet chunksSent(ServerPlayer player) {
        LongSet sent = new LongOpenHashSet();
        ChunkMap manager = player.level().getChunkSource().chunkMap;
        player.getChunkTrackingView().forEach(pos -> {
            long key = pos.pack();
            if (!player.connection.chunkSender.isPending(key) && manager.getChunkToSend(key) != null) sent.add(key);
        });
        return sent;
    }

    /** Has the chunks around a player sent to them, all over again. Returns the ones that aren't yet. */
    static LongSet askForChunks(ServerPlayer player) {
        LongSet waiting = player.connection.chunkSender.pendingChunks;
        waiting.clear();
        player.setChunkTrackingView(ChunkTrackingView.EMPTY);
        sendChunks(player);
        return waiting;
    }

    /** Sends a player the chunks they should see by now but don't have, and takes the others away. */
    private static void sendChunks(ServerPlayer player) {
        ChunkMap manager = player.level().getChunkSource().chunkMap;
        ChunkTrackingView before = player.getChunkTrackingView();
        ((ChunkSender) manager).retake$sendWatchPackets(player);
        if (player.getChunkTrackingView() != before) return;
        // Another mod (VMP) looks after this in a way of its own, and knows where the player is, but not what they're missing.
        ChunkPos middle = player.chunkPosition();
        ChunkTrackingView now = ChunkTrackingView.of(middle, manager.getPlayerViewDistance(player));
        if (now.equals(before)) return;
        ServerGamePacketListenerImpl handler = player.connection;
        if (!(before instanceof ChunkTrackingView.Positioned seen && seen.center().equals(middle))) handler.send(new ClientboundSetChunkCacheCenterPacket(middle.x(), middle.z()));
        ChunkTrackingView.difference(before, now, pos -> {
            LevelChunk chunk = manager.getChunkToSend(pos.pack());
            if (chunk != null) handler.chunkSender.markChunkPendingToSend(chunk);
        }, pos -> handler.chunkSender.dropChunk(player, pos));
        player.setChunkTrackingView(now);
    }

    /** Everything a player's game shows, by number. */
    static IntList shownTo(ServerPlayer player) {
        IntList numbers = new IntArrayList();
        for (ChunkMap.TrackedEntity tracker : player.level().getChunkSource().chunkMap.entityMap.values()) {
            if (tracker.seenBy.contains(player.connection)) numbers.add(tracker.entity.getId());
        }
        return numbers;
    }

    static void forgetListeners(Object tracker, Predicate<Object> which) {
        ChunkMap.TrackedEntity t = (ChunkMap.TrackedEntity) tracker;
        for (ServerPlayerConnection listener : List.copyOf(t.seenBy)) {
            if (!which.test(listener)) continue;
            t.seenBy.remove(listener);
            t.serverEntity.removePairing(listener.getPlayer());
        }
    }

    /** Takes a player off the list of everything that tells their game about itself. */
    public static void lookAway(ServerPlayer player) {
        for (ServerLevel world : player.level().getServer().getAllLevels()) {
            for (Object tracker : trackers(world.getChunkSource().chunkMap).values()) forgetListeners(tracker, listener -> listener == player.connection);
        }
    }

    /** Shows a player everything around them, and whose eyes they look through. */
    public static void lookAround(ServerPlayer player) {
        // Dead for a while, so not in the world. They're shown everything once they respawn.
        if (player.isRemoved()) return;
        ServerLevel world = player.level();
        for (ChunkMap.TrackedEntity tracker : world.getChunkSource().chunkMap.entityMap.values()) {
            tracker.updatePlayer(player);
        }
        player.connection.send(new ClientboundSetCameraPacket(player.getCamera()));
    }

    /** A new tracker for a player, that nobody has been shown yet. */
    static @Nullable Object freshPlayerTracker(ServerLevel world, ServerPlayer player) {
        ChunkMap manager = world.getChunkSource().chunkMap;
        ChunkMap.TrackedEntity old = manager.entityMap.get(player.getId());
        if (old != null) old.broadcastRemoved();
        EntityType<?> type = player.getType();
        ChunkMap.TrackedEntity tracker = manager.new TrackedEntity(player, type.clientTrackingRange() * 16,
                type.hasUpdateInterval() ? UpdateInterval.periodic(type.updateInterval()) : UpdateInterval.NEVER, type.trackDeltas());
        manager.entityMap.put(player.getId(), tracker);
        return tracker;
    }

    /** What leaves the world together with a player: what they're riding if nobody else is, and the ender pearls they threw. */
    static List<Entity> comesAlong(ServerPlayer player) {
        List<Entity> all = new ArrayList<>();
        for (Entity pearl : player.getEnderPearls()) if (!pearl.isRemoved()) all.add(pearl);
        Entity mount = player.getRootVehicle();
        if (mount != player && mount.hasExactlyOnePlayerPassenger()) mount.getPassengersAndSelf().filter(e -> !(e instanceof Player)).forEach(all::add);
        return all;
    }

    /** Whoever is coming in right now. Where they'll be has been looked up already, or is about to be. */
    static Set<UUID> joining(MinecraftServer server) {
        Set<UUID> all = new HashSet<>();
        for (Connection connection : List.copyOf(server.getConnection().getConnections())) {
            if (connection.getPacketListener() instanceof ServerConfigurationPacketListenerImpl handler) all.add(handler.getOwner().id());
        }
        return all;
    }

    /** Moves someone who just came in, together with what they came in on. */
    static void bringTo(ServerPlayer player, ServerLevel world, Vec3 pos, float yaw, float pitch) {
        Entity mount = player.getRootVehicle();
        if (mount == player) player.teleport(new TeleportTransition(world, pos, Vec3.ZERO, yaw, pitch, TeleportTransition.DO_NOTHING));
        else mount.teleport(new TeleportTransition(world, mount.position(), mount.getDeltaMovement(), mount.getYRot(), mount.getXRot(), TeleportTransition.DO_NOTHING));
    }

    /** Sends a player the chunks that are missing if they can see further now than their game went back to, or takes some away. */
    static void seeAsFarAsNow(ServerPlayer player) {
        ChunkMap manager = player.level().getChunkSource().chunkMap;
        if (player.getChunkTrackingView() instanceof ChunkTrackingView.Positioned seen && seen.viewDistance() != manager.getPlayerViewDistance(player)) sendChunks(player);
    }

    /** Has the game tell a player everything they've achieved again, and every map they look at. */
    static void startNotesOver(ServerPlayer player) {
        PlayerAdvancements notes = player.getAdvancements();
        notes.visible.clear();
        for (AdvancementNode root : notes.tree.roots()) notes.rootsToUpdate.add(root);
        notes.isFirstPacket = true;
        List<SavedDataStorage> storages = new ArrayList<>(List.of(player.level().getServer().getDataStorage()));
        for (ServerLevel world : player.level().getServer().getAllLevels()) storages.add(world.getDataStorage());
        for (SavedDataStorage storage : storages) {
            for (SavedData state : persistentStates(storage)) {
                if (!(state instanceof MapItemSavedData map)) continue;
                map.carriedBy.removeIf(tracker -> tracker.player == player);
                map.carriedByPlayers.values().removeIf(tracker -> tracker.player == player);
            }
        }
    }

    /** What a player can't use again yet, and for how many ticks. */
    static Map<Identifier, Integer> cooldowns(ServerPlayer player) {
        Map<Identifier, Integer> all = new HashMap<>();
        ItemCooldowns manager = player.getCooldowns();
        manager.cooldowns.forEach((group, entry) -> all.put(group, entry.endTime() - manager.tickCount));
        return all;
    }

    public static boolean isOperator(ServerPlayer player) {
        return player.level().getServer().getPlayerList().isOp(player.nameAndId());
    }

    /** Writes down what a player who's gone had, so they get it when they come back. */
    static void sendHome(MinecraftServer server, ServerPlayer player) {
        StoredSaves.finishCopy();
        server.getPlayerList().save(player);
        player.getStats().save();
        player.getAdvancements().save();
        // Or a mob that was after them would be again.
        player.removalReason = Entity.RemovalReason.UNLOADED_WITH_PLAYER;
    }

    /** Players who left sit on nothing, and nobody sits on something that isn't there. */
    static void fixRiding(MinecraftServer server) {
        for (ServerLevel world : server.getAllLevels()) {
            for (Entity e : allEntities(world)) {
                if (e.passengers.stream().noneMatch(p -> p instanceof ServerPlayer && (p.isRemoved() || p.vehicle != e))) continue;
                e.passengers = e.passengers.stream().filter(p -> !(p instanceof ServerPlayer) || !p.isRemoved() && p.vehicle == e)
                        .collect(ImmutableList.toImmutableList());
            }
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.vehicle != null && (player.vehicle.isRemoved() || !player.vehicle.passengers.contains(player))) player.vehicle = null;
        }
    }

    /** The bars at the top of the screen, whoever sees them. */
    static List<ServerBossEvent> bossBars(MinecraftServer server) {
        List<ServerBossEvent> bars = new ArrayList<>(server.getCustomBossEvents().getEvents());
        for (ServerLevel world : server.getAllLevels()) {
            if (world.getDragonFight() != null) bars.add(world.getDragonFight().dragonEvent);
            for (Raid raid : world.getRaids().raidMap.values()) bars.add(raid.raidEvent);
            for (ChunkMap.TrackedEntity tracker : world.getChunkSource().chunkMap.entityMap.values()) {
                if (tracker.entity instanceof WitherBoss wither) bars.add(wither.bossEvent);
            }
        }
        return bars;
    }

    /** Who's on a player's locator bar right now. */
    static List<UUID> onLocatorBar(ServerPlayer player) {
        List<UUID> all = new ArrayList<>();
        for (WaypointTransmitter waypoint : player.level().waypointManager.connections.row(player).keySet()) {
            if (waypoint instanceof Entity e) all.add(e.getUUID());
        }
        return all;
    }

    /**
     * Puts everyone on everyone's locator bar again. A game that hears someone on it moved who it doesn't know closes the
     * world, and that's what happened after a rewind to before a friend came in.
     */
    static void startLocatorBarOver(MinecraftServer server, Set<UUID> known) {
        boolean anyone = false;
        for (ServerLevel world : server.getAllLevels()) anyone |= !world.waypointManager.connections.isEmpty();
        if (!anyone && known.size() < 2 && server.getPlayerList().getPlayers().size() < 2) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) startLocatorBarOver(player, known);
    }

    static void startLocatorBarOver(ServerPlayer player, Set<UUID> known) {
        Set<UUID> all = new HashSet<>(known);
        all.addAll(onLocatorBar(player));
        for (UUID id : all) player.connection.send(ClientboundTrackedWaypointPacket.removeWaypoint(id));
        ServerWaypointManager handler = player.level().waypointManager;
        handler.connections.row(player).clear();
        if (handler.players.contains(player)) handler.updatePlayer(player);
    }

    static void sendScoreboard(ServerPlayer player) {
        PlayerList manager = player.level().getServer().getPlayerList();
        manager.updateEntireScoreboard(player.level().getServer().getScoreboard(), player);
    }

    /** Everything a player's own game is told about them, whether it changed or not. */
    static List<SynchedEntityData.DataValue<?>> allData(ServerPlayer player) {
        List<SynchedEntityData.DataValue<?>> all = new ArrayList<>();
        for (SynchedEntityData.DataItem<?> entry : player.getEntityData().itemsById) all.add(entry.value());
        return all;
    }

    /** @param respawned their game is making a new player, and says so when it's done */
    static void setAlive(ServerGamePacketListenerImpl handler, boolean respawned, boolean dead) {
        if (respawned) handler.restartClientLoadTimerAfterRespawn();
        handler.waitingForRespawn = dead;
    }

    public static void forgetTickSchedule(LevelTicks<?> scheduler, ChunkPos pos) {
        scheduler.nextTickForContainer.remove(pos.pack());
    }

    /** Copies the ticks of a chunk that hasn't come to life yet. */
    static <T> List<SavedTick<T>> waitingTicks(LevelChunkTicks<T> scheduler) {
        return scheduler.pendingTicks == null ? List.of() : List.copyOf(scheduler.pendingTicks);
    }

    static <T> @Nullable List<SavedTick<T>> waiting(LevelChunkTicks<T> scheduler) {
        return scheduler.pendingTicks;
    }

    /** For a scheduler with nothing in it. */
    static <T> void setWaiting(LevelChunkTicks<T> scheduler, List<SavedTick<T>> ticks) {
        scheduler.pendingTicks = new ArrayList<>(ticks);
        // Lithium keeps a list of its own instead, and only misses that something is already in line there.
        if (scheduler.ticksPerPosition != null) for (SavedTick<T> tick : ticks) scheduler.ticksPerPosition.add(ScheduledTick.probe(tick.type(), tick.pos()));
    }

    public static Object chunkFilter(ServerPlayer player) {
        return player.getChunkTrackingView();
    }

    public static void setChunkFilter(ServerPlayer player, Object filter) {
        player.setChunkTrackingView((ChunkTrackingView) filter);
    }

    public static Copier.Node copySender(ServerGamePacketListenerImpl handler) {
        return new Copier.Capture().root(handler.chunkSender);
    }

    /** Forgets the block changes a chunk was about to send, so nothing from before the rewind reaches your game. */
    public static void clearBlockUpdates(ServerLevel world, long key) {
        ChunkHolder holder = world.getChunkSource().chunkMap.updatingChunkMap.get(key);
        if (holder == null) return;
        holder.hasChangedSections = false;
        java.util.Arrays.fill(holder.changedBlocksPerSection, null);
    }

    public static Connection connection(ServerCommonPacketListenerImpl handler) {
        return handler.connection;
    }

    public static void flush(ServerCommonPacketListenerImpl handler) {
        handler.connection.flushChannel();
    }

    /** The player won't be timed out for the time the game was frozen. A friend's answer may still be on its way. */
    public static void freshKeepAlive(ServerCommonPacketListenerImpl handler, boolean yours) {
        handler.keepAliveTime = Util.getMillis();
        if (yours) handler.keepAlivePending = false;
    }

    /** Remembers which sign of life this connection is waiting for. One it isn't waiting for would close it. */
    public static Runnable keepAlive(ServerCommonPacketListenerImpl handler) {
        boolean waiting = handler.keepAlivePending;
        long id = handler.keepAliveChallenge, since = handler.keepAliveTime;
        return () -> {
            handler.keepAlivePending = waiting;
            handler.keepAliveChallenge = id;
            handler.keepAliveTime = since;
        };
    }


    // ================================================================ both

    public static void updateTicker(LevelChunk chunk, BlockEntity be) {
        chunk.updateBlockEntityTicker(be);
    }

    public static void removeTicker(LevelChunk chunk, BlockPos pos) {
        chunk.removeBlockEntityTicker(pos);
    }

    public static Queue<?> entries(PacketProcessor batcher) {
        return batcher.packetsToBeHandled;
    }

    public static Packet<?> entryPacket(Object entry) {
        return ((PacketProcessor.ListenerAndPacket<?>) entry).packet();
    }

    public static PacketListener entryListener(Object entry) {
        return ((PacketProcessor.ListenerAndPacket<?>) entry).listener();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void add(PacketProcessor batcher, PacketListener listener, Packet<?> packet) {
        ((Queue) batcher.packetsToBeHandled).add(new PacketProcessor.ListenerAndPacket(listener, packet));
    }

    /** Waits until everything already handed to this connection's network thread has gone through it. */
    public static void barrier(Connection connection) {
        Channel channel = connection.channel;
        if (channel == null || !channel.isOpen()) return;
        try {
            channel.eventLoop().submit(() -> { }).get();
        } catch (Exception ignored) {
        }
    }


    // ================================================================ blocks and containers

    /** Whether the block can go there. Nothing is placed. */
    public static boolean fits(BlockItem block, BlockPlaceContext spot) {
        if (!spot.canPlace()) return false;
        BlockPlaceContext last = block.updatePlacementContext(spot);
        return last != null && block.getPlacementState(last) != null;
    }

    /** Where a lily pad would go. */
    public static BlockHitResult onWater(Level world, Player player) {
        BlockHitResult water = Item.getPlayerPOVHitResult(world, player, ClipContext.Fluid.SOURCE_ONLY);
        return water.withPosition(water.getBlockPos().above());
    }

    /** Null for a horse's, which has no type of its own. */
    public static @Nullable MenuType<?> containerType(AbstractContainerMenu handler) {
        return handler.menuType;
    }

    // ---- things the world keeps in odd places

    static List<?> spawners(ServerLevel world) {
        return world.customSpawners;
    }

    static void setTime(ServerLevel world, long time) {
        world.serverLevelData.setGameTime(time);
    }

    static void force(ServerLevel world, LongSet then) {
        LongSet now = new LongOpenHashSet(world.getForceLoadedChunks());
        // The world's own way would wait for each of them to be read.
        for (long chunk : now) if (!then.contains(chunk)) world.getChunkSource().updateChunkForced(ChunkPos.unpack(chunk), false);
        for (long chunk : then) if (!now.contains(chunk)) world.getChunkSource().updateChunkForced(ChunkPos.unpack(chunk), true);
    }

    /** The ones a datapack only made after the save. The world doesn't know them anymore, and would never write them down. */
    static void forgetStorages(MinecraftServer server) {
        List<SavedData> known = persistentStates(server.getDataStorage());
        server.getCommandStorage().namespaces.values().removeIf(storage -> !known.contains(storage));
    }

    public static Object worldOf(PoiManager storage) {
        return storage.levelHeightAccessor;
    }

    /** Beds and workstations of one chunk that are in use, with the number of spots left. */
    public static void placesTaken(PoiManager storage, ChunkPos chunk, ServerLevel world, Map<BlockPos, Integer> out) {
        for (int y = world.getMinSectionY(); y <= world.getMaxSectionY(); y++) {
            Optional<PoiSection> set = storage.storage.get(SectionPos.asLong(chunk.x(), y, chunk.z()));
            if (set != null && set.isPresent()) placesTaken(set.get(), out);
        }
    }

    private static void placesTaken(PoiSection set, Map<BlockPos, Integer> out) {
        for (PoiRecord place : set.records.values()) {
            if (place.isOccupied()) out.put(place.getPos(), place.freeTickets);
        }
    }

    /** All of them that are loaded. Fills {@code known} with the chunks it looked at. */
    public static void allPlacesTaken(ServerLevel world, LongSet known, Map<BlockPos, Integer> out) {
        PoiManager storage = world.getPoiManager();
        known.addAll(storage.loadedChunks);
        for (Optional<PoiSection> set : storage.storage.values()) set.ifPresent(s -> placesTaken(s, out));
    }

    public static void restorePlaces(ServerLevel world, LongSet known, Map<BlockPos, Integer> taken) {
        for (var entry : world.getPoiManager().storage.long2ObjectEntrySet()) {
            Optional<PoiSection> set = entry.getValue();
            long key = entry.getLongKey();
            if (set.isEmpty() || !known.contains(ChunkPos.pack(SectionPos.x(key), SectionPos.z(key)))) continue;
            for (PoiRecord place : List.copyOf(set.get().records.values())) {
                int want = taken.getOrDefault(place.getPos(), place.getPoiType().value().maxTickets());
                if (place.freeTickets == want) continue;
                place.freeTickets = want;
                place.setDirty.run();
            }
        }
    }

    public static List<RedstoneTorchBlock.Toggle> burnouts(ServerLevel world) {
        List<RedstoneTorchBlock.Toggle> now = RedstoneTorchBlock.RECENT_TOGGLES.get(world);
        return now == null ? List.of() : List.copyOf(now);
    }

    public static void setBurnouts(ServerLevel world, List<RedstoneTorchBlock.Toggle> burnouts) {
        RedstoneTorchBlock.RECENT_TOGGLES.put(world, new ArrayList<>(burnouts));
    }

    public static Map<SavedDataType<?>, Optional<SavedData>> states(SavedDataStorage storage) {
        return storage.cache;
    }

    /** Stopwatches count real time. This keeps them from counting the last {@code ms} of it. Server thread. */
    public static void shiftStopwatches(MinecraftServer server, long ms) {
        server.getStopwatches().stopwatches.replaceAll((id, s) -> new Stopwatch(s.creationTime() + ms, s.accumulatedElapsedTime()));
    }

    /** Has every stopwatch count from now, on top of what it had when the world's files were read. Server thread. */
    public static void startStopwatches(MinecraftServer server) {
        long now = Stopwatches.currentTime();
        server.getStopwatches().stopwatches.replaceAll((id, s) -> new Stopwatch(now, s.accumulatedElapsedTime()));
    }

    // ---- opening the worlds of a running server again

    /** Whether someone has typed something into the console, and it hasn't happened yet. */
    public static boolean commandWaits(MinecraftServer server) {
        return server instanceof DedicatedServer dedicated && !dedicated.consoleInput.isEmpty();
    }

    /**
     * Server thread: someone who was told to leave does so right now. Usually that's up to the next tick, but the world may be
     * about to go back to where they weren't in it.
     */
    public static void takeOut(ServerPlayer player, Component why) {
        MinecraftServer server = player.level().getServer();
        Connection connection = player.connection.connection;
        // It closes by itself once they've been told why.
        long until = System.nanoTime() + 500_000_000L;
        while (connection.isConnected() && System.nanoTime() < until) {
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        connection.disconnect(why);
        server.getConnection().getConnections().remove(connection);
        if (server.getPlayerList().getPlayers().contains(player)) connection.handleDisconnection();
    }

    /** Whether someone turned off saving with a command. Usually that's a program that copies the world's files. */
    public static boolean savingOff(MinecraftServer server) {
        for (ServerLevel world : server.getAllLevels()) if (world.noSave) return true;
        return false;
    }

    public static boolean stillWriting(MinecraftServer server) {
        for (ServerLevel world : server.getAllLevels()) if (world.getChunkSource().chunkMap.hasWork()) return true;
        return false;
    }

    /** One step of what the game does with every chunk before it closes a world. */
    public static void closeChunks(MinecraftServer server) {
        server.nextTickTimeNanos = Util.getNanos() + 1_000_000;
        for (ServerLevel world : server.getAllLevels()) {
            world.getChunkSource().deactivateTicketsOnClosing();
            world.getChunkSource().tick(() -> true, false);
        }
        server.waitUntilNextTick();
    }

    /** Everything the server itself remembers of its worlds, now that they're closed. */
    public static void forgetWorlds(MinecraftServer server) {
        server.levels.clear();
        ServerScoreboard scores = server.getScoreboard();
        scores.objectivesByName.clear();
        scores.objectivesByCriteria.clear();
        scores.playerScores.clear();
        scores.displayObjectives.clear();
        scores.teamsByName.clear();
        scores.teamsByPlayer.clear();
        scores.trackedObjectives.clear();
        server.getStructureTemplateManager().structureRepository.clear();
        PlayerList players = server.getPlayerList();
        players.stats.clear();
        players.advancements.clear();
    }

    /** What's in level.dat and what all worlds share, now that those are other files. The game reads them when a server starts. */
    public static void readProperties(MinecraftServer server) throws IOException {
        WorldData before = server.worldData;
        // The save may be from before the last update of the game.
        Dynamic<?> tag = DataFixers.getFileFixer().fix(server.storageSource, server.storageSource.getUnfixedDataTag(false), new UpgradeProgress());
        server.worldData = LevelStorageSource.getLevelDataAndDimensions(server.storageSource, tag, before.getDataConfiguration(),
                server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM), server.registryAccess()).worldDataAndGenSettings().data();
        // That's up to the server's settings, and not the world's.
        server.worldData.setGameType(before.getGameType());
        SavedDataStorage all = new SavedDataStorage(server.storageSource.getLevelPath(LevelResource.DATA), server.fixerUpper, server.registryAccess());
        all.set(WorldGenSettings.TYPE, server.worldGenSettings);
        server.savedDataStorage = all;
        server.randomSequences = all.computeIfAbsent(RandomSequences.TYPE);
        server.weatherData = all.computeIfAbsent(WeatherData.TYPE);
        server.gameRules = new GameRules(server.worldData.enabledFeatures(), all.computeIfAbsent(GameRuleMap.TYPE));
        server.clockManager = all.computeIfAbsent(ServerClockManager.TYPE);
        server.clockManager.init(server);
        server.customBossEvents = all.computeIfAbsent(CustomBossEvents.TYPE);
        server.scheduledEvents = all.computeIfAbsent(TimerQueue.TYPE);
    }

    public static void loadWorlds(MinecraftServer server) {
        Difficulty was = server.worldData.getDifficulty();
        server.loadLevel();
        // A server starts with the one in its settings, but this isn't a start.
        server.setDifficulty(was, true);
    }

    /**
     * The list of all advancements, which every player's progress points at. It's big and never changes. And what the
     * game watches for each player, which {@link #watchAdvancements} works out again.
     */
    public static Set<Object> playerSkips(ServerPlayer player) {
        Set<Object> skip = Collections.newSetFromMap(new IdentityHashMap<>());
        skip.add(player.getAdvancements().tree);
        skip.add(player.getAdvancements().activeTriggers);
        return skip;
    }

    /**
     * Once an advancement is earned, the game stops watching for it. After its progress is put back it has to watch
     * again, or it could never be earned a second time.
     */
    public static void watchAdvancements(MinecraftServer server, ServerPlayer player) {
        player.getAdvancements().clearTriggers();
        player.getAdvancements().registerListeners(server.getAdvancements());
    }

    // ---- keeping chunks loaded

    /** Every chunk that's loaded because a player is near, and how strongly. */
    static it.unimi.dsi.fastutil.longs.Long2IntMap loadedForPlayers(ServerLevel world) {
        it.unimi.dsi.fastutil.longs.Long2IntMap out = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        for (var entry : world.getChunkSource().ticketStorage.tickets.long2ObjectEntrySet()) {
            for (Ticket ticket : entry.getValue()) {
                if (ticket.getType() == TicketType.PLAYER_LOADING) out.put(entry.getLongKey(), ticket.getTicketLevel());
            }
        }
        return out;
    }

    static void keep(ServerLevel world, long chunk, TicketType type, int level) {
        world.getChunkSource().ticketStorage.addTicket(chunk, new Ticket(type, level));
    }

    static void letGo(ServerLevel world, long chunk, TicketType type, int level) {
        world.getChunkSource().ticketStorage.removeTicket(chunk, new Ticket(type, level));
    }

    // ---- comparing chunks

    /**
     * Whether two bits of a chunk are stored exactly the same way, which takes no time to see. If not, they may still
     * hold the same blocks. A chunk that the game sent twice is always stored alike.
     */
    static boolean storedAlike(PalettedContainerRO<?> one, PalettedContainerRO<?> two) {
        if (!(one instanceof PalettedContainer<?> x) || !(two instanceof PalettedContainer<?> y)) return false;
        PalettedContainer.Data<?> a = x.data, b = y.data;
        int size = a.palette().getSize();
        if (size != b.palette().getSize() || a.storage().getBits() != b.storage().getBits()
                || !java.util.Arrays.equals(a.storage().getRaw(), b.storage().getRaw())) return false;
        // The largest kind lists every block there is, and is the same everywhere.
        if (size > 4096) return a.palette().getClass() == b.palette().getClass();
        for (int i = 0; i < size; i++) if (a.palette().valueFor(i) != b.palette().valueFor(i)) return false;
        return true;
    }

    // ---- the world's files

    /** Starts reading a chunk without waiting for it, unless it's here already. */
    public static void startLoading(ServerLevel world, int x, int z) {
        if (world.getChunkSource().getChunkNow(x, z) == null) world.getChunkSource().getChunkFutureMainThread(x, z, ChunkStatus.FULL, true);
    }

    /** Every loaded chunk the files don't have the latest version of. Beds and other points of interest are written right away. */
    public static List<LevelChunk> unwrittenChunks(MinecraftServer server) {
        List<LevelChunk> out = new ArrayList<>();
        for (ServerLevel world : server.getAllLevels()) {
            ChunkMap manager = world.getChunkSource().chunkMap;
            for (ChunkHolder holder : manager.visibleChunkMap.values()) {
                if (!holder.wasAccessibleSinceLastSave() || !(holder.getLatestChunk() instanceof LevelChunk chunk)) continue;
                manager.poiManager.flush(chunk.getPos());
                if (chunk.isUnsaved()) out.add(chunk);
            }
        }
        return out;
    }

    public static void writeChunk(LevelChunk chunk) {
        ((ServerLevel) chunk.getLevel()).getChunkSource().chunkMap.save(chunk);
    }

    /**
     * Whether a chunk could change next tick without one of its blocks changing first: a furnace or hopper is working in
     * it or right next to it, or a player can reach a chest in it.
     */
    public static boolean changesByItself(LevelChunk chunk) {
        ServerLevel world = (ServerLevel) chunk.getLevel();
        ChunkPos pos = chunk.getPos();
        if (chunk.getBlockEntities().isEmpty() || !world.shouldTickBlocksAt(pos.pack())) return false;
        for (ServerPlayer p : world.players()) if (p.chunkPosition().getChessboardDistance(pos) <= 2) return true;
        for (int x = pos.x() - 1; x <= pos.x() + 1; x++) {
            for (int z = pos.z() - 1; z <= pos.z() + 1; z++) {
                LevelChunk c = x == pos.x() && z == pos.z() ? chunk : world.getChunkSource().getChunkNow(x, z);
                if (c != null && !c.tickersInLevel.isEmpty()) return true;
            }
        }
        return false;
    }

    /** Whether flowing water, a repeater or anything else on a timer goes off in this chunk next tick. */
    public static boolean timerGoesOff(LevelChunk chunk) {
        ServerLevel world = (ServerLevel) chunk.getLevel();
        long key = chunk.getPos().pack();
        long next = world.getGameTime() + 1;
        return goesOff(world.getBlockTicks(), key, next) || goesOff(world.getFluidTicks(), key, next);
    }

    private static boolean goesOff(LevelTicks<?> timers, long key, long next) {
        return timers.nextTickForContainer.containsKey(key) && timers.nextTickForContainer.get(key) <= next;
    }

    /** Done once everything the game has handed over so far is really in the world's files. */
    public static CompletableFuture<Void> filesWritten(MinecraftServer server) {
        List<CompletableFuture<?>> pending = new ArrayList<>();
        for (ServerLevel world : server.getAllLevels()) {
            ChunkMap manager = world.getChunkSource().chunkMap;
            pending.add(manager.synchronize(false));
            pending.add(manager.poiManager.simpleRegionStorage.synchronize(false));
            if (world.entityManager.permanentStorage instanceof EntityStorage entities) {
                pending.add(entities.simpleRegionStorage.synchronize(false));
            }
            pending.add(world.getDataStorage().pendingWriteFuture);
        }
        pending.add(server.getDataStorage().pendingWriteFuture);
        return CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
    }

    /**
     * Whether the sounds of a crossbow being loaded were heard already. The game notes that on the item itself, which every
     * player and pillager shares.
     */
    static boolean[] crossbows() {
        List<CrossbowItem> all = allCrossbows();
        boolean[] heard = new boolean[all.size() * 2];
        for (int i = 0; i < all.size(); i++) {
            heard[2 * i] = all.get(i).startSoundPlayed;
            heard[2 * i + 1] = all.get(i).midLoadSoundPlayed;
        }
        return heard;
    }

    static void setCrossbows(boolean[] heard) {
        List<CrossbowItem> all = allCrossbows();
        for (int i = 0; i < all.size(); i++) {
            all.get(i).startSoundPlayed = heard[2 * i];
            all.get(i).midLoadSoundPlayed = heard[2 * i + 1];
        }
    }

    /** Other mods have some of their own. */
    private static List<CrossbowItem> allCrossbows() {
        List<CrossbowItem> all = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) if (item instanceof CrossbowItem crossbow) all.add(crossbow);
        return all;
    }

    WorldAccess() {
    }
}
