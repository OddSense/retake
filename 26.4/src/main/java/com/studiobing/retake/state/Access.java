package com.studiobing.retake.state;

import com.google.common.collect.ImmutableList;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import com.studiobing.retake.CinematicCursor;
import com.studiobing.retake.copy.Copier;
import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.BiomeAmbientSoundsHandler;
import net.minecraft.client.resources.sounds.RidingEntitySoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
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
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.Stopwatch;
import net.minecraft.world.Stopwatches;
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
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.LidBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.jspecify.annotations.Nullable;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.sdl.SDLVideo;

import java.nio.FloatBuffer;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Small doors into private game fields, opened by the access widener ({@code retake.accesswidener}). Kept in one place
 * so the rest of the code reads like plain logic.
 */
public final class Access {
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
        } else if (world instanceof ClientLevel cw) {
            skip.add(cw.tickingEntities);
            skip.add(cw.entityStorage);
            skip.add(cw.players);
            skip.add(cw.dragonParts);
            skip.add(cw.tintCaches);
        }
        skip.remove(null);
        return skip;
    }

    public static Set<Object> networkSkips(ClientPacketListener handler) {
        return Collections.newSetFromMap(new IdentityHashMap<>());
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
     * Waits (pumping the server's own work queue) until the entities of every listed chunk have been read. Also waits
     * a moment for the chunks to be in use again. Entities put into one that isn't yet would show up on screen a bit later.
     */
    public static void waitForEntities(ServerLevel world, LongSet chunks) {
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
        player.level().getChunkSource().chunkMap.updateChunkTracking(player);
        return waiting;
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

    /** Writes down what a player who's gone had, so they get it when they come back. */
    static void sendHome(MinecraftServer server, ServerPlayer player) {
        // What they rode and threw is still in the world, and mustn't come back with them a second time.
        player.vehicle = null;
        player.passengers = ImmutableList.of();
        player.getEnderPearls().clear();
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

    // ================================================================ your game

    public static void setPaused(Minecraft client, boolean paused) {
        client.pause = paused;
    }

    public static int itemUseCooldown(Minecraft c) {
        return c.rightClickDelay;
    }

    public static void setItemUseCooldown(Minecraft c, int v) {
        c.rightClickDelay = v;
    }

    public static int attackCooldown(Minecraft c) {
        return c.missTime;
    }

    public static void setAttackCooldown(Minecraft c, int v) {
        c.missTime = v;
    }

    public static int trackingTick(Minecraft c) {
        return c.fpsPieRenderTicks;
    }

    public static void setTrackingTick(Minecraft c, int v) {
        c.fpsPieRenderTicks = v;
    }

    public static long uptimeInTicks(Minecraft c) {
        return c.clientTickCount;
    }

    public static void setUptimeInTicks(Minecraft c, long v) {
        c.clientTickCount = v;
    }

    /** Whether the key is physically down, even while the game is held and every key reads as up. */
    public static boolean reallyPressed(KeyMapping key) {
        return key.isDown;
    }

    /** Keys pressed while a screen was open aren't counted as held. This catches one up with the keyboard. */
    public static void catchUp(Minecraft client, KeyMapping key) {
        if (key.key.getType() == InputConstants.Type.KEYBOARD) {
            key.isDown = InputConstants.isKeyDown(key.key.getValue());
        }
    }

    // ---- placing blocks

    public static boolean boundTo(KeyMapping key, InputConstants.Key button) {
        return key.key.equals(button);
    }

    /** How often a key was pressed since the last tick. */
    public static int presses(KeyMapping key) {
        return key.clickCount;
    }

    public static void forgetPresses(KeyMapping key) {
        key.clickCount = 0;
    }

    /** Looks up what's in the crosshair again, for the picture that's on screen. */
    public static void aim(Minecraft client) {
        client.pick(client.getDeltaTracker().getGameTimeDeltaPartialTick(false));
    }

    /** What the game does for a right-click, for what's in the crosshair. */
    public static void use(Minecraft client) {
        client.startUseItem();
    }

    /**
     * Tells the world where you look, which it only hears once a tick otherwise. Stairs and the like go by that, and
     * would turn around after a moment.
     */
    public static void tellView(LocalPlayer player) {
        float yaw = player.getYRot(), pitch = player.getXRot();
        if (yaw == player.yRotLast && pitch == player.xRotLast) return;
        player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround(), player.horizontalCollision));
        player.yRotLast = yaw;
        player.xRotLast = pitch;
    }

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

    // ---- screens and the cursor

    /** Everything a screen shows, listed four ways. Slots of a container are in groups, listed once more. */
    @SuppressWarnings("unchecked")
    private static List<Object>[] widgetLists(Screen screen) {
        List<?> slots = screen instanceof AbstractContainerScreen<?> c ? c.slotGroups : new ArrayList<>();
        return new List[]{screen.renderables, screen.children, screen.narratables, screen.updatables, slots};
    }

    /** Moving through slots with the keys: the item in hand glides after, timed with the real clock. */
    public record Gliding(boolean started, float x, float y, long movedAt, long keyAt) {
    }

    public static @Nullable Gliding gliding(@Nullable Screen screen) {
        return screen instanceof AbstractContainerScreen<?> s
                ? new Gliding(s.carriedItemAnimStarted, s.carriedItemAnimX, s.carriedItemAnimY, s.carriedItemAnimTime, s.lastKeyPressTime) : null;
    }

    public static void setGliding(@Nullable Screen screen, @Nullable Gliding g) {
        if (g == null || !(screen instanceof AbstractContainerScreen<?> s)) return;
        s.carriedItemAnimStarted = g.started;
        s.carriedItemAnimX = g.x;
        s.carriedItemAnimY = g.y;
        s.carriedItemAnimTime = g.movedAt;
        s.lastKeyPressTime = g.keyAt;
    }

    public static void shiftScreen(@Nullable Screen screen, long ms) {
        if (!(screen instanceof AbstractContainerScreen<?> s)) return;
        s.carriedItemAnimTime += ms;
        s.lastKeyPressTime += ms;
    }

    public static List<List<Object>> widgets(Screen screen) {
        List<List<Object>> out = new ArrayList<>();
        for (List<Object> list : widgetLists(screen)) out.add(List.copyOf(list));
        return out;
    }

    public static void setWidgets(Screen screen, List<List<Object>> widgets) {
        List<Object>[] lists = widgetLists(screen);
        for (int i = 0; i < lists.length; i++) {
            lists[i].clear();
            lists[i].addAll(widgets.get(i));
        }
    }

    public static @Nullable String creativeTab() {
        return String.valueOf(BuiltInRegistries.CREATIVE_MODE_TAB.getKey(CreativeModeInventoryScreen.selectedTab));
    }

    public static void setCreativeTab(@Nullable Identifier id) {
        CreativeModeTab tab = id == null ? null : BuiltInRegistries.CREATIVE_MODE_TAB.getValue(id);
        if (tab != null) CreativeModeInventoryScreen.selectedTab = tab;
    }

    public static float creativeScroll(CreativeModeInventoryScreen screen) {
        return screen.scrollOffs;
    }

    public static String creativeSearch(CreativeModeInventoryScreen screen) {
        return screen.searchBox == null ? "" : screen.searchBox.getValue();
    }

    public static void setCreative(CreativeModeInventoryScreen screen, @Nullable String search, float scroll) {
        if (search != null && !search.isEmpty() && CreativeModeInventoryScreen.selectedTab.getType() == CreativeModeTab.Type.SEARCH) {
            screen.searchBox.setValue(search);
            screen.refreshSearchResults();
        }
        screen.scrollOffs = scroll;
        screen.getMenu().scrollTo(scroll);
    }

    public static int bookPage(BookViewScreen screen) {
        return screen.currentPage;
    }

    public static String chatText(ChatScreen screen) {
        return screen.input.getValue();
    }

    /** Null for a horse's, which has no type of its own. */
    public static @Nullable MenuType<?> containerType(AbstractContainerMenu handler) {
        return handler.menuType;
    }

    /** Opens a chest's lid all the way at once, and its other half's. */
    public static void raiseLid(ClientLevel world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        raise(world, pos);
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            raise(world, pos.relative(ChestBlock.getConnectedDirection(state)));
        }
    }

    private static void raise(ClientLevel world, BlockPos pos) {
        BlockEntity be = world.getBlockEntity(pos);
        if (be instanceof LidBlockEntity || be instanceof ShulkerBoxBlockEntity) raise(world, pos, be);
    }

    @SuppressWarnings("unchecked")
    private static <T extends BlockEntity> void raise(ClientLevel world, BlockPos pos, T be) {
        BlockState state = world.getBlockState(pos);
        BlockEntityTicker<T> ticker = state.getTicker(world, (BlockEntityType<T>) be.getType());
        if (ticker == null) return;
        be.triggerEvent(1, 1);
        for (int i = 0; i < 20; i++) ticker.tick(world, pos, state, be);
    }

    public static void setCursor(Minecraft client, double x, double y) {
        client.mouseHandler.xpos = x;
        client.mouseHandler.ypos = y;
    }

    /**
     * Leaves out how far the mouse moved in the last {@code millis}, while the picture stood still. Otherwise all of it
     * would arrive with the next frame, and your view would leap.
     */
    public static void leaveOutMouse(Minecraft client, long millis) {
        MouseHandler mouse = client.mouseHandler;
        double x = mouse.accumulatedDX, y = mouse.accumulatedDY;
        askForInput(client);
        mouse.accumulatedDX = x;
        mouse.accumulatedDY = y;
        mouse.lastHandleMovementTime += millis / 1000.0;
    }

    /** What the game does between two frames anyway: hands out every key press and mouse movement since the last time. */
    private static void askForInput(Minecraft client) {
        com.mojang.blaze3d.systems.RenderSystem.pollEvents(client.sdlEventHandler);
    }

    public static double cursorX(MouseHandler mouse) {
        return mouse.xpos;
    }

    public static double cursorY(MouseHandler mouse) {
        return mouse.ypos;
    }

    public static void moveCursor(Minecraft client, double x, double y) {
        CinematicCursor.startOver(client);
        setCursor(client, x, y);
        client.mouseHandler.cursorEntered(); // or the jump would count as you moving the mouse
        InputConstants.releaseMouse(client.getWindow(), x, y);
    }

    /** Hides or shows the cursor without the game knowing. */
    public static void showCursor(Minecraft client, boolean show) {
        SDLMouse.SDL_SetWindowRelativeMouseMode(client.getWindow().handle(), !show);
    }

    /** The game's own cursor goes to {@code x, y}, as if the mouse had moved it there. */
    public static void glideCursor(MouseHandler mouse, double x, double y) {
        mouse.accumulatedDX += x - mouse.xpos;
        mouse.accumulatedDY += y - mouse.ypos;
        mouse.xpos = x;
        mouse.ypos = y;
    }

    /** When the game last looked at how far the mouse went, in seconds. */
    public static double lastMouseTime(MouseHandler mouse) {
        return mouse.lastHandleMovementTime;
    }

    /** Hides the system's cursor, but the mouse still goes where that would be. */
    public static void hidePointer(Minecraft client) {
        SDLMouse.SDL_HideCursor();
    }

    public static void showPointer(Minecraft client) {
        // The game hides it by itself while you use the keyboard.
        if (!client.mouseHandler.cursorHidden) SDLMouse.SDL_ShowCursor();
    }

    public static boolean pointerInWindow(Minecraft client) {
        return SDLMouse.SDL_GetMouseFocus() == client.getWindow().handle();
    }

    /** The name of the shape the cursor has, like "pointing_hand" over a button. */
    public static String pointerShape(Minecraft client) {
        return client.getWindow().currentCursor.toString();
    }

    /** How many pixels there are to one of what the mouse is measured in. On a Mac that's often two, elsewhere always one. */
    public static double pixelsPerPoint(Minecraft client) {
        Window window = client.getWindow();
        return window.getWidth() / (double) Math.max(1, window.getScreenWidth());
    }

    /** How much bigger the system draws its cursor than on a plain old screen. */
    public static double pointerScale(Minecraft client) {
        return Util.getPlatform() == Util.OS.OSX ? pixelsPerPoint(client) : SDLVideo.SDL_GetWindowDisplayScale(client.getWindow().handle());
    }

    public static float loadProgress(LevelLoadingScreen screen) {
        return screen.loadTracker.serverProgress();
    }

    /** After joining, the hand comes up, the held item's name shows and the view rises to eye height. Skips all of that. */
    public static void settle(Minecraft client) {
        FirstPersonHandsAndItems hands = client.player.firstPersonHandsAndItems();
        hands.mainHandItem = client.player.getMainHandItem();
        hands.offHandItem = client.player.getOffhandItem();
        float raised = client.player.isHandsBusy() ? 0 : 1;
        hands.mainHandHeight = hands.oMainHandHeight = raised;
        hands.offHandHeight = hands.oOffHandHeight = raised;
        client.gui.hud.lastToolHighlight = client.player.getInventory().getSelectedItem();
        client.gui.hud.toolHighlightTimer = 0;
        for (int i = 0; i < 40; i++) client.gameRenderer.mainCamera().tick();
    }

    /** Counts a key or a mouse button as just pressed, except for the ones in {@code not}. */
    public static void press(InputConstants.Key button, KeyMapping[] not) {
        for (KeyMapping key : KeyMapping.ALL.values()) {
            if (key.key.equals(button) && !List.of(not).contains(key)) key.clickCount++;
        }
    }

    public static void clearKeyPresses() {
        for (KeyMapping k : KeyMapping.ALL.values()) k.clickCount = 0;
    }

    // ---- the chunk map: a ring of chunk slots around the player

    public static Object chunkMap(ClientChunkCache manager) {
        return manager.storage;
    }

    public static LongSet chunksOnScreen(ClientLevel world) {
        LongSet out = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        AtomicReferenceArray<LevelChunk> chunks = world.getChunkSource().storage.chunks;
        for (int i = 0; i < chunks.length(); i++) {
            LevelChunk chunk = chunks.get(i);
            if (chunk != null) out.add(chunk.getPos().pack());
        }
        return out;
    }

    // ---- things the world keeps in odd places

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

    private static ClientChunkCache.Storage map(Object m) {
        return (ClientChunkCache.Storage) m;
    }

    public static AtomicReferenceArray<LevelChunk> mapChunks(Object m) {
        return map(m).chunks;
    }

    public static int mapCenterX(Object m) {
        return map(m).viewCenterX;
    }

    public static int mapCenterZ(Object m) {
        return map(m).viewCenterZ;
    }

    public static int mapRadius(Object m) {
        return map(m).chunkRadius;
    }

    public static boolean mapInRadius(Object m, int x, int z) {
        return map(m).inRange(x, z);
    }

    public static int mapIndex(Object m, int x, int z) {
        return map(m).getIndex(x, z);
    }

    public static void mapSet(Object m, int index, LevelChunk chunk) {
        map(m).replace(index, chunk);
    }

    public static void mapUnload(Object m, int index, LevelChunk chunk) {
        map(m).drop(index, chunk);
    }

    // ---- drawing

    /** The flicker of torch light. */
    public static LightmapRenderStateExtractor lightmap(GameRenderer renderer) {
        return renderer.lightmapRenderStateExtractor;
    }

    /**
     * A falling block that landed stays drawn for a moment, until its chunk is drawn again. Those are from before the
     * rewind, so they have to go. The rewind draws the chunks again itself.
     */
    public static void forgetLandedBlocks(Minecraft client) {
        client.levelExtractor.transientBlockQueue.clear();
        client.levelRenderer.transientBlocks.clear();
        client.levelRenderer.transientBlockRemovalQueue.clear();
    }

    public static Object[] mouseSmoothers(MouseHandler mouse) {
        return new Object[]{mouse.smoothTurnX, mouse.smoothTurnY};
    }

    public static List<Object> animators(AtlasManager atlases) {
        List<Object> out = new ArrayList<>();
        for (AtlasManager.AtlasEntry entry : atlases.atlasByTexture.values()) out.addAll(entry.atlas().animatedTexturesStates);
        return out;
    }

    /** Sends every animated texture's current frame to the graphics card, so the frozen frame shows the saved ones. */
    public static void reuploadAnimations(AtlasManager atlases) {
        for (AtlasManager.AtlasEntry entry : atlases.atlasByTexture.values()) {
            TextureAtlas atlas = entry.atlas();
            if (atlas.animatedTexturesStates.isEmpty()) continue;
            List<Boolean> before = new ArrayList<>();
            for (SpriteContents.AnimationState a : atlas.animatedTexturesStates) {
                before.add(a.isDirty);
                a.isDirty = true;
            }
            atlas.uploadAnimationFrames();
            for (int i = 0; i < atlas.animatedTexturesStates.size(); i++) atlas.animatedTexturesStates.get(i).isDirty = before.get(i);
        }
    }

    /** Every compass and clock needle state the game made (they wobble toward their target over time). */
    private static final Set<Object> NEEDLES = Collections.newSetFromMap(new WeakHashMap<>());

    public static synchronized void trackNeedle(Object needle) {
        NEEDLES.add(needle);
    }

    public static synchronized List<Object> needles() {
        return new ArrayList<>(NEEDLES);
    }

    public static List<SectionRenderDispatcher.RenderSection> builtChunks(LevelRenderer r) {
        if (r.viewArea == null) return List.of();
        List<SectionRenderDispatcher.RenderSection> out = new ArrayList<>(r.viewArea.size());
        r.viewArea.sections.forEach(out::add); // not its iterator, which leaves out the last one
        return out;
    }

    public static long fadeStart(SectionRenderDispatcher.RenderSection built) {
        return built.uploadedTime;
    }

    public static void setFadeStart(SectionRenderDispatcher.RenderSection built, long t) {
        built.uploadedTime = t;
    }

    /**
     * The renderer only hears about a chunk once, when it arrives. After it was started over for another dimension, it
     * has to hear about all of them again, or nothing would be drawn.
     */
    public static void announceChunks(ClientLevel world) {
        ClientChunkCache.Storage map = world.getChunkSource().storage;
        for (int i = 0; i < map.chunks.length(); i++) {
            LevelChunk chunk = map.chunks.get(i);
            if (chunk != null) map.onChunkAdded(chunk);
        }
    }

    /** Shows another world, the way the game does it when you go through a portal. */
    public static void showWorld(Minecraft client, ClientLevel world) {
        client.getConnection().level = world;
        client.setLevel(world);
    }

    /** Whether every changed chunk is drawn: none waiting, none being worked on, and none waiting to be handed to the graphics card. */
    public static boolean terrainReady(LevelRenderer r) {
        if (!r.hasRenderedAllSections()) return false;
        SectionOcclusionGraph graph = r.sectionOcclusionGraph();
        if (graph.viewArea != null && (graph.needsFullUpdate || graph.fullUpdateTask != null && !graph.fullUpdateTask.isDone())) return false;
        SectionRenderDispatcher builder = r.sectionRenderDispatcher();
        if (builder == null) return true;
        if (builder.bufferPool.freeBuffers.remainingCapacity() > 0) return false;
        builder.lock();
        try {
            for (SectionRenderDispatcher.SectionUberBuffers b : builder.chunkUberBuffers.values()) {
                if (!b.vertexBuffer().stagedAllocations.isEmpty() || !b.indexBuffer().stagedAllocations.isEmpty()) return false;
            }
        } finally {
            builder.unlock();
        }
        return true;
    }

    /**
     * Waits until the graphics card has drawn everything it was asked to. Frames that aren't shown are only handed to it
     * along with the next one that is, so without this it had to work through all of them right after the jump, and the
     * picture stood still a second time.
     */
    public static void finishDrawing() {
        // Handing over work waits for whatever was handed over before it, in OpenGL and Vulkan alike.
        com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().submit();
    }

    // ---- sound

    public static SoundEngine soundSystem(SoundManager manager) {
        return manager.soundEngine;
    }

    public static boolean started(SoundEngine system) {
        return system.loaded;
    }

    public static Map<SoundInstance, ChannelHandle> sources(SoundEngine system) {
        return system.instanceToChannel;
    }

    public static net.minecraft.client.sounds.ChannelAccess channel(SoundEngine system) {
        return system.channelAccess;
    }

    public static SoundEngineExecutor soundExecutor(SoundEngine system) {
        return system.executor;
    }

    public static com.mojang.blaze3d.audio.Channel source(ChannelHandle manager) {
        return manager.channel;
    }

    public static Object[] soundCollections(SoundEngine s) {
        return new Object[]{s.tickingSounds, s.queuedSounds, s.soundDeleteTime, s.queuedTickableSounds, s.instanceBySource, s.gainBySource};
    }

    /** What's faded out right now, by kind of sound. Everything else is at full volume. */
    public static Object2FloatMap<SoundSource> volumes(SoundEngine s) {
        return s.gainBySource;
    }

    public static Map<SoundInstance, Integer> soundEnds(SoundEngine s) {
        return s.soundDeleteTime;
    }

    /** Sounds that are still to come, and in which tick. */
    public static Map<SoundInstance, Integer> soundsLater(SoundEngine s) {
        return s.queuedSounds;
    }

    public static List<TickableSoundInstance> soundsNextTick(SoundEngine s) {
        return s.queuedTickableSounds;
    }

    public static int soundTicks(SoundEngine s) {
        return s.tickCount;
    }

    public static void setSound(AbstractSoundInstance instance, Sound sound) {
        instance.sound = sound;
    }

    public static @Nullable SoundInstance song(MusicManager music) {
        return music.currentMusic;
    }

    public static float musicVolume(MusicManager music) {
        return music.currentGain;
    }

    public static int nextSong(MusicManager music) {
        return music.nextSongDelay;
    }

    public static boolean songShown(MusicManager music) {
        return music.toastShown;
    }

    public static void setMusic(MusicManager music, @Nullable SoundInstance song, float volume, int nextSong, boolean shown) {
        music.currentMusic = song;
        music.currentGain = volume;
        // While a song plays there's no next one yet. If it couldn't be brought back, the game would wait forever.
        music.nextSongDelay = song == null && nextSong == Integer.MAX_VALUE ? 100 : nextSong;
        music.toastShown = shown;
    }

    public static Map<BlockPos, SoundInstance> jukeboxSongs(ClientLevel world) {
        return world.levelEventHandler.playingJukeboxSongs;
    }

    /** So taking the disc out stops it, and parrots nearby go on dancing. */
    public static void jukeboxPlays(ClientLevel world, BlockPos pos, SoundInstance song) {
        world.levelEventHandler.playingJukeboxSongs.put(pos, song);
        world.levelEventHandler.notifyNearbyEntities(world, pos, true);
    }

    public static void stillRiding(LocalPlayer player, RidingEntitySoundInstance sound) {
        player.ridingSoundId = sound.ridingSoundId;
    }

    public static void setUnderwater(LocalPlayer player, boolean underwater) {
        player.wasUnderwater = underwater;
    }

    public static @Nullable BiomeAmbientSoundsHandler biomeSounds(LocalPlayer player) {
        for (Object o : player.ambientSoundHandlers) if (o instanceof BiomeAmbientSoundsHandler b) return b;
        return null;
    }

    public static Map<Holder<SoundEvent>, BiomeAmbientSoundsHandler.LoopSoundInstance> biomeLoops(BiomeAmbientSoundsHandler b) {
        return b.loopSounds;
    }

    public static void setMood(BiomeAmbientSoundsHandler b, float mood) {
        b.moodiness = mood;
    }

    // ---- the frame timer

    public static float dynamicDeltaTicks(DeltaTracker.Timer d) {
        return d.deltaTicks;
    }

    public static void setDynamicDeltaTicks(DeltaTracker.Timer d, float v) {
        d.deltaTicks = v;
    }

    public static float tickProgress(DeltaTracker.Timer d) {
        return d.deltaTickResidual;
    }

    public static void setTickProgress(DeltaTracker.Timer d, float v) {
        d.deltaTickResidual = v;
    }

    public static float fixedDeltaTicks(DeltaTracker.Timer d) {
        return d.realtimeDeltaTicks;
    }

    public static void setFixedDeltaTicks(DeltaTracker.Timer d, float v) {
        d.realtimeDeltaTicks = v;
    }

    public static float tickProgressBeforePause(DeltaTracker.Timer d) {
        return d.pausedDeltaTickResidual;
    }

    public static void setTickProgressBeforePause(DeltaTracker.Timer d, float v) {
        d.pausedDeltaTickResidual = v;
    }

    public static long lastTimeMillis(DeltaTracker.Timer d) {
        return d.lastMs;
    }

    public static void setLastTimeMillis(DeltaTracker.Timer d, long v) {
        d.lastMs = v;
    }

    public static long timeMillis(DeltaTracker.Timer d) {
        return d.lastUiMs;
    }

    public static void setTimeMillis(DeltaTracker.Timer d, long v) {
        d.lastUiMs = v;
    }

    public static boolean counterPaused(DeltaTracker.Timer d) {
        return d.paused;
    }

    public static void setCounterPaused(DeltaTracker.Timer d, boolean v) {
        d.paused = v;
    }

    // ---- real-clock timers on screen

    /** How many ticks the game has been open for, which the hunger bar's shake is made from. */
    public static int hudTicks(Hud hud) {
        return hud.tickCount;
    }

    public static void setHudTicks(Hud hud, int ticks) {
        hud.tickCount = ticks;
    }

    public static void shiftHud(Hud hud, long ms) {
        hud.lastHealthTime += ms;
        hud.spectatorGui.lastSelectionTime += ms;
        for (LerpingBossEvent bar : hud.bossOverlay.events.values()) bar.setTime += ms;
        for (Object entry : hud.subtitleOverlay.subtitles) {
            List<net.minecraft.client.gui.components.SubtitleOverlay.SoundPlayedAt> sounds =
                    ((net.minecraft.client.gui.components.SubtitleOverlay.Subtitle) entry).playedAt;
            for (int i = 0; i < sounds.size(); i++) {
                var s = sounds.get(i);
                sounds.set(i, new net.minecraft.client.gui.components.SubtitleOverlay.SoundPlayedAt(s.location(), s.time() + ms));
            }
        }
    }

    public static void shiftChat(ChatListener chat, long ms) {
        if (chat.previousMessageTime != 0) chat.previousMessageTime += ms;
    }

    public static void shiftToasts(ToastManager toasts, long ms) {
        for (ToastManager.ToastInstance<?> e : toasts.visibleToasts) {
            if (e.animationStartTime != -1L) e.animationStartTime += ms;
            if (e.becameFullyVisibleAt != -1L) e.becameFullyVisibleAt += ms;
        }
    }

    private Access() {
    }
}
