package com.studiobing.retake.state;

import com.google.common.collect.ImmutableList;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.mixin.server.ChunkSender;
import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.advancement.PlacedAdvancement;
import net.minecraft.advancement.PlayerAdvancementTracker;
import net.minecraft.block.RedstoneTorchBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.player.ItemCooldownManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.map.MapState;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.PacketApplyBatcher;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.ChunkRenderDistanceCenterS2CPacket;
import net.minecraft.network.packet.s2c.play.SetCameraEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.WaypointS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.scoreboard.ServerScoreboard;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.dedicated.MinecraftDedicatedServer;
import net.minecraft.server.network.ChunkFilter;
import net.minecraft.server.network.PlayerAssociatedNetworkHandler;
import net.minecraft.server.network.ServerCommonNetworkHandler;
import net.minecraft.server.network.ServerConfigurationNetworkHandler;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerWaypointHandler;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ChunkTicket;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.profiler.Profilers;
import net.minecraft.village.raid.Raid;
import net.minecraft.world.Difficulty;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateType;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.SaveProperties;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.ReadableContainer;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.entity.EntityTrackingStatus;
import net.minecraft.world.event.listener.EntityGameEventHandler;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.poi.PointOfInterest;
import net.minecraft.world.poi.PointOfInterestSet;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.storage.EntityChunkDataAccess;
import net.minecraft.world.tick.ChunkTickScheduler;
import net.minecraft.world.tick.OrderedTick;
import net.minecraft.world.tick.Tick;
import net.minecraft.world.tick.WorldTickScheduler;
import net.minecraft.world.timer.stopwatch.Stopwatch;
import net.minecraft.world.timer.stopwatch.StopwatchPersistentState;
import net.minecraft.world.waypoint.ServerWaypoint;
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
        return server.ticks;
    }

    public static void setServerTicks(MinecraftServer server, int ticks) {
        server.ticks = ticks;
    }

    public static int ticksUntilAutosave(MinecraftServer server) {
        return server.ticksUntilAutosave;
    }

    public static void setTicksUntilAutosave(MinecraftServer server, int ticks) {
        server.ticksUntilAutosave = ticks;
    }

    public static long tickStartTimeNanos(MinecraftServer server) {
        return server.tickStartTimeNanos;
    }

    public static void setTickStartTimeNanos(MinecraftServer server, long nanos) {
        server.tickStartTimeNanos = nanos;
    }

    /** The number the next new entity gets. Shared by your game and the world, so it's saved once. */
    public static int nextEntityId() {
        return Entity.CURRENT_ID.get();
    }

    public static void setNextEntityId(int id) {
        Entity.CURRENT_ID.set(id);
    }

    public static Collection<ChunkHolder> chunkHolders(ServerChunkLoadingManager manager) {
        return new ArrayList<>(manager.currentChunkHolders.values());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Map<Integer, Object> trackers(ServerChunkLoadingManager manager) {
        return (Map) manager.entityTrackers;
    }

    /** Parts of a world that are bookkeeping for the live game (which entities are loaded, who is listening). */
    public static Set<Object> worldSkips(World world) {
        Set<Object> skip = Collections.newSetFromMap(new IdentityHashMap<>());
        skip.add(world.blockEntityTickers);
        skip.add(world.pendingBlockEntityTickers);
        if (world instanceof ServerWorld sw) {
            skip.add(sw.players);
            skip.add(sw.entityList);
            skip.add(sw.entityManager);
            skip.add(sw.loadedMobs);
            skip.add(sw.enderDragonParts);
            skip.add(sw.subscriptionTracker);
            skip.add(sw.waypointHandler);
            skip.add(sw.gameEventDispatchManager);
            skip.add(sw.structureLocator);
        }
        skip.remove(null);
        return skip;
    }

    public static List<PersistentState> persistentStates(ServerWorld world) {
        List<PersistentState> out = new ArrayList<>();
        for (Optional<PersistentState> o : world.getPersistentStateManager().loadedStates.values()) o.ifPresent(out::add);
        return out;
    }

    /**
     * Does this as if it were one of the server's own tasks. In your game a rewind is one, but on a server it comes between
     * two ticks, and there the server leaves its queue alone once a tick's time is over. Whatever waits for something in
     * the queue would wait for nothing.
     */
    private static void asTask(MinecraftServer server, Runnable what) {
        server.runTasks(() -> {
            what.run();
            return true;
        });
    }

    /**
     * Waits (pumping the server's own work queue) until the entities of every listed chunk have been read. Also waits
     * a moment for the chunks to be in use again. Entities put into one that isn't yet would show up on screen a bit later.
     */
    public static void waitForEntities(ServerWorld world, LongSet chunks) {
        asTask(world.getServer(), () -> untilEntitiesAreRead(world, chunks));
    }

    private static void untilEntitiesAreRead(ServerWorld world, LongSet chunks) {
        long start = System.nanoTime();
        long deadline = start + 5_000_000_000L;
        long inUseDeadline = start + 100_000_000L;
        while (System.nanoTime() < deadline) {
            while (world.getServer().runTask()) { }
            world.entityManager.loadChunks();
            boolean all = true;
            for (long key : chunks) {
                if (!world.entityManager.isLoaded(key) || System.nanoTime() < inUseDeadline
                        && world.entityManager.trackingStatuses.get(key) == EntityTrackingStatus.HIDDEN) {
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
    public static void waitForTicking(ServerWorld world, LongSet chunks) {
        asTask(world.getServer(), () -> untilTicking(world, chunks));
    }

    private static void untilTicking(ServerWorld world, LongSet chunks) {
        long deadline = System.nanoTime() + 150_000_000L;
        while (System.nanoTime() < deadline) {
            boolean all = true;
            for (long key : chunks) {
                if (!world.entityManager.shouldTick(new ChunkPos(key))) {
                    all = false;
                    break;
                }
            }
            if (all) return;
            if (world.getServer().runTask()) continue;
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public static boolean isManagerOf(ServerEntityManager<?> manager, World world) {
        return world instanceof ServerWorld sw && sw.entityManager == manager;
    }

    public static List<Entity> allEntities(ServerWorld world) {
        return Residents.all(world.entityManager);
    }

    /** Whether the entity's chunk is in use, rather than about to be unloaded. */
    public static boolean isInUse(ServerWorld world, Entity e) {
        return world.entityManager.index.get(e.getId()) == e;
    }

    public static boolean isInWorld(ServerWorld world, Entity e) {
        return !e.isRemoved() && world.getEntity(e.getUuid()) == e;
    }

    /** Replaces an entity's tracker with a new one that no player has been shown yet. */
    public static @Nullable Object freshTracker(ServerWorld world, Entity e) {
        world.getChunkManager().unloadEntity(e);
        world.getChunkManager().loadEntity(e);
        ServerChunkLoadingManager.EntityTracker tracker = world.getChunkManager().chunkLoadingManager.entityTrackers.get(e.getId());
        if (tracker != null) for (ServerPlayerEntity p : world.getPlayers()) tracker.stopTracking(p);
        return tracker;
    }

    public static void showTo(Object tracker, List<ServerPlayerEntity> players) {
        ((ServerChunkLoadingManager.EntityTracker) tracker).updateTrackedStatus(players);
    }

    public static void updateSection(Entity e) {
        e.changeListener.updateEntityPosition();
    }

    /** Wardens and allays are signed up in the chunk they're in to hear what happens there. The chunk doesn't go back, so they have to. */
    static void deafen(Entity e) {
        e.updateEventHandler(EntityGameEventHandler::onEntityRemoval);
    }

    static void hearAgain(Entity e) {
        e.updateEventHandler((ears, world) -> {
            ears.sectionPos = null;
            ears.onEntitySetPos(world);
        });
    }

    /** Whatever changed late in this tick would only be sent in the next one. The players' games are about to be copied, and have to know. */
    public static void sendBlockUpdates(MinecraftServer server) {
        for (ServerWorld world : server.getWorlds()) world.getChunkManager().broadcastUpdates(Profilers.get());
    }

    public static void addEntity(ServerWorld world, Entity e) {
        if (e.isRemoved()) e.unsetRemoved();
        world.tryLoadEntity(e);
    }

    /** Puts {@code then} in the place of {@code now}, who is the same player after a respawn. Neither is in a world. */
    public static void replacePlayer(MinecraftServer server, ServerPlayerEntity now, ServerPlayerEntity then) {
        PlayerManager manager = server.getPlayerManager();
        manager.players.set(manager.players.indexOf(now), then);
        manager.playerMap.put(then.getUuid(), then);
        // Leaving and coming back makes new ones of these too.
        manager.statisticsMap.put(then.getUuid(), then.getStatHandler());
        manager.advancementTrackers.put(then.getUuid(), then.getAdvancementTracker());
        if (now.getAdvancementTracker() != then.getAdvancementTracker()) now.getAdvancementTracker().clearCriteria();
        then.getAdvancementTracker().setOwner(then);
        then.setClientOptions(now.getClientOptions());
        then.setSession(now.getSession());
        then.networkHandler = now.networkHandler;
        then.networkHandler.player = then;
    }

    // ---- friends in the world

    /** The chunks this player's game has, out of the ones it's supposed to. */
    static LongSet chunksSent(ServerPlayerEntity player) {
        LongSet sent = new LongOpenHashSet();
        ServerChunkLoadingManager manager = player.getEntityWorld().getChunkManager().chunkLoadingManager;
        player.getChunkFilter().forEach(pos -> {
            long key = pos.toLong();
            if (!player.networkHandler.chunkDataSender.isInNextBatch(key) && manager.getPostProcessedChunk(key) != null) sent.add(key);
        });
        return sent;
    }

    /** Has the chunks around a player sent to them, all over again. Returns the ones that aren't yet. */
    static LongSet askForChunks(ServerPlayerEntity player) {
        LongSet waiting = player.networkHandler.chunkDataSender.chunks;
        waiting.clear();
        player.setChunkFilter(ChunkFilter.IGNORE_ALL);
        sendChunks(player);
        return waiting;
    }

    /** Sends a player the chunks they should see by now but don't have, and takes the others away. */
    private static void sendChunks(ServerPlayerEntity player) {
        ServerChunkLoadingManager manager = player.getEntityWorld().getChunkManager().chunkLoadingManager;
        ChunkFilter before = player.getChunkFilter();
        ((ChunkSender) manager).retake$sendWatchPackets(player);
        if (player.getChunkFilter() != before) return;
        // Another mod (VMP) looks after this in a way of its own, and knows where the player is, but not what they're missing.
        ChunkPos middle = player.getChunkPos();
        ChunkFilter now = ChunkFilter.cylindrical(middle, manager.getViewDistance(player));
        if (now.equals(before)) return;
        ServerPlayNetworkHandler handler = player.networkHandler;
        if (!(before instanceof ChunkFilter.Cylindrical seen && seen.center().equals(middle))) handler.sendPacket(new ChunkRenderDistanceCenterS2CPacket(middle.x, middle.z));
        ChunkFilter.forEachChangedChunk(before, now, pos -> {
            WorldChunk chunk = manager.getPostProcessedChunk(pos.toLong());
            if (chunk != null) handler.chunkDataSender.add(chunk);
        }, pos -> handler.chunkDataSender.unload(player, pos));
        player.setChunkFilter(now);
    }

    /** Everything a player's game shows, by number. */
    static IntList shownTo(ServerPlayerEntity player) {
        IntList numbers = new IntArrayList();
        for (ServerChunkLoadingManager.EntityTracker tracker : player.getEntityWorld().getChunkManager().chunkLoadingManager.entityTrackers.values()) {
            if (tracker.listeners.contains(player.networkHandler)) numbers.add(tracker.entity.getId());
        }
        return numbers;
    }

    static void forgetListeners(Object tracker, Predicate<Object> which) {
        ServerChunkLoadingManager.EntityTracker t = (ServerChunkLoadingManager.EntityTracker) tracker;
        for (PlayerAssociatedNetworkHandler listener : List.copyOf(t.listeners)) {
            if (!which.test(listener)) continue;
            t.listeners.remove(listener);
            t.entry.stopTracking(listener.getPlayer());
        }
    }

    /** Takes a player off the list of everything that tells their game about itself. */
    public static void lookAway(ServerPlayerEntity player) {
        for (ServerWorld world : player.getEntityWorld().getServer().getWorlds()) {
            for (Object tracker : trackers(world.getChunkManager().chunkLoadingManager).values()) forgetListeners(tracker, listener -> listener == player.networkHandler);
        }
    }

    /** Shows a player everything around them, and whose eyes they look through. */
    public static void lookAround(ServerPlayerEntity player) {
        // Dead for a while, so not in the world. They're shown everything once they respawn.
        if (player.isRemoved()) return;
        ServerWorld world = player.getEntityWorld();
        for (ServerChunkLoadingManager.EntityTracker tracker : world.getChunkManager().chunkLoadingManager.entityTrackers.values()) {
            tracker.updateTrackedStatus(player);
        }
        player.networkHandler.sendPacket(new SetCameraEntityS2CPacket(player.getCameraEntity()));
    }

    /** A new tracker for a player, that nobody has been shown yet. */
    static @Nullable Object freshPlayerTracker(ServerWorld world, ServerPlayerEntity player) {
        ServerChunkLoadingManager manager = world.getChunkManager().chunkLoadingManager;
        ServerChunkLoadingManager.EntityTracker old = manager.entityTrackers.get(player.getId());
        if (old != null) old.stopTracking();
        EntityType<?> type = player.getType();
        ServerChunkLoadingManager.EntityTracker tracker = manager.new EntityTracker(player, type.getMaxTrackDistance() * 16,
                type.getTrackTickInterval(), type.alwaysUpdateVelocity());
        manager.entityTrackers.put(player.getId(), tracker);
        return tracker;
    }

    /** What leaves the world together with a player: what they're riding if nobody else is, and the ender pearls they threw. */
    static List<Entity> comesAlong(ServerPlayerEntity player) {
        List<Entity> all = new ArrayList<>();
        for (Entity pearl : player.getEnderPearls()) if (!pearl.isRemoved()) all.add(pearl);
        Entity mount = player.getRootVehicle();
        if (mount != player && mount.hasPlayerRider()) mount.streamPassengersAndSelf().filter(e -> !(e instanceof PlayerEntity)).forEach(all::add);
        return all;
    }

    /** Whoever is coming in right now. Where they'll be has been looked up already, or is about to be. */
    static Set<UUID> joining(MinecraftServer server) {
        Set<UUID> all = new HashSet<>();
        for (ClientConnection connection : List.copyOf(server.getNetworkIo().getConnections())) {
            if (connection.getPacketListener() instanceof ServerConfigurationNetworkHandler handler) all.add(handler.getDebugProfile().id());
        }
        return all;
    }

    /** Moves someone who just came in, together with what they came in on. */
    static void bringTo(ServerPlayerEntity player, ServerWorld world, Vec3d pos, float yaw, float pitch) {
        Entity mount = player.getRootVehicle();
        if (mount == player) player.teleportTo(new TeleportTarget(world, pos, Vec3d.ZERO, yaw, pitch, TeleportTarget.NO_OP));
        else mount.teleportTo(new TeleportTarget(world, mount.getEntityPos(), mount.getVelocity(), mount.getYaw(), mount.getPitch(), TeleportTarget.NO_OP));
    }

    /** Sends a player the chunks that are missing if they can see further now than their game went back to, or takes some away. */
    static void seeAsFarAsNow(ServerPlayerEntity player) {
        ServerChunkLoadingManager manager = player.getEntityWorld().getChunkManager().chunkLoadingManager;
        if (player.getChunkFilter() instanceof ChunkFilter.Cylindrical seen && seen.viewDistance() != manager.getViewDistance(player)) sendChunks(player);
    }

    /** Has the game tell a player everything they've achieved again, and every map they look at. */
    static void startNotesOver(ServerPlayerEntity player) {
        PlayerAdvancementTracker notes = player.getAdvancementTracker();
        notes.visibleAdvancements.clear();
        for (PlacedAdvancement root : notes.advancementManager.getRoots()) notes.updatedRoots.add(root);
        notes.dirty = true;
        for (ServerWorld world : player.getEntityWorld().getServer().getWorlds()) {
            for (PersistentState state : persistentStates(world)) {
                if (!(state instanceof MapState map)) continue;
                map.updateTrackers.removeIf(tracker -> tracker.player == player);
                map.updateTrackersByPlayer.values().removeIf(tracker -> tracker.player == player);
            }
        }
    }

    /** What a player can't use again yet, and for how many ticks. */
    static Map<Identifier, Integer> cooldowns(ServerPlayerEntity player) {
        Map<Identifier, Integer> all = new HashMap<>();
        ItemCooldownManager manager = player.getItemCooldownManager();
        manager.entries.forEach((group, entry) -> all.put(group, entry.endTick() - manager.tick));
        return all;
    }

    public static boolean isOperator(ServerPlayerEntity player) {
        return player.getEntityWorld().getServer().getPlayerManager().isOperator(player.getPlayerConfigEntry());
    }

    /** Writes down what a player who's gone had, so they get it when they come back. */
    static void sendHome(MinecraftServer server, ServerPlayerEntity player) {
        StoredSaves.finishCopy();
        server.getPlayerManager().savePlayerData(player);
        player.getStatHandler().save();
        player.getAdvancementTracker().save();
        // Or a mob that was after them would be again.
        player.removalReason = Entity.RemovalReason.UNLOADED_WITH_PLAYER;
    }

    /** Players who left sit on nothing, and nobody sits on something that isn't there. */
    static void fixRiding(MinecraftServer server) {
        for (ServerWorld world : server.getWorlds()) {
            for (Entity e : allEntities(world)) {
                if (e.passengerList.stream().noneMatch(p -> p instanceof ServerPlayerEntity && (p.isRemoved() || p.vehicle != e))) continue;
                e.passengerList = e.passengerList.stream().filter(p -> !(p instanceof ServerPlayerEntity) || !p.isRemoved() && p.vehicle == e)
                        .collect(ImmutableList.toImmutableList());
            }
        }
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (player.vehicle != null && (player.vehicle.isRemoved() || !player.vehicle.passengerList.contains(player))) player.vehicle = null;
        }
    }

    /** The bars at the top of the screen, whoever sees them. */
    static List<ServerBossBar> bossBars(MinecraftServer server) {
        List<ServerBossBar> bars = new ArrayList<>(server.getBossBarManager().getAll());
        for (ServerWorld world : server.getWorlds()) {
            if (world.getEnderDragonFight() != null) bars.add(world.getEnderDragonFight().bossBar);
            for (Raid raid : world.getRaidManager().raids.values()) bars.add(raid.bar);
            for (ServerChunkLoadingManager.EntityTracker tracker : world.getChunkManager().chunkLoadingManager.entityTrackers.values()) {
                if (tracker.entity instanceof WitherEntity wither) bars.add(wither.bossBar);
            }
        }
        return bars;
    }

    /** Who's on a player's locator bar right now. */
    static List<UUID> onLocatorBar(ServerPlayerEntity player) {
        List<UUID> all = new ArrayList<>();
        for (ServerWaypoint waypoint : player.getEntityWorld().waypointHandler.trackers.row(player).keySet()) {
            if (waypoint instanceof Entity e) all.add(e.getUuid());
        }
        return all;
    }

    /**
     * Puts everyone on everyone's locator bar again. A game that hears someone on it moved who it doesn't know closes the
     * world, and that's what happened after a rewind to before a friend came in.
     */
    static void startLocatorBarOver(MinecraftServer server, Set<UUID> known) {
        boolean anyone = false;
        for (ServerWorld world : server.getWorlds()) anyone |= !world.waypointHandler.trackers.isEmpty();
        if (!anyone && known.size() < 2 && server.getPlayerManager().getPlayerList().size() < 2) return;
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) startLocatorBarOver(player, known);
    }

    static void startLocatorBarOver(ServerPlayerEntity player, Set<UUID> known) {
        Set<UUID> all = new HashSet<>(known);
        all.addAll(onLocatorBar(player));
        for (UUID id : all) player.networkHandler.sendPacket(WaypointS2CPacket.untrack(id));
        ServerWaypointHandler handler = player.getEntityWorld().waypointHandler;
        handler.trackers.row(player).clear();
        if (handler.players.contains(player)) handler.updatePlayerPos(player);
    }

    static void sendScoreboard(ServerPlayerEntity player) {
        PlayerManager manager = player.getEntityWorld().getServer().getPlayerManager();
        manager.sendScoreboard(player.getEntityWorld().getServer().getScoreboard(), player);
    }

    /** Everything a player's own game is told about them, whether it changed or not. */
    static List<DataTracker.SerializedEntry<?>> allData(ServerPlayerEntity player) {
        List<DataTracker.SerializedEntry<?>> all = new ArrayList<>();
        for (DataTracker.Entry<?> entry : player.getDataTracker().entries) all.add(entry.toSerialized());
        return all;
    }

    /** @param respawned their game is making a new player, and says so when it's done */
    static void setAlive(ServerPlayNetworkHandler handler, boolean respawned, boolean dead) {
        if (respawned) handler.markRespawned();
        handler.dead = dead;
    }

    public static void forgetTickSchedule(WorldTickScheduler<?> scheduler, ChunkPos pos) {
        scheduler.nextTriggerTickByChunkPos.remove(pos.toLong());
    }

    /** Copies the ticks of a chunk that hasn't come to life yet. */
    static <T> List<Tick<T>> waitingTicks(ChunkTickScheduler<T> scheduler) {
        return scheduler.ticks == null ? List.of() : List.copyOf(scheduler.ticks);
    }

    static <T> @Nullable List<Tick<T>> waiting(ChunkTickScheduler<T> scheduler) {
        return scheduler.ticks;
    }

    /** For a scheduler with nothing in it. */
    static <T> void setWaiting(ChunkTickScheduler<T> scheduler, List<Tick<T>> ticks) {
        scheduler.ticks = new ArrayList<>(ticks);
        // Lithium keeps a list of its own instead, and only misses that something is already in line there.
        if (scheduler.queuedTicks != null) for (Tick<T> tick : ticks) scheduler.queuedTicks.add(OrderedTick.create(tick.type(), tick.pos()));
    }

    public static Object chunkFilter(ServerPlayerEntity player) {
        return player.getChunkFilter();
    }

    public static void setChunkFilter(ServerPlayerEntity player, Object filter) {
        player.setChunkFilter((ChunkFilter) filter);
    }

    public static Copier.Node copySender(ServerPlayNetworkHandler handler) {
        return new Copier.Capture().root(handler.chunkDataSender);
    }

    /** Forgets the block changes a chunk was about to send, so nothing from before the rewind reaches your game. */
    public static void clearBlockUpdates(ServerWorld world, long key) {
        ChunkHolder holder = world.getChunkManager().chunkLoadingManager.currentChunkHolders.get(key);
        if (holder == null) return;
        holder.pendingBlockUpdates = false;
        java.util.Arrays.fill(holder.blockUpdatesBySection, null);
    }

    public static ClientConnection connection(ServerCommonNetworkHandler handler) {
        return handler.connection;
    }

    public static void flush(ServerCommonNetworkHandler handler) {
        handler.connection.flush();
    }

    /** The player won't be timed out for the time the game was frozen. A friend's answer may still be on its way. */
    public static void freshKeepAlive(ServerCommonNetworkHandler handler, boolean yours) {
        handler.lastKeepAliveTime = Util.getMeasuringTimeMs();
        if (yours) handler.waitingForKeepAlive = false;
    }

    /** Remembers which sign of life this connection is waiting for. One it isn't waiting for would close it. */
    public static Runnable keepAlive(ServerCommonNetworkHandler handler) {
        boolean waiting = handler.waitingForKeepAlive;
        long id = handler.keepAliveId, since = handler.lastKeepAliveTime;
        return () -> {
            handler.waitingForKeepAlive = waiting;
            handler.keepAliveId = id;
            handler.lastKeepAliveTime = since;
        };
    }


    // ================================================================ both

    public static void updateTicker(WorldChunk chunk, BlockEntity be) {
        chunk.updateTicker(be);
    }

    public static void removeTicker(WorldChunk chunk, BlockPos pos) {
        chunk.removeBlockEntityTicker(pos);
    }

    public static Queue<?> entries(PacketApplyBatcher batcher) {
        return batcher.entries;
    }

    public static Packet<?> entryPacket(Object entry) {
        return ((PacketApplyBatcher.Entry<?>) entry).packet();
    }

    public static PacketListener entryListener(Object entry) {
        return ((PacketApplyBatcher.Entry<?>) entry).listener();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void add(PacketApplyBatcher batcher, PacketListener listener, Packet<?> packet) {
        ((Queue) batcher.entries).add(new PacketApplyBatcher.Entry(listener, packet));
    }

    /** Waits until everything already handed to this connection's network thread has gone through it. */
    public static void barrier(ClientConnection connection) {
        Channel channel = connection.channel;
        if (channel == null || !channel.isOpen()) return;
        try {
            channel.eventLoop().submit(() -> { }).get();
        } catch (Exception ignored) {
        }
    }


    // ================================================================ blocks and containers

    /** Whether the block can go there. Nothing is placed. */
    public static boolean fits(BlockItem block, ItemPlacementContext spot) {
        if (!spot.canPlace()) return false;
        ItemPlacementContext last = block.getPlacementContext(spot);
        return last != null && block.getPlacementState(last) != null;
    }

    /** Where a lily pad would go. */
    public static BlockHitResult onWater(World world, PlayerEntity player) {
        BlockHitResult water = Item.raycast(world, player, RaycastContext.FluidHandling.SOURCE_ONLY);
        return water.withBlockPos(water.getBlockPos().up());
    }

    /** Null for a horse's, which has no type of its own. */
    public static @Nullable ScreenHandlerType<?> containerType(ScreenHandler handler) {
        return handler.type;
    }

    // ---- things the world keeps in odd places

    static List<?> spawners(ServerWorld world) {
        return world.spawners;
    }

    static void setTime(ServerWorld world, long time) {
        world.worldProperties.setTime(time);
    }

    static void force(ServerWorld world, LongSet then) {
        LongSet now = new LongOpenHashSet(world.getForcedChunks());
        // The world's own way would wait for each of them to be read.
        for (long chunk : now) if (!then.contains(chunk)) world.getChunkManager().setChunkForced(new ChunkPos(chunk), false);
        for (long chunk : then) if (!now.contains(chunk)) world.getChunkManager().setChunkForced(new ChunkPos(chunk), true);
    }

    /** The ones a datapack only made after the save. The world doesn't know them anymore, and would never write them down. */
    static void forgetStorages(MinecraftServer server) {
        List<PersistentState> known = persistentStates(server.getOverworld());
        server.getDataCommandStorage().storages.values().removeIf(storage -> !known.contains(storage));
    }

    public static Object worldOf(PointOfInterestStorage storage) {
        return storage.world;
    }

    /** Beds and workstations of one chunk that are in use, with the number of spots left. */
    public static void placesTaken(PointOfInterestStorage storage, ChunkPos chunk, ServerWorld world, Map<BlockPos, Integer> out) {
        for (int y = world.getBottomSectionCoord(); y <= world.getTopSectionCoord(); y++) {
            Optional<PointOfInterestSet> set = storage.loadedElements.get(ChunkSectionPos.asLong(chunk.x, y, chunk.z));
            if (set != null && set.isPresent()) placesTaken(set.get(), out);
        }
    }

    private static void placesTaken(PointOfInterestSet set, Map<BlockPos, Integer> out) {
        for (PointOfInterest place : set.pointsOfInterestByPos.values()) {
            if (place.isOccupied()) out.put(place.getPos(), place.freeTickets);
        }
    }

    /** All of them that are loaded. Fills {@code known} with the chunks it looked at. */
    public static void allPlacesTaken(ServerWorld world, LongSet known, Map<BlockPos, Integer> out) {
        PointOfInterestStorage storage = world.getPointOfInterestStorage();
        known.addAll(storage.loadedChunks);
        for (Optional<PointOfInterestSet> set : storage.loadedElements.values()) set.ifPresent(s -> placesTaken(s, out));
    }

    public static void restorePlaces(ServerWorld world, LongSet known, Map<BlockPos, Integer> taken) {
        for (var entry : world.getPointOfInterestStorage().loadedElements.long2ObjectEntrySet()) {
            Optional<PointOfInterestSet> set = entry.getValue();
            long key = entry.getLongKey();
            if (set.isEmpty() || !known.contains(ChunkPos.toLong(ChunkSectionPos.unpackX(key), ChunkSectionPos.unpackZ(key)))) continue;
            for (PointOfInterest place : List.copyOf(set.get().pointsOfInterestByPos.values())) {
                int want = taken.getOrDefault(place.getPos(), place.getType().value().ticketCount());
                if (place.freeTickets == want) continue;
                place.freeTickets = want;
                place.updateListener.run();
            }
        }
    }

    public static List<RedstoneTorchBlock.BurnoutEntry> burnouts(ServerWorld world) {
        List<RedstoneTorchBlock.BurnoutEntry> now = RedstoneTorchBlock.BURNOUT_MAP.get(world);
        return now == null ? List.of() : List.copyOf(now);
    }

    public static void setBurnouts(ServerWorld world, List<RedstoneTorchBlock.BurnoutEntry> burnouts) {
        RedstoneTorchBlock.BURNOUT_MAP.put(world, new ArrayList<>(burnouts));
    }

    public static Map<PersistentStateType<?>, Optional<PersistentState>> states(ServerWorld world) {
        return world.getPersistentStateManager().loadedStates;
    }

    /** Stopwatches count real time. This keeps them from counting the last {@code ms} of it. Server thread. */
    public static void shiftStopwatches(MinecraftServer server, long ms) {
        server.getStopwatchPersistentState().stopwatches.replaceAll((id, s) -> new Stopwatch(s.creationTime() + ms, s.accumulatedElapsedTime()));
    }

    /** Has every stopwatch count from now, on top of what it had when the world's files were read. Server thread. */
    public static void startStopwatches(MinecraftServer server) {
        long now = StopwatchPersistentState.getTimeMs();
        server.getStopwatchPersistentState().stopwatches.replaceAll((id, s) -> new Stopwatch(now, s.accumulatedElapsedTime()));
    }

    // ---- opening the worlds of a running server again

    /** Whether someone has typed something into the console, and it hasn't happened yet. */
    public static boolean commandWaits(MinecraftServer server) {
        return server instanceof MinecraftDedicatedServer dedicated && !dedicated.commandQueue.isEmpty();
    }

    /**
     * Server thread: someone who was told to leave does so right now. Usually that's up to the next tick, but the world may be
     * about to go back to where they weren't in it.
     */
    public static void takeOut(ServerPlayerEntity player, Text why) {
        MinecraftServer server = player.getEntityWorld().getServer();
        ClientConnection connection = player.networkHandler.connection;
        // It closes by itself once they've been told why.
        long until = System.nanoTime() + 500_000_000L;
        while (connection.isOpen() && System.nanoTime() < until) {
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        connection.disconnect(why);
        server.getNetworkIo().getConnections().remove(connection);
        if (server.getPlayerManager().getPlayerList().contains(player)) connection.handleDisconnection();
    }

    /** Whether someone turned off saving with a command. Usually that's a program that copies the world's files. */
    public static boolean savingOff(MinecraftServer server) {
        for (ServerWorld world : server.getWorlds()) if (world.savingDisabled) return true;
        return false;
    }

    public static boolean stillWriting(MinecraftServer server) {
        for (ServerWorld world : server.getWorlds()) if (world.getChunkManager().chunkLoadingManager.shouldDelayShutdown()) return true;
        return false;
    }

    /** One step of what the game does with every chunk before it closes a world. */
    public static void closeChunks(MinecraftServer server) {
        server.tickStartTimeNanos = Util.getMeasuringTimeNano() + 1_000_000;
        for (ServerWorld world : server.getWorlds()) {
            world.getChunkManager().shutdown();
            world.getChunkManager().tick(() -> true, false);
        }
        server.runTasksTillTickEnd();
    }

    /** Everything the server itself remembers of its worlds, now that they're closed. */
    public static void forgetWorlds(MinecraftServer server) {
        server.worlds.clear();
        ServerScoreboard scores = server.getScoreboard();
        scores.objectives.clear();
        scores.objectivesByCriterion.clear();
        scores.scores.clear();
        scores.objectiveSlots.clear();
        scores.teams.clear();
        scores.teamsByScoreHolder.clear();
        scores.syncableObjectives.clear();
        server.getBossBarManager().commandBossBars.clear();
        server.getStructureTemplateManager().templates.clear();
        PlayerManager players = server.getPlayerManager();
        players.statisticsMap.clear();
        players.advancementTrackers.clear();
    }

    /** What's in level.dat, now that it's another one. */
    public static void readProperties(MinecraftServer server) throws IOException {
        SaveProperties before = server.saveProperties;
        server.saveProperties = LevelStorage.parseSaveProperties(server.session.readLevelProperties(), before.getDataConfiguration(),
                server.getRegistryManager().getOrThrow(RegistryKeys.DIMENSION), server.getRegistryManager()).properties();
        // That's up to the server's settings, and not the world's.
        server.saveProperties.setGameMode(before.getGameMode());
    }

    public static void loadWorlds(MinecraftServer server) {
        Difficulty was = server.saveProperties.getDifficulty();
        server.loadWorld();
        // A server starts with the one in its settings, but this isn't a start.
        server.setDifficulty(was, true);
    }

    /** The random numbers behind ids the game makes up on its own. */
    public static Object idRandom() {
        return MathHelper.RANDOM;
    }

    /** The list of all advancements, which every player's progress points at. It's big and never changes. */
    public static Set<Object> playerSkips(ServerPlayerEntity player) {
        Set<Object> skip = Collections.newSetFromMap(new IdentityHashMap<>());
        skip.add(player.getAdvancementTracker().advancementManager);
        return skip;
    }

    /**
     * Once an advancement is earned, the game stops watching for it. After its progress is put back it has to watch
     * again, or it could never be earned a second time.
     */
    public static void watchAdvancements(MinecraftServer server, ServerPlayerEntity player) {
        player.getAdvancementTracker().clearCriteria();
        player.getAdvancementTracker().beginTrackingAllAdvancements(server.getAdvancementLoader());
    }

    // ---- keeping chunks loaded

    /** Every chunk that's loaded because a player is near, and how strongly. */
    static it.unimi.dsi.fastutil.longs.Long2IntMap loadedForPlayers(ServerWorld world) {
        it.unimi.dsi.fastutil.longs.Long2IntMap out = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        for (var entry : world.getChunkManager().ticketManager.tickets.long2ObjectEntrySet()) {
            for (ChunkTicket ticket : entry.getValue()) {
                if (ticket.getType() == ChunkTicketType.PLAYER_LOADING) out.put(entry.getLongKey(), ticket.getLevel());
            }
        }
        return out;
    }

    static void keep(ServerWorld world, long chunk, ChunkTicketType type, int level) {
        world.getChunkManager().ticketManager.addTicket(chunk, new ChunkTicket(type, level));
    }

    static void letGo(ServerWorld world, long chunk, ChunkTicketType type, int level) {
        world.getChunkManager().ticketManager.removeTicket(chunk, new ChunkTicket(type, level));
    }

    // ---- comparing chunks

    /**
     * Whether two bits of a chunk are stored exactly the same way, which takes no time to see. If not, they may still
     * hold the same blocks. A chunk that the game sent twice is always stored alike.
     */
    static boolean storedAlike(ReadableContainer<?> one, ReadableContainer<?> two) {
        if (!(one instanceof PalettedContainer<?> x) || !(two instanceof PalettedContainer<?> y)) return false;
        PalettedContainer.Data<?> a = x.data, b = y.data;
        int size = a.palette().getSize();
        if (size != b.palette().getSize() || a.storage().getElementBits() != b.storage().getElementBits()
                || !java.util.Arrays.equals(a.storage().getData(), b.storage().getData())) return false;
        // The largest kind lists every block there is, and is the same everywhere.
        if (size > 4096) return a.palette().getClass() == b.palette().getClass();
        for (int i = 0; i < size; i++) if (a.palette().get(i) != b.palette().get(i)) return false;
        return true;
    }

    // ---- the world's files

    /** Starts reading a chunk without waiting for it, unless it's here already. */
    public static void startLoading(ServerWorld world, int x, int z) {
        if (world.getChunkManager().getWorldChunk(x, z) == null) world.getChunkManager().getChunkFuture(x, z, ChunkStatus.FULL, true);
    }

    /** Every loaded chunk the files don't have the latest version of. Beds and other points of interest are written right away. */
    public static List<WorldChunk> unwrittenChunks(MinecraftServer server) {
        List<WorldChunk> out = new ArrayList<>();
        for (ServerWorld world : server.getWorlds()) {
            ServerChunkLoadingManager manager = world.getChunkManager().chunkLoadingManager;
            for (ChunkHolder holder : manager.chunkHolders.values()) {
                if (!holder.isAccessible() || !(holder.getLatest() instanceof WorldChunk chunk)) continue;
                manager.pointOfInterestStorage.saveChunk(chunk.getPos());
                if (chunk.needsSaving()) out.add(chunk);
            }
        }
        return out;
    }

    public static void writeChunk(WorldChunk chunk) {
        ((ServerWorld) chunk.getWorld()).getChunkManager().chunkLoadingManager.save(chunk);
    }

    /**
     * Whether a chunk could change next tick without one of its blocks changing first: a furnace or hopper is working in
     * it or right next to it, or a player can reach a chest in it.
     */
    public static boolean changesByItself(WorldChunk chunk) {
        ServerWorld world = (ServerWorld) chunk.getWorld();
        ChunkPos pos = chunk.getPos();
        if (chunk.getBlockEntities().isEmpty() || !world.shouldTickBlocksInChunk(pos.toLong())) return false;
        for (ServerPlayerEntity p : world.getPlayers()) if (p.getChunkPos().getChebyshevDistance(pos) <= 2) return true;
        for (int x = pos.x - 1; x <= pos.x + 1; x++) {
            for (int z = pos.z - 1; z <= pos.z + 1; z++) {
                WorldChunk c = x == pos.x && z == pos.z ? chunk : world.getChunkManager().getWorldChunk(x, z);
                if (c != null && !c.blockEntityTickers.isEmpty()) return true;
            }
        }
        return false;
    }

    /** Whether flowing water, a repeater or anything else on a timer goes off in this chunk next tick. */
    public static boolean timerGoesOff(WorldChunk chunk) {
        ServerWorld world = (ServerWorld) chunk.getWorld();
        long key = chunk.getPos().toLong();
        long next = world.getTime() + 1;
        return goesOff(world.getBlockTickScheduler(), key, next) || goesOff(world.getFluidTickScheduler(), key, next);
    }

    private static boolean goesOff(WorldTickScheduler<?> timers, long key, long next) {
        return timers.nextTriggerTickByChunkPos.containsKey(key) && timers.nextTriggerTickByChunkPos.get(key) <= next;
    }

    /** Done once everything the game has handed over so far is really in the world's files. */
    public static CompletableFuture<Void> filesWritten(MinecraftServer server) {
        List<CompletableFuture<?>> pending = new ArrayList<>();
        for (ServerWorld world : server.getWorlds()) {
            ServerChunkLoadingManager manager = world.getChunkManager().chunkLoadingManager;
            pending.add(manager.completeAll(false));
            pending.add(manager.pointOfInterestStorage.storageAccess.completeAll(false));
            if (world.entityManager.dataAccess instanceof EntityChunkDataAccess entities) {
                pending.add(entities.storage.completeAll(false));
            }
            pending.add(world.getPersistentStateManager().savingFuture);
        }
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
            heard[2 * i] = all.get(i).charged;
            heard[2 * i + 1] = all.get(i).loaded;
        }
        return heard;
    }

    static void setCrossbows(boolean[] heard) {
        List<CrossbowItem> all = allCrossbows();
        for (int i = 0; i < all.size(); i++) {
            all.get(i).charged = heard[2 * i];
            all.get(i).loaded = heard[2 * i + 1];
        }
    }

    /** Other mods have some of their own. */
    private static List<CrossbowItem> allCrossbows() {
        List<CrossbowItem> all = new ArrayList<>();
        for (Item item : Registries.ITEM) if (item instanceof CrossbowItem crossbow) all.add(crossbow);
        return all;
    }

    WorldAccess() {
    }
}
