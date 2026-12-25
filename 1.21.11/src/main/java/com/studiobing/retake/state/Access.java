package com.studiobing.retake.state;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.network.packet.s2c.play.SetCameraEntityS2CPacket;
import net.minecraft.network.packet.s2c.play.WaypointS2CPacket;
import net.minecraft.server.network.PlayerAssociatedNetworkHandler;
import net.minecraft.server.network.ServerWaypointHandler;
import net.minecraft.village.raid.Raid;
import net.minecraft.world.waypoint.ServerWaypoint;
import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.server.world.ChunkTicket;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundCategory;
import net.minecraft.client.sound.TickableSoundInstance;
import net.minecraft.client.sound.Sound;
import net.minecraft.client.sound.MusicTracker;
import net.minecraft.client.sound.BiomeEffectSoundPlayer;
import net.minecraft.client.sound.AbstractSoundInstance;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.block.entity.LidOpenable;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.message.MessageHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.util.Identifier;
import net.minecraft.item.ItemGroup;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.Item;
import net.minecraft.item.BlockItem;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.ingame.BookScreen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.ReadableContainer;
import net.minecraft.world.entity.EntityTrackingStatus;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.Window;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.poi.PointOfInterestSet;
import net.minecraft.world.poi.PointOfInterest;
import net.minecraft.world.PersistentStateType;
import net.minecraft.block.RedstoneTorchBlock;
import com.studiobing.retake.CinematicCursor;
import com.studiobing.retake.copy.Copier;
import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.tick.ChunkTickScheduler;
import net.minecraft.world.storage.EntityChunkDataAccess;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.chunk.ChunkBuilder;
import net.minecraft.client.sound.Channel.SourceManager;
import net.minecraft.client.sound.SoundExecutor;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.client.sound.Source;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.client.texture.SpriteContents;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.world.ClientChunkManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.PacketApplyBatcher;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.network.ChunkFilter;
import net.minecraft.server.network.ServerCommonNetworkHandler;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.tick.WorldTickScheduler;
import net.minecraft.world.timer.stopwatch.Stopwatch;
import net.minecraft.world.timer.stopwatch.StopwatchPersistentState;

import org.jspecify.annotations.Nullable;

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
        } else if (world instanceof ClientWorld cw) {
            skip.add(cw.entityList);
            skip.add(cw.entityManager);
            skip.add(cw.players);
            skip.add(cw.enderDragonParts);
            skip.add(cw.colorCache);
        }
        skip.remove(null);
        return skip;
    }

    public static Set<Object> networkSkips(ClientPlayNetworkHandler handler) {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    public static List<PersistentState> persistentStates(ServerWorld world) {
        List<PersistentState> out = new ArrayList<>();
        for (Optional<PersistentState> o : world.getPersistentStateManager().loadedStates.values()) o.ifPresent(out::add);
        return out;
    }

    /**
     * Waits (pumping the server's own work queue) until the entities of every listed chunk have been read. Also waits
     * a moment for the chunks to be in use again. Entities put into one that isn't yet would show up on screen a bit later.
     */
    public static void waitForEntities(ServerWorld world, LongSet chunks) {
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
        player.getEntityWorld().getChunkManager().chunkLoadingManager.sendWatchPackets(player);
        return waiting;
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

    /** Writes down what a player who's gone had, so they get it when they come back. */
    static void sendHome(MinecraftServer server, ServerPlayerEntity player) {
        // What they rode and threw is still in the world, and mustn't come back with them a second time.
        player.vehicle = null;
        player.passengerList = ImmutableList.of();
        player.getEnderPearls().clear();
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

    // ================================================================ your game

    public static void setPaused(MinecraftClient client, boolean paused) {
        client.paused = paused;
    }

    public static int itemUseCooldown(MinecraftClient c) {
        return c.itemUseCooldown;
    }

    public static void setItemUseCooldown(MinecraftClient c, int v) {
        c.itemUseCooldown = v;
    }

    public static int attackCooldown(MinecraftClient c) {
        return c.attackCooldown;
    }

    public static void setAttackCooldown(MinecraftClient c, int v) {
        c.attackCooldown = v;
    }

    public static int trackingTick(MinecraftClient c) {
        return c.trackingTick;
    }

    public static void setTrackingTick(MinecraftClient c, int v) {
        c.trackingTick = v;
    }

    public static long uptimeInTicks(MinecraftClient c) {
        return c.uptimeInTicks;
    }

    public static void setUptimeInTicks(MinecraftClient c, long v) {
        c.uptimeInTicks = v;
    }

    /** Whether the key is physically down, even while the game is held and every key reads as up. */
    public static boolean reallyPressed(KeyBinding key) {
        return key.pressed;
    }

    /** Keys pressed while a screen was open aren't counted as held. This catches one up with the keyboard. */
    public static void catchUp(MinecraftClient client, KeyBinding key) {
        if (key.boundKey.getCategory() == InputUtil.Type.KEYSYM) {
            key.pressed = InputUtil.isKeyPressed(client.getWindow(), key.boundKey.getCode());
        }
    }

    // ---- placing blocks

    public static boolean boundTo(KeyBinding key, InputUtil.Key button) {
        return key.boundKey.equals(button);
    }

    /** How often a key was pressed since the last tick. */
    public static int presses(KeyBinding key) {
        return key.timesPressed;
    }

    public static void forgetPresses(KeyBinding key) {
        key.timesPressed = 0;
    }

    /** Looks up what's in the crosshair again, for the picture that's on screen. */
    public static void aim(MinecraftClient client) {
        client.gameRenderer.updateCrosshairTarget(client.getRenderTickCounter().getTickProgress(true));
    }

    /** What the game does for a right-click, for what's in the crosshair. */
    public static void use(MinecraftClient client) {
        client.doItemUse();
    }

    /**
     * Tells the world where you look, which it only hears once a tick otherwise. Stairs and the like go by that, and
     * would turn around after a moment.
     */
    public static void tellView(ClientPlayerEntity player) {
        float yaw = player.getYaw(), pitch = player.getPitch();
        if (yaw == player.lastYawClient && pitch == player.lastPitchClient) return;
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(yaw, pitch, player.isOnGround(), player.horizontalCollision));
        player.lastYawClient = yaw;
        player.lastPitchClient = pitch;
    }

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

    // ---- screens and the cursor

    /** Everything a screen shows, listed three ways. */
    @SuppressWarnings("unchecked")
    private static List<Object>[] widgetLists(Screen screen) {
        return new List[]{screen.drawables, screen.children, screen.selectables};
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
        return String.valueOf(Registries.ITEM_GROUP.getId(CreativeInventoryScreen.selectedTab));
    }

    public static void setCreativeTab(@Nullable Identifier id) {
        ItemGroup tab = id == null ? null : Registries.ITEM_GROUP.get(id);
        if (tab != null) CreativeInventoryScreen.selectedTab = tab;
    }

    public static float creativeScroll(CreativeInventoryScreen screen) {
        return screen.scrollPosition;
    }

    public static String creativeSearch(CreativeInventoryScreen screen) {
        return screen.searchBox == null ? "" : screen.searchBox.getText();
    }

    public static void setCreative(CreativeInventoryScreen screen, @Nullable String search, float scroll) {
        if (search != null && !search.isEmpty() && CreativeInventoryScreen.selectedTab.getType() == ItemGroup.Type.SEARCH) {
            screen.searchBox.setText(search);
            screen.search();
        }
        screen.scrollPosition = scroll;
        screen.getScreenHandler().scrollItems(scroll);
    }

    public static int bookPage(BookScreen screen) {
        return screen.pageIndex;
    }

    public static String chatText(ChatScreen screen) {
        return screen.chatField.getText();
    }

    /** Null for a horse's, which has no type of its own. */
    public static @Nullable ScreenHandlerType<?> containerType(ScreenHandler handler) {
        return handler.type;
    }

    /** Opens a chest's lid all the way at once, and its other half's. */
    public static void raiseLid(ClientWorld world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        raise(world, pos);
        if (state.getBlock() instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            raise(world, pos.offset(ChestBlock.getFacing(state)));
        }
    }

    private static void raise(ClientWorld world, BlockPos pos) {
        BlockEntity be = world.getBlockEntity(pos);
        if (be instanceof LidOpenable || be instanceof ShulkerBoxBlockEntity) raise(world, pos, be);
    }

    @SuppressWarnings("unchecked")
    private static <T extends BlockEntity> void raise(ClientWorld world, BlockPos pos, T be) {
        BlockState state = world.getBlockState(pos);
        BlockEntityTicker<T> ticker = state.getBlockEntityTicker(world, (BlockEntityType<T>) be.getType());
        if (ticker == null) return;
        be.onSyncedBlockEvent(1, 1);
        for (int i = 0; i < 20; i++) ticker.tick(world, pos, state, be);
    }

    public static void setCursor(MinecraftClient client, double x, double y) {
        client.mouse.x = x;
        client.mouse.y = y;
    }

    /**
     * Leaves out how far the mouse moved in the last {@code millis}, while the picture stood still. Otherwise all of it
     * would arrive with the next frame, and your view would leap.
     */
    public static void leaveOutMouse(MinecraftClient client, long millis) {
        Mouse mouse = client.mouse;
        double x = mouse.cursorDeltaX, y = mouse.cursorDeltaY;
        askForInput(client);
        mouse.cursorDeltaX = x;
        mouse.cursorDeltaY = y;
        mouse.lastTickTime += millis / 1000.0;
    }

    /** What the game does between two frames anyway: hands out every key press and mouse movement since the last time. */
    private static void askForInput(MinecraftClient client) {
        org.lwjgl.glfw.GLFW.glfwPollEvents();
    }

    public static double cursorX(Mouse mouse) {
        return mouse.x;
    }

    public static double cursorY(Mouse mouse) {
        return mouse.y;
    }

    public static void moveCursor(MinecraftClient client, double x, double y) {
        CinematicCursor.startOver(client);
        setCursor(client, x, y);
        client.mouse.setResolutionChanged(); // or the jump would count as you moving the mouse
        InputUtil.setCursorParameters(client.getWindow(), GLFW.GLFW_CURSOR_NORMAL, x, y);
    }

    /** Hides or shows the cursor without the game knowing. */
    public static void showCursor(MinecraftClient client, boolean show) {
        GLFW.glfwSetInputMode(client.getWindow().getHandle(), GLFW.GLFW_CURSOR, show ? GLFW.GLFW_CURSOR_NORMAL : GLFW.GLFW_CURSOR_DISABLED);
    }

    /** The game's own cursor goes to {@code x, y}, as if the mouse had moved it there. */
    public static void glideCursor(Mouse mouse, double x, double y) {
        mouse.cursorDeltaX += x - mouse.x;
        mouse.cursorDeltaY += y - mouse.y;
        mouse.x = x;
        mouse.y = y;
    }

    /** When the game last looked at how far the mouse went, in seconds. */
    public static double lastMouseTime(Mouse mouse) {
        return mouse.lastTickTime;
    }

    /** Hides the system's cursor, but the mouse still goes where that would be. */
    public static void hidePointer(MinecraftClient client) {
        GLFW.glfwSetInputMode(client.getWindow().getHandle(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_HIDDEN);
    }

    public static void showPointer(MinecraftClient client) {
        long window = client.getWindow().getHandle();
        if (GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_HIDDEN) {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        }
    }

    public static boolean pointerInWindow(MinecraftClient client) {
        return GLFW.glfwGetWindowAttrib(client.getWindow().getHandle(), GLFW.GLFW_HOVERED) == GLFW.GLFW_TRUE;
    }

    /** The name of the shape the cursor has, like "pointing_hand" over a button. */
    public static String pointerShape(MinecraftClient client) {
        return client.getWindow().cursor.toString();
    }

    /** How many pixels there are to one of what the mouse is measured in. On a Mac that's often two, elsewhere always one. */
    public static double pixelsPerPoint(MinecraftClient client) {
        Window window = client.getWindow();
        return window.getFramebufferWidth() / (double) Math.max(1, window.getWidth());
    }

    /** How much bigger the system draws its cursor than on a plain old screen. */
    public static double pointerScale(MinecraftClient client) {
        if (Util.getOperatingSystem() == Util.OperatingSystem.OSX) return pixelsPerPoint(client);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer x = stack.floats(1), y = stack.floats(1);
            GLFW.glfwGetWindowContentScale(client.getWindow().getHandle(), x, y);
            return x.get(0);
        }
    }

    public static float loadProgress(LevelLoadingScreen screen) {
        return screen.chunkLoadProgress.getLoadProgress();
    }

    /** After joining, the hand comes up, the held item's name shows and the view rises to eye height. Skips all of that. */
    public static void settle(MinecraftClient client) {
        HeldItemRenderer hands = client.getEntityRenderDispatcher().getHeldItemRenderer();
        hands.mainHand = client.player.getMainHandStack();
        hands.offHand = client.player.getOffHandStack();
        float raised = client.player.isRiding() ? 0 : 1;
        hands.equipProgressMainHand = hands.lastEquipProgressMainHand = raised;
        hands.equipProgressOffHand = hands.lastEquipProgressOffHand = raised;
        client.inGameHud.currentStack = client.player.getInventory().getSelectedStack();
        client.inGameHud.heldItemTooltipFade = 0;
        for (int i = 0; i < 40; i++) client.gameRenderer.getCamera().updateEyeHeight();
    }

    /** Counts a key or a mouse button as just pressed, except for the ones in {@code not}. */
    public static void press(InputUtil.Key button, KeyBinding[] not) {
        for (KeyBinding key : KeyBinding.KEYS_BY_ID.values()) {
            if (key.boundKey.equals(button) && !List.of(not).contains(key)) key.timesPressed++;
        }
    }

    public static void clearKeyPresses() {
        for (KeyBinding k : KeyBinding.KEYS_BY_ID.values()) k.timesPressed = 0;
    }

    // ---- the chunk map: a ring of chunk slots around the player

    public static Object chunkMap(ClientChunkManager manager) {
        return manager.chunks;
    }

    public static LongSet chunksOnScreen(ClientWorld world) {
        LongSet out = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        AtomicReferenceArray<WorldChunk> chunks = world.getChunkManager().chunks.chunks;
        for (int i = 0; i < chunks.length(); i++) {
            WorldChunk chunk = chunks.get(i);
            if (chunk != null) out.add(chunk.getPos().toLong());
        }
        return out;
    }

    // ---- things the world keeps in odd places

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

    private static ClientChunkManager.ClientChunkMap map(Object m) {
        return (ClientChunkManager.ClientChunkMap) m;
    }

    public static AtomicReferenceArray<WorldChunk> mapChunks(Object m) {
        return map(m).chunks;
    }

    public static int mapCenterX(Object m) {
        return map(m).centerChunkX;
    }

    public static int mapCenterZ(Object m) {
        return map(m).centerChunkZ;
    }

    public static int mapRadius(Object m) {
        return map(m).radius;
    }

    public static boolean mapInRadius(Object m, int x, int z) {
        return map(m).isInRadius(x, z);
    }

    public static int mapIndex(Object m, int x, int z) {
        return map(m).getIndex(x, z);
    }

    public static void mapSet(Object m, int index, WorldChunk chunk) {
        map(m).set(index, chunk);
    }

    public static void mapUnload(Object m, int index, WorldChunk chunk) {
        map(m).unloadChunk(index, chunk);
    }

    // ---- drawing

    public static Object overlay(GameRenderer renderer) {
        return renderer.overlayRenderer;
    }

    public static Object[] worldRendererDeep(WorldRenderer r) {
        return new Object[]{r.blockBreakingInfos, r.blockBreakingProgressions, r.weatherRendering};
    }

    public static Object lightmapRandom(LightmapTextureManager lightmap) {
        return lightmap.field_64675;
    }

    public static Object[] mouseSmoothers(Mouse mouse) {
        return new Object[]{mouse.cursorXSmoother, mouse.cursorYSmoother};
    }

    public static List<Object> animators(TextureManager textures) {
        List<Object> out = new ArrayList<>();
        for (Object listener : textures.tickListeners) {
            if (listener instanceof SpriteAtlasTexture atlas) out.addAll(atlas.animators);
        }
        return out;
    }

    /** Sends every animated texture's current frame to the graphics card, so the frozen frame shows the saved ones. */
    public static void reuploadAnimations(TextureManager textures) {
        for (Object listener : textures.tickListeners) {
            if (!(listener instanceof SpriteAtlasTexture atlas) || atlas.animators.isEmpty()) continue;
            List<Boolean> before = new ArrayList<>();
            for (SpriteContents.Animator a : atlas.animators) {
                before.add(a.changedFrame);
                a.changedFrame = true;
            }
            atlas.uploadAnimations();
            for (int i = 0; i < atlas.animators.size(); i++) atlas.animators.get(i).changedFrame = before.get(i);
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

    public static List<ChunkBuilder.BuiltChunk> builtChunks(WorldRenderer r) {
        if (r.chunks == null || r.chunks.chunks == null) return List.of();
        return java.util.Arrays.asList(r.chunks.chunks);
    }

    public static long fadeStart(ChunkBuilder.BuiltChunk built) {
        return built.field_64231;
    }

    public static void setFadeStart(ChunkBuilder.BuiltChunk built, long t) {
        built.field_64231 = t;
    }

    /** Makes the renderer look at where the camera is again, after it was started over for another dimension. */
    public static void forgetCamera(WorldRenderer r) {
        r.cameraChunkX = r.cameraChunkY = r.cameraChunkZ = Integer.MIN_VALUE;
    }

    /** Shows another world, the way the game does it when you go through a portal. */
    public static void showWorld(MinecraftClient client, ClientWorld world) {
        client.getNetworkHandler().world = world;
        client.joinWorld(world);
    }

    public static boolean terrainReady(WorldRenderer r) {
        return r.isTerrainRenderComplete();
    }

    /**
     * Waits until the graphics card has drawn everything it was asked to. Frames that aren't shown are only handed to it
     * along with the next one that is, so without this it had to work through all of them right after the jump, and the
     * picture stood still a second time.
     */
    public static void finishDrawing() {
        org.lwjgl.opengl.GL11.glFinish();
    }

    // ---- sound

    public static SoundSystem soundSystem(SoundManager manager) {
        return manager.soundSystem;
    }

    public static boolean started(SoundSystem system) {
        return system.started;
    }

    public static Map<SoundInstance, SourceManager> sources(SoundSystem system) {
        return system.sources;
    }

    public static net.minecraft.client.sound.Channel channel(SoundSystem system) {
        return system.channel;
    }

    public static SoundExecutor soundExecutor(SoundSystem system) {
        return system.taskQueue;
    }

    public static Source source(SourceManager manager) {
        return manager.source;
    }

    public static Object[] soundCollections(SoundSystem s) {
        return new Object[]{s.tickingSounds, s.soundStartTicks, s.soundEndTicks, s.soundsToPlayNextTick, s.sounds, s.volumes};
    }

    /** What's faded out right now, by kind of sound. Everything else is at full volume. */
    public static Object2FloatMap<SoundCategory> volumes(SoundSystem s) {
        return s.volumes;
    }

    public static Map<SoundInstance, Integer> soundEnds(SoundSystem s) {
        return s.soundEndTicks;
    }

    /** Sounds that are still to come, and in which tick. */
    public static Map<SoundInstance, Integer> soundsLater(SoundSystem s) {
        return s.soundStartTicks;
    }

    public static List<TickableSoundInstance> soundsNextTick(SoundSystem s) {
        return s.soundsToPlayNextTick;
    }

    public static int soundTicks(SoundSystem s) {
        return s.ticks;
    }

    public static void setSound(AbstractSoundInstance instance, Sound sound) {
        instance.sound = sound;
    }

    public static @Nullable SoundInstance song(MusicTracker music) {
        return music.current;
    }

    public static float musicVolume(MusicTracker music) {
        return music.volume;
    }

    public static int nextSong(MusicTracker music) {
        return music.timeUntilNextSong;
    }

    public static boolean songShown(MusicTracker music) {
        return music.shownToast;
    }

    public static void setMusic(MusicTracker music, @Nullable SoundInstance song, float volume, int nextSong, boolean shown) {
        music.current = song;
        music.volume = volume;
        // While a song plays there's no next one yet. If it couldn't be brought back, the game would wait forever.
        music.timeUntilNextSong = song == null && nextSong == Integer.MAX_VALUE ? 100 : nextSong;
        music.shownToast = shown;
    }

    public static Map<BlockPos, SoundInstance> jukeboxSongs(ClientWorld world) {
        return world.worldEventHandler.playingSongs;
    }

    /** So taking the disc out stops it, and parrots nearby go on dancing. */
    public static void jukeboxPlays(ClientWorld world, BlockPos pos, SoundInstance song) {
        world.worldEventHandler.playingSongs.put(pos, song);
        world.worldEventHandler.updateEntitiesForSong(world, pos, true);
    }

    public static void setUnderwater(ClientPlayerEntity player, boolean underwater) {
        player.isSubmergedInWater = underwater;
    }

    public static @Nullable BiomeEffectSoundPlayer biomeSounds(ClientPlayerEntity player) {
        for (Object o : player.tickables) if (o instanceof BiomeEffectSoundPlayer b) return b;
        return null;
    }

    public static Map<RegistryEntry<SoundEvent>, BiomeEffectSoundPlayer.MusicLoop> biomeLoops(BiomeEffectSoundPlayer b) {
        return b.soundLoops;
    }

    public static void setMood(BiomeEffectSoundPlayer b, float mood) {
        b.moodPercentage = mood;
    }

    // ---- the frame timer

    public static float dynamicDeltaTicks(RenderTickCounter.Dynamic d) {
        return d.dynamicDeltaTicks;
    }

    public static void setDynamicDeltaTicks(RenderTickCounter.Dynamic d, float v) {
        d.dynamicDeltaTicks = v;
    }

    public static float tickProgress(RenderTickCounter.Dynamic d) {
        return d.tickProgress;
    }

    public static void setTickProgress(RenderTickCounter.Dynamic d, float v) {
        d.tickProgress = v;
    }

    public static float fixedDeltaTicks(RenderTickCounter.Dynamic d) {
        return d.fixedDeltaTicks;
    }

    public static void setFixedDeltaTicks(RenderTickCounter.Dynamic d, float v) {
        d.fixedDeltaTicks = v;
    }

    public static float tickProgressBeforePause(RenderTickCounter.Dynamic d) {
        return d.tickProgressBeforePause;
    }

    public static void setTickProgressBeforePause(RenderTickCounter.Dynamic d, float v) {
        d.tickProgressBeforePause = v;
    }

    public static long lastTimeMillis(RenderTickCounter.Dynamic d) {
        return d.lastTimeMillis;
    }

    public static void setLastTimeMillis(RenderTickCounter.Dynamic d, long v) {
        d.lastTimeMillis = v;
    }

    public static long timeMillis(RenderTickCounter.Dynamic d) {
        return d.timeMillis;
    }

    public static void setTimeMillis(RenderTickCounter.Dynamic d, long v) {
        d.timeMillis = v;
    }

    public static boolean counterPaused(RenderTickCounter.Dynamic d) {
        return d.paused;
    }

    public static void setCounterPaused(RenderTickCounter.Dynamic d, boolean v) {
        d.paused = v;
    }

    // ---- real-clock timers on screen

    /** How many ticks the game has been open for, which the hunger bar's shake is made from. */
    public static int hudTicks(InGameHud hud) {
        return hud.ticks;
    }

    public static void setHudTicks(InGameHud hud, int ticks) {
        hud.ticks = ticks;
    }

    public static void shiftHud(InGameHud hud, long ms) {
        hud.lastHealthCheckTime += ms;
        hud.spectatorHud.lastInteractionTime += ms;
        for (ClientBossBar bar : hud.bossBarHud.bossBars.values()) bar.timeHealthSet += ms;
        for (Object entry : hud.subtitlesHud.entries) {
            List<net.minecraft.client.gui.hud.SubtitlesHud.SoundEntry> sounds =
                    ((net.minecraft.client.gui.hud.SubtitlesHud.SubtitleEntry) entry).sounds;
            for (int i = 0; i < sounds.size(); i++) {
                var s = sounds.get(i);
                sounds.set(i, new net.minecraft.client.gui.hud.SubtitlesHud.SoundEntry(s.location(), s.time() + ms));
            }
        }
    }

    public static void shiftChat(MessageHandler chat, long ms) {
        if (chat.lastProcessTime != 0) chat.lastProcessTime += ms;
    }

    public static void shiftToasts(ToastManager toasts, long ms) {
        for (ToastManager.Entry<?> e : toasts.visibleEntries) {
            if (e.startTime != -1L) e.startTime += ms;
            if (e.fullyVisibleTime != -1L) e.fullyVisibleTime += ms;
        }
    }

    private Access() {
    }
}
