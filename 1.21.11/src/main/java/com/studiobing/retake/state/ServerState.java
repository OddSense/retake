package com.studiobing.retake.state;

import com.studiobing.retake.Party;
import com.studiobing.retake.Save;
import com.studiobing.retake.Saves;
import com.studiobing.retake.Side;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.fluid.Fluid;
import net.minecraft.network.encryption.PublicPlayerSession;
import net.minecraft.network.packet.c2s.common.SyncedClientOptions;
import net.minecraft.network.packet.s2c.play.ChunkLoadDistanceS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRemoveS2CPacket;
import net.minecraft.network.packet.s2c.play.SimulationDistanceS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ChunkTicketManager;
import net.minecraft.server.world.OptionalChunk;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateType;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.tick.ChunkTickScheduler;
import net.minecraft.world.tick.OrderedTick;
import net.minecraft.world.tick.Tick;
import net.minecraft.world.tick.WorldTickScheduler;
import net.minecraft.world.timer.stopwatch.StopwatchPersistentState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * The server half of a save: every dimension's world state, every loaded entity and what the server's entity tracker
 * last told your game about it, every player, and the server-wide pieces (scoreboard, boss bars, tick rate, the
 * numbering of new entities).
 *
 * <p>Friends make it less simple: by the time of a rewind some may have come and others gone, and not everyone's game goes
 * back by itself (see {@link Party}). Whoever wasn't here at the save goes back to what their file said then, and whoever
 * isn't here anymore has theirs put back (see {@link Homes}).
 *
 * <p>Runs on the server thread, between two ticks.
 */
public final class ServerState {
    private final List<Snapshot> roots = new ArrayList<>();
    private final Map<UUID, PlayerSnap> players = new HashMap<>();
    /** The same people again, and the ones who weren't here. */
    private Homes.Then<PlayerSnap> everyone = HOMES.save(players);
    private int viewDistance, simulationDistance;
    private int ticks;
    private int ticksUntilAutosave;
    private int nextEntityId;
    private long luck;
    private boolean[] crossbows;
    /** Everything that was copied, for as long as {@link #takeCopies} hasn't asked for it. */
    private List<Copier.Node> copies = new ArrayList<>();

    /** One captured object with a name for the checker's report. */
    public record Snapshot(String name, Copier.Node node, Object target, @Nullable Set<Object> skip) {
    }

    /**
     * @param connection the one they were on. If they left and came back since, it's another one
     * @param id         the number everyone's game knew them by
     * @param tracker    what other players' games were last told about them, or null if there were none
     * @param seen       the chunks their game had, if they aren't you
     * @param gone       they were dead for so long that the game had taken them out of the world
     * @param theirs     what comes and goes with them
     */
    private record PlayerSnap(ServerPlayerEntity player, ServerWorld world, Copier.Node node, Copier.@Nullable Node handler,
                              ServerPlayNetworkHandler connection, int id, Copier.@Nullable Node tracker, LongSet seen,
                              ChunkSectionPos watched, Vec3d pos, float yaw, float pitch, boolean gone, List<Belonging> theirs) {
    }

    /** What a friend sits on if nobody else does, and the ender pearls they threw. The game keeps those in their file. */
    private record Belonging(ServerWorld world, WorldJournal.EntityRecord record) {
        long chunk() {
            return record.entity().getChunkPos().toLong();
        }
    }

    private static final Homes<PlayerSnap> HOMES = new Homes<>();
    /** Friends whose place in the world was read before a rewind, and who aren't in it yet. Server thread only. */
    private static final Set<UUID> misplaced = new HashSet<>();

    // ================================================================ capture

    private static int lastSize = 8192;

    /** Everything a save copies, for practice runs. */
    public static List<Consumer<Copier.Capture>> everything(MinecraftServer server) {
        List<Consumer<Copier.Capture>> out = new ArrayList<>();
        for (ServerWorld world : server.getWorlds()) {
            for (Entity e : world.iterateEntities()) out.add(c -> c.root(e));
            Set<Object> skip = WorldAccess.worldSkips(world);
            out.add(c -> c.root(world, skip));
        }
        return out;
    }

    public static ServerState capture(MinecraftServer server, Save save) {
        ServerState s = new ServerState();
        Copier.Capture capture = new Copier.Capture(lastSize);
        s.ticks = WorldAccess.serverTicks(server);
        s.ticksUntilAutosave = WorldAccess.ticksUntilAutosave(server);
        s.nextEntityId = WorldAccess.nextEntityId();
        s.luck = Luck.server();
        s.crossbows = WorldAccess.crossbows();

        for (ServerWorld world : server.getWorlds()) {
            WorldJournal wj = new WorldJournal(world, false);
            save.journals.put(world, wj);
            s.captureWorld(world, wj, capture);
        }
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) s.players.put(p.getUuid(), copyPlayer(p, capture, save));
        s.everyone = HOMES.save(s.players);
        s.viewDistance = server.getPlayerManager().getViewDistance();
        s.simulationDistance = server.getPlayerManager().getSimulationDistance();
        s.addServerRoots(server, capture, s.roots);
        lastSize = capture.nodeCount();
        for (Snapshot r : s.roots) s.copies.add(r.node);
        for (PlayerSnap p : s.players.values()) {
            s.copies.add(p.node);
            s.copies.add(p.handler);
            if (p.tracker != null) s.copies.add(p.tracker);
        }
        return s;
    }

    /** @param save the one it's for, or null if they're coming or going */
    private static PlayerSnap copyPlayer(ServerPlayerEntity p, Copier.Capture capture, @Nullable Save save) {
        ServerWorld world = p.getEntityWorld();
        boolean yours = Party.isHost(p.networkHandler);
        Object tracker = save != null && Party.any() ? WorldAccess.trackers(world.getChunkManager().chunkLoadingManager).get(p.getId()) : null;
        return new PlayerSnap(p, world, capture.root(p, WorldAccess.playerSkips(p)), save == null ? null : capture.root(p.networkHandler), p.networkHandler, p.getId(),
                tracker == null ? null : new Copier.Capture().root(tracker),
                yours || save == null ? LongSets.EMPTY_SET : WorldAccess.chunksSent(p),
                p.getWatchedSection(), p.getEntityPos(), p.getYaw(), p.getPitch(), p.isRemoved(), yours ? List.of() : belongings(p, save));
    }

    private static List<Belonging> belongings(ServerPlayerEntity p, @Nullable Save save) {
        List<Belonging> all = new ArrayList<>();
        for (Entity e : WorldAccess.comesAlong(p)) {
            if (!(e.getEntityWorld() instanceof ServerWorld world)) continue;
            WorldJournal wj = save == null ? null : save.journals.get(world);
            WorldJournal.EntityRecord record = wj == null ? null : wj.entities.get(e.getUuid());
            if (record == null) record = new WorldJournal.EntityRecord(e, e.getUuid(), new Copier.Capture().root(e), null);
            all.add(new Belonging(world, record));
        }
        return all;
    }

    /** Server thread: a friend just came in. */
    public static void arrived(ServerPlayerEntity player) {
        PlayerSnap file = HOMES.file(player.getUuid());
        // Where someone comes in is looked up a while before they do. If a rewind came in between, that was somewhere else.
        if (misplaced.remove(player.getUuid()) && file != null) WorldAccess.bringTo(player, file.world, file.pos, file.yaw, file.pitch);
        HOMES.came(player.getUuid(), copyPlayer(player, new Copier.Capture(), null), saves());
    }

    /** Server thread: a friend is leaving, and what they have was just written to their file. */
    public static void leaves(ServerPlayerEntity player) {
        if (Party.isHost(player.networkHandler) || !player.getEntityWorld().getServer().isRunning()) return;
        HOMES.left(player.getUuid(), copyPlayer(player, new Copier.Capture(), null), saves());
    }

    public static void allLeft() {
        HOMES.clear();
        misplaced.clear();
    }

    private static List<Homes.Then<PlayerSnap>> saves() {
        List<Homes.Then<PlayerSnap>> all = new ArrayList<>();
        for (Save save : Saves.active) {
            ServerState state = save.server;
            if (state != null) all.add(state.everyone);
        }
        return all;
    }

    private boolean wasHere(PlayerSnap snap) {
        return players.get(snap.player.getUuid()) == snap;
    }

    /** Whether anyone but you is here, or was at any point until the save. */
    private boolean together() {
        return Party.any() || everyone.all().size() > 1;
    }

    /** Hands out every copy in here, once. */
    public List<Copier.Node> takeCopies() {
        List<Copier.Node> all = copies;
        copies = List.of();
        return all;
    }

    private void captureWorld(ServerWorld world, WorldJournal wj, Copier.Capture capture) {
        ServerChunkLoadingManager manager = world.getChunkManager().chunkLoadingManager;
        List<WorldChunk> chunks = new ArrayList<>();
        for (ChunkHolder holder : WorldAccess.chunkHolders(manager)) {
            WorldChunk chunk = loaded(holder);
            if (chunk == null) continue;
            long key = chunk.getPos().toLong();
            wj.loadedAtSave.add(key);
            wj.ticks.put(key, captureTicks(chunk));
            wj.inhabited.put(key, chunk.getInhabitedTime());
            if (world.entityManager.shouldTick(chunk.getPos())) wj.tickingAtSave.add(key);
            chunks.add(chunk);
        }
        wj.time = world.getTime();
        wj.lastChunkTurn = world.getChunkManager().lastTickTime;
        Order.capture(world, wj);
        // Block entities can change without telling anyone (a chest's viewer count, a ticking furnace), so all of them
        // are copied now rather than when they change.
        copies.addAll(Journals.copyBlockEntities(wj, chunks));
        Map<Integer, Object> trackers = WorldAccess.trackers(manager);
        List<Entity> entities = new ArrayList<>();
        List<Object> tracked = new ArrayList<>();
        Set<Entity> hasTracker = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity e : WorldAccess.allEntities(world)) {
            if (e instanceof ServerPlayerEntity) continue;
            boolean inUse = WorldAccess.isInUse(world, e);
            // Its chunk is on its way out, so it could be read from disk again by the time of a rewind.
            if (!inUse) wj.entitiesReadSince.add(e.getChunkPos().toLong());
            Object tracker = inUse ? trackers.get(e.getId()) : null;
            entities.add(e);
            if (tracker != null) {
                hasTracker.add(e);
                tracked.add(tracker);
            }
        }
        // Entities and their trackers in one go: the more there is to split up, the shorter the tick stands still.
        List<Object> all = new ArrayList<>(entities);
        all.addAll(tracked);
        Copier.Node[] nodes = Together.capture(all, false);
        copies.addAll(List.of(nodes));
        int t = entities.size();
        for (int i = 0; i < entities.size(); i++) {
            Entity e = entities.get(i);
            wj.entities.put(e.getUuid(), new WorldJournal.EntityRecord(e, e.getUuid(), nodes[i],
                    hasTracker.contains(e) ? nodes[t++] : null));
        }
        wj.statesAtSave.putAll(WorldAccess.states(world));
        WorldAccess.allPlacesTaken(world, wj.placesKnown, wj.placesTaken);
        wj.burnouts = WorldAccess.burnouts(world);
        Set<Object> skip = WorldAccess.worldSkips(world);
        roots.add(new Snapshot("world " + name(world), capture.root(world, skip), world, skip));
        wj.forced.addAll(world.getForcedChunks());
        // Each counts down to its next cat, phantom or trader.
        for (Object spawner : WorldAccess.spawners(world)) roots.add(new Snapshot("spawner " + spawner.getClass().getSimpleName(), capture.root(spawner), spawner, null));
        for (PersistentState state : WorldAccess.persistentStates(world)) {
            if (state instanceof ChunkTicketManager) continue; // which chunks are loaded is the live game's business
            roots.add(new Snapshot("saved data " + state.getClass().getSimpleName() + " in " + name(world),
                    capture.root(state), state, null));
        }
    }

    private void addServerRoots(MinecraftServer server, Copier.Capture cap, List<Snapshot> out) {
        out.add(new Snapshot("scoreboard", cap.root(server.getScoreboard()), server.getScoreboard(), null));
        out.add(new Snapshot("boss bars", cap.root(server.getBossBarManager()), server.getBossBarManager(), null));
        out.add(new Snapshot("tick rate", cap.root(server.getTickManager()), server.getTickManager(), null));
        out.add(new Snapshot("id random", cap.root(WorldAccess.idRandom()), WorldAccess.idRandom(), null));
    }

    private static String name(ServerWorld world) {
        return world.getRegistryKey().getValue().toString();
    }

    static WorldJournal.Ticks captureTicks(WorldChunk chunk) {
        // Lithium doesn't count the waiting ones once a rewind has put them back.
        ChunkTickScheduler<Block> blocks = chunk.getBlockTickScheduler() instanceof ChunkTickScheduler<Block> b && (b.getTickCount() > 0 || !WorldAccess.waitingTicks(b).isEmpty()) ? b : null;
        ChunkTickScheduler<Fluid> fluids = chunk.getFluidTickScheduler() instanceof ChunkTickScheduler<Fluid> f && (f.getTickCount() > 0 || !WorldAccess.waitingTicks(f).isEmpty()) ? f : null;
        if (blocks == null && fluids == null) return WorldJournal.Ticks.NONE;
        return new WorldJournal.Ticks(blocks == null ? List.of() : blocks.getQueueAsStream().toList(), fluids == null ? List.of() : fluids.getQueueAsStream().toList(),
                blocks == null ? List.of() : WorldAccess.waitingTicks(blocks), fluids == null ? List.of() : WorldAccess.waitingTicks(fluids));
    }

    private static @Nullable WorldChunk loaded(ChunkHolder holder) {
        CompletableFuture<OptionalChunk<WorldChunk>> f = holder.getAccessibleFuture();
        OptionalChunk<WorldChunk> oc = f.getNow(null);
        return oc == null ? null : oc.orElse(null);
    }

    public int savedTicks() {
        return ticks;
    }

    // ================================================================ restore

    /** Puts the whole server back. Runs on the server thread while the game is frozen. */
    /** What the last rewind spent its time on. */
    public static final Timing TIMING = new Timing();

    public void restore(MinecraftServer server, Save save) {
        TIMING.start();
        Journals.restoring = save;
        unseen.clear();
        try {
            Copier.Restore restore = new Copier.Restore();
            for (ServerWorld world : server.getWorlds()) {
                WorldJournal wj = save.journals.get(world);
                if (wj == null) continue;
                // Chunks that come to life during this start to count from here.
                WorldAccess.setTime(world, wj.time);
                WorldAccess.force(world, wj.forced);
            }
            List<PlayerSnap> away = new ArrayList<>();
            List<PlayerSnap> here = HOMES.goBack(everyone, online(server), away::add);
            bringPlayersBack(server, here);
            for (ServerWorld world : server.getWorlds()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) restoreWorld(world, wj, restore, placesOf(here, world));
            }
            TIMING.lap("chunks and blocks");
            bringBelongings(save, here, restore);
            restorePlayers(here, restore);
            keepPearlsLoaded(server);
            for (ServerWorld world : server.getWorlds()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) WorldAccess.waitForTicking(world, wj.tickingAtSave);
            }
            TIMING.lap("chunks coming to life");
            for (ServerWorld world : server.getWorlds()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) restoreTrackers(world, wj, restore);
            }
            if (together()) {
                restorePlayerTrackers(server, here, restore);
                sendHome(server, away, save, restore);
                WorldAccess.fixRiding(server);
            }
            TIMING.lap("entities on screen");
            for (Snapshot r : roots) {
                restore.root(r.node);
                // The files may hold something newer by now, so it has to be written again.
                if (r.target instanceof PersistentState state) state.markDirty();
            }
            for (ServerWorld world : server.getWorlds()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) restoreStates(world, wj, restore);
                LithiumLists.refresh(world);
            }
            WorldAccess.forgetStorages(server);
            // Peaceful or not is known in a second place.
            server.updateMobSpawnOptions();
            for (PlayerSnap snap : here) WorldAccess.watchAdvancements(server, snap.player);
            WorldAccess.setServerTicks(server, ticks);
            WorldAccess.setTicksUntilAutosave(server, ticksUntilAutosave);
            WorldAccess.setNextEntityId(nextEntityId);
            Luck.setServer(luck);
            WorldAccess.setCrossbows(crossbows);
            for (ServerWorld world : server.getWorlds()) {
                WorldJournal wj = save.journals.get(world);
                if (wj == null) continue;
                LongOpenHashSet all = new LongOpenHashSet(wj.loadedAtSave);
                all.addAll(wj.loadedSince);
                all.addAll(wj.sections.keySet());
                for (long key : all) WorldAccess.clearBlockUpdates(world, key);
            }
        } finally {
            Journals.restoring = null;
        }
        TIMING.lap("everything else");
    }

    /** A pearl far from everyone keeps its own chunk going, and only does something about it again when it thinks that's about to end. */
    private static void keepPearlsLoaded(MinecraftServer server) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            for (EnderPearlEntity pearl : player.getEnderPearls()) {
                if (!pearl.isRemoved() && pearl.getEntityWorld() instanceof ServerWorld world) ServerPlayerEntity.addEnderPearlTicket(world, pearl.getChunkPos());
            }
        }
    }

    private void restoreWorld(ServerWorld world, WorldJournal wj, Copier.Restore restore, LongSet friends) {
        // 1. Every chunk that matters has to be loaded: the ones loaded at the save, the ones loaded since, and the ones
        //    friends go back to who weren't here then.
        LongOpenHashSet needed = new LongOpenHashSet(wj.loadedAtSave);
        needed.addAll(friends);
        needed.addAll(wj.loadedSince);
        needed.addAll(wj.sections.keySet());
        needed.addAll(wj.entitiesReadSince);
        for (BlockPos pos : wj.blockEntities.keySet()) needed.add(ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4));
        // Ask for all missing ones first, so they're read side by side instead of one after another.
        for (long key : needed) WorldAccess.startLoading(world, ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key));
        for (long key : needed) {
            world.getChunk(ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key));
            Side.here.stillBusy();
        }
        WorldAccess.waitForEntities(world, needed);

        TIMING.lap("loading chunks");

        // 2. Blocks.
        for (var entry : wj.sections.long2ObjectEntrySet()) {
            WorldChunk chunk = world.getChunkManager().getWorldChunk(ChunkPos.getPackedX(entry.getLongKey()),
                    ChunkPos.getPackedZ(entry.getLongKey()));
            if (chunk == null) continue;
            ChunkSection[] saved = entry.getValue();
            for (int i = 0; i < saved.length; i++) if (saved[i] != null) Blocks.writeSection(chunk, i, saved[i], false);
        }

        // 3. Block entities.
        for (Map.Entry<BlockPos, Object> e : wj.blockEntities.entrySet()) {
            WorldChunk chunk = world.getChunkManager().getWorldChunk(e.getKey().getX() >> 4, e.getKey().getZ() >> 4);
            if (chunk != null) Blocks.restoreBlockEntity(chunk, e.getKey(), e.getValue(), restore);
        }

        // 4. Scheduled ticks and how long each chunk has been lived in.
        for (var entry : wj.ticks.long2ObjectEntrySet()) {
            WorldChunk chunk = world.getChunkManager().getWorldChunk(ChunkPos.getPackedX(entry.getLongKey()),
                    ChunkPos.getPackedZ(entry.getLongKey()));
            if (chunk != null) restoreTicks(world, chunk, entry.getValue(), wj.time);
        }
        for (var entry : wj.inhabited.long2LongEntrySet()) {
            WorldChunk chunk = world.getChunkManager().getWorldChunk(ChunkPos.getPackedX(entry.getLongKey()),
                    ChunkPos.getPackedZ(entry.getLongKey()));
            if (chunk != null) chunk.setInhabitedTime(entry.getLongValue());
        }

        world.getChunkManager().lastTickTime = wj.lastChunkTurn;

        // 5. Entities. Anything that wasn't there goes quietly (no drops, no death); everything that was comes back
        //    as the very same object, so other things that point at it stay connected.
        Set<Entity> there = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity e : WorldAccess.allEntities(world)) {
            if (e instanceof ServerPlayerEntity) continue;
            WorldJournal.EntityRecord r = wj.entities.get(e.getUuid());
            if (r == null) e.setRemoved(Entity.RemovalReason.DISCARDED);
            else if (r.entity() != e) e.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            else there.add(e);
        }
        // An entity keeps the number it has now. It only ever differs from the saved one if the entity had to take a
        // spare number since (see giveFreeNumber), and every list the world keeps is sorted by the current one.
        Map<Entity, Integer> numbers = new IdentityHashMap<>();
        for (WorldJournal.EntityRecord r : wj.entities.values()) numbers.put(r.entity(), r.entity().getId());
        for (WorldJournal.EntityRecord r : wj.entities.values()) WorldAccess.deafen(r.entity());
        for (WorldJournal.EntityRecord r : wj.entities.values()) restore.root(r.node());
        for (WorldJournal.EntityRecord r : wj.entities.values()) {
            Entity e = r.entity();
            if (e.getId() != numbers.get(e)) e.setId(numbers.get(e));
            if (e.getEntityWorld() != world) continue;
            if (there.contains(e)) WorldAccess.updateSection(e);
            else WorldAccess.addEntity(world, e);
            WorldAccess.hearAgain(e);
        }
        Blocks.finishServer(world);
        for (long key : wj.writtenSince) {
            WorldChunk chunk = world.getChunkManager().getWorldChunk(ChunkPos.getPackedX(key), ChunkPos.getPackedZ(key));
            if (chunk != null) chunk.markNeedsSaving(); // the files may hold something newer by now
        }
    }

    /** Maps and other saved data: ones read since the save go back to how they were read, ones made since are gone. */
    private static void restoreStates(ServerWorld world, WorldJournal wj, Copier.Restore restore) {
        Map<PersistentStateType<?>, Optional<PersistentState>> live = WorldAccess.states(world);
        live.putAll(wj.statesAtSave);
        for (Map.Entry<PersistentStateType<?>, Object> e : wj.statesSince.entrySet()) {
            if (e.getValue() instanceof Copier.Node node) {
                restore.root(node);
                PersistentState state = (PersistentState) node.target;
                state.markDirty();
                live.put(e.getKey(), Optional.of(state));
            } else {
                live.put(e.getKey(), Optional.empty());
            }
        }
        WorldAccess.setBurnouts(world, wj.burnouts);
    }

    /** The very last thing before the game carries on, because everything put back until then goes to the end of the line. */
    public static void restoreOrder(MinecraftServer server, Save save) {
        for (ServerWorld world : server.getWorlds()) {
            WorldJournal wj = save.journals.get(world);
            if (wj != null) Order.restore(world, wj);
        }
    }

    /**
     * Which beds and workstations are taken. The game only updates its list of them after the blocks are back, so this
     * waits until the game carries on.
     */
    public static void restorePlaces(MinecraftServer server, Save save) {
        for (ServerWorld world : server.getWorlds()) {
            WorldJournal wj = save.journals.get(world);
            if (wj != null) WorldAccess.restorePlaces(world, wj.placesKnown, wj.placesTaken);
        }
    }

    /**
     * Players who died or are in another dimension go back into the dimension they were in. First of all, because
     * leaving a world can drop what they hold, and restoring the worlds clears that away. The game's own way of moving
     * someone isn't used: it counts as traveling, which earns advancements.
     *
     * <p>The game makes a new player object for every respawn. The one from the save takes its place again, instead of
     * the new one being filled with what the old one had: the slots of an inventory screen, among others, hold on to
     * the inventory they were made for. Mixing the two leaves you with items you can see but not use, and the other way
     * around. The same goes for someone who left and came back.
     */
    private static void bringPlayersBack(MinecraftServer server, List<PlayerSnap> here) {
        for (PlayerSnap snap : here) {
            ServerPlayerEntity now = server.getPlayerManager().getPlayer(snap.player.getUuid());
            ServerPlayerEntity then = snap.player;
            if (now == then && now.getEntityWorld() == snap.world && now.isRemoved() == snap.gone) continue;
            if (!now.isRemoved()) now.getEntityWorld().removePlayer(now, Entity.RemovalReason.CHANGED_DIMENSION);
            if (now != then) WorldAccess.replacePlayer(server, now, then);
            then.unsetRemoved();
            // The one their own game knows them by. It's a new one each time they come in.
            then.setId(now.getId());
            then.setServerWorld(snap.world);
            then.refreshPositionAndAngles(snap.pos, snap.yaw, snap.pitch);
            // Someone who has been dead for a second isn't in the world anymore. If they were put into it, their body
            // would lie there again and go up in smoke a second time.
            if (!snap.gone) snap.world.onDimensionChanged(then);
        }
    }

    private static List<UUID> online(MinecraftServer server) {
        List<UUID> all = new ArrayList<>();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) all.add(p.getUuid());
        return all;
    }

    /** The chunks of a world that friends go back to with everything they had, and that may not have been loaded at the save. */
    private LongSet placesOf(List<PlayerSnap> here, ServerWorld world) {
        LongSet all = new LongOpenHashSet();
        for (PlayerSnap snap : here) {
            if (wasHere(snap)) continue;
            if (snap.world == world) all.add(ChunkPos.toLong(BlockPos.ofFloored(snap.pos)));
            for (Belonging b : snap.theirs) if (b.world == world) all.add(b.chunk());
        }
        return all;
    }

    /** A friend who came after the save keeps the horse they came with. It was in their file then and not in the world. */
    private static void bringBelongings(Save save, List<PlayerSnap> here, Copier.Restore restore) {
        for (PlayerSnap snap : here) {
            for (Belonging b : snap.theirs) {
                WorldJournal wj = save.journals.get(b.world);
                if (wj == null || wj.entities.containsKey(b.record.uuid())) continue;
                Entity e = b.record.entity();
                int id = e.getId();
                restore.root(b.record.node());
                if (e.getId() != id) e.setId(id);
                WorldAccess.addEntity(b.world, e);
                if (WorldAccess.isInWorld(b.world, e)) unseen.add(new Unseen(b.world, e, WorldAccess.freshTracker(b.world, e)));
            }
        }
    }

    static void restoreTicks(ServerWorld world, WorldChunk chunk, WorldJournal.Ticks t, long time) {
        if (chunk.getBlockTickScheduler() instanceof ChunkTickScheduler<Block> b) {
            restoreTicks(world.getBlockTickScheduler(), b, chunk.getPos(), t.blocks(), t.waitingBlocks(), time);
        }
        if (chunk.getFluidTickScheduler() instanceof ChunkTickScheduler<Fluid> f) {
            restoreTicks(world.getFluidTickScheduler(), f, chunk.getPos(), t.fluids(), t.waitingFluids(), time);
        }
    }

    /** @param time the world's time at the save */
    private static <T> void restoreTicks(WorldTickScheduler<T> all, ChunkTickScheduler<T> here, ChunkPos pos, List<OrderedTick<T>> inLine,
                                         List<Tick<T>> waiting, long time) {
        // Null once the chunk has come to life.
        List<Tick<T>> now = WorldAccess.waiting(here);
        boolean asleep = now != null, keeps = asleep && now.equals(waiting);
        // Puts the waiting ones in line, where they can be taken out like the others.
        if (asleep && !keeps) here.disable(time);
        here.removeTicksIf(x -> true);
        WorldAccess.forgetTickSchedule(all, pos);
        if (asleep && !keeps) WorldAccess.setWaiting(here, waiting);
        for (OrderedTick<T> tick : inLine) all.scheduleTick(tick);
        // The chunk has come to life since. For the save it does so right away, or a clock in there would never run again.
        int turn = -waiting.size();
        if (!asleep) for (Tick<T> tick : waiting) all.scheduleTick(tick.createOrderedTick(time, turn++));
    }

    private static void restorePlayers(List<PlayerSnap> here, Copier.Restore restore) {
        for (PlayerSnap snap : here) {
            ServerPlayerEntity now = snap.player;
            int id = now.getId();
            SyncedClientOptions options = now.getClientOptions();
            PublicPlayerSession session = now.getSession();
            ChunkSectionPos before = now.getWatchedSection();
            restore.root(snap.node);
            if (now.getId() != id) now.setId(id);
            // How far someone wants to see and which language they speak has nothing to do with the world.
            now.setClientOptions(options);
            if (snap.gone) {
                if (Party.exact(now.networkHandler)) restoreHandler(snap, restore);
                else now.setSession(session);
                continue;
            }
            if (!Party.exact(now.networkHandler)) {
                // Their game stays as it is and gets told what's different, so what the two agreed on still counts.
                now.setSession(session);
                now.setWatchedSection(before);
                WorldAccess.updateSection(now);
                snap.world.getChunkManager().chunkLoadingManager.updatePosition(now);
                continue;
            }
            restoreHandler(snap, restore);

            // The server's idea of which chunks your game has follows your position: move it back with you, then
            // put back exactly what it believed at the save.
            Object filter = WorldAccess.chunkFilter(now);
            Copier.Node sender = WorldAccess.copySender(now.networkHandler);
            now.setWatchedSection(before);
            WorldAccess.updateSection(now);
            snap.world.getChunkManager().chunkLoadingManager.updatePosition(now);
            WorldAccess.setChunkFilter(now, filter);
            new Copier.Restore().root(sender);
            now.setWatchedSection(snap.watched);
        }
    }

    private static void restoreHandler(PlayerSnap snap, Copier.Restore restore) {
        if (snap.handler == null) return;
        Runnable keepAlive = WorldAccess.keepAlive(snap.player.networkHandler);
        restore.root(snap.handler);
        keepAlive.run();
    }

    private void restoreTrackers(ServerWorld world, WorldJournal wj, Copier.Restore restore) {
        Map<Integer, Object> trackers = WorldAccess.trackers(world.getChunkManager().chunkLoadingManager);
        for (WorldJournal.EntityRecord r : wj.entities.values()) {
            Object tracker = trackers.get(r.entity().getId());
            if (tracker == null || !WorldAccess.isInUse(world, r.entity())) continue;
            if (r.tracker() != null) {
                restore.into(r.tracker(), tracker);
                continue;
            }
            // Read from disk after the save, so your screen (put back to the save) doesn't have it, while the tracker
            // thinks it does. Start a new tracker that nobody sees yet; showUnseen shows it once the game carries on.
            Entity e = r.entity();
            if (WorldAccess.isInWorld(world, e)) unseen.add(new Unseen(world, e, WorldAccess.freshTracker(world, e)));
        }
    }

    /** What everyone's game was told about the other players. */
    private static void restorePlayerTrackers(MinecraftServer server, List<PlayerSnap> here, Copier.Restore restore) {
        for (PlayerSnap snap : here) {
            Object tracker = WorldAccess.trackers(snap.world.getChunkManager().chunkLoadingManager).get(snap.player.getId());
            if (tracker == null) continue;
            if (snap.tracker != null && snap.id == snap.player.getId()) restore.into(snap.tracker, tracker);
            else unseen.add(new Unseen(snap.world, snap.player, WorldAccess.freshPlayerTracker(snap.world, snap.player)));
        }
        // Only games that went back by themselves show what everyone was shown at the save.
        for (ServerWorld world : server.getWorlds()) {
            for (Object tracker : WorldAccess.trackers(world.getChunkManager().chunkLoadingManager).values()) WorldAccess.forgetListeners(tracker, listener -> !Party.exact(listener));
        }
    }

    /**
     * Friends who aren't here: when they come back, they have what they had at the save. The ones who were in the world
     * then leave it right there, so what they rode and threw goes with them.
     *
     * @param away the ones whose file says something else right now
     */
    private void sendHome(MinecraftServer server, List<PlayerSnap> away, Save save, Copier.Restore restore) {
        Set<UUID> joining = WorldAccess.joining(server);
        for (PlayerSnap snap : away) {
            ServerPlayerEntity player = snap.player;
            restore.root(snap.node);
            for (Belonging b : snap.theirs) restore.root(b.record.node());
            player.setServerWorld(snap.world);
            WorldAccess.sendHome(server, player);
            if (joining.contains(player.getUuid())) misplaced.add(player.getUuid());
        }
        leaving.clear();
        leavers.clear();
        for (PlayerSnap snap : everyone.all()) {
            if (server.getPlayerManager().getPlayer(snap.player.getUuid()) != null) continue;
            snap.player.vehicle = null;
            if (wasHere(snap)) leavers.add(snap.player);
            for (Belonging b : snap.theirs) {
                WorldJournal wj = save.journals.get(b.world);
                if (wj != null && wj.entities.containsKey(b.record.uuid())) leaving.add(b.record.entity());
                else b.record.entity().removalReason = Entity.RemovalReason.UNLOADED_WITH_PLAYER;
            }
        }
    }

    /** What leaves the world together with friends who were here at the save, and those friends. Server thread only. */
    private static final List<Entity> leaving = new ArrayList<>();
    private static final List<ServerPlayerEntity> leavers = new ArrayList<>();

    // ================================================================ entities that weren't there at the save

    private record Unseen(ServerWorld world, Entity entity, @Nullable Object tracker) {
    }

    /** Entities the last rewind kept that your screen doesn't have yet. Server thread only. */
    private static final List<Unseen> unseen = new ArrayList<>();
    /** Spare entity numbers, far above any the game counts up to. Server thread only. */
    private static int spareNumber = 1 << 30;

    /**
     * Sends the chunks a player should see but doesn't have. A chunk is normally sent once, when it finishes loading. If
     * that was after the save, the rewind took it off the screen again while the world still counts it as sent.
     */
    public void sendMissingChunks(MinecraftServer server, LongSet onScreen) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            // Everyone else's game was just told about its chunks.
            PlayerSnap snap = players.get(player.getUuid());
            if (snap == null || !Party.exact(player.networkHandler)) continue;
            LongSet there = Party.isHost(player.networkHandler) ? onScreen : snap.seen;
            ServerChunkLoadingManager manager = player.getEntityWorld().getChunkManager().chunkLoadingManager;
            player.getChunkFilter().forEach(pos -> {
                if (there.contains(pos.toLong())) return;
                WorldChunk chunk = manager.getPostProcessedChunk(pos.toLong());
                if (chunk != null) player.networkHandler.chunkDataSender.add(chunk);
            });
        }
    }

    /**
     * How far everyone sees is a setting, and those stay as they are now. A game that went back by itself only knows what
     * it was at the save though, and which chunks belong to that.
     */
    public void tellDistances(MinecraftServer server) {
        int view = server.getPlayerManager().getViewDistance(), simulation = server.getPlayerManager().getSimulationDistance();
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (!Party.exact(player.networkHandler)) continue;
            if (view != viewDistance) player.networkHandler.sendPacket(new ChunkLoadDistanceS2CPacket(view));
            if (simulation != simulationDistance) player.networkHandler.sendPacket(new SimulationDistanceS2CPacket(simulation));
            if (!player.isRemoved()) WorldAccess.seeAsFarAsNow(player);
        }
    }

    /** Tells the games that went back by themselves who has come and gone since. For them nobody has. */
    public void introduce(MinecraftServer server) {
        for (Entity e : leaving) if (!e.isRemoved()) e.setRemoved(Entity.RemovalReason.UNLOADED_WITH_PLAYER);
        for (ServerBossBar bar : leavers.isEmpty() ? List.<ServerBossBar>of() : WorldAccess.bossBars(server)) leavers.forEach(bar::removePlayer);
        leaving.clear();
        leavers.clear();
        List<ServerPlayerEntity> now = server.getPlayerManager().getPlayerList();
        List<UUID> left = new ArrayList<>();
        IntList numbers = new IntArrayList();
        List<ServerPlayerEntity> came = new ArrayList<>();
        for (PlayerSnap snap : players.values()) {
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(snap.player.getUuid());
            if (player == null) left.add(snap.player.getUuid());
            if (player == null || player.getId() != snap.id) numbers.add(snap.id);
        }
        for (ServerPlayerEntity player : now) {
            PlayerSnap snap = players.get(player.getUuid());
            if (snap == null || snap.connection != player.networkHandler) came.add(player);
        }
        for (ServerPlayerEntity player : now) {
            if (!Party.exact(player.networkHandler)) continue;
            if (!numbers.isEmpty()) player.networkHandler.sendPacket(new EntitiesDestroyS2CPacket(numbers));
            if (!left.isEmpty()) player.networkHandler.sendPacket(new PlayerRemoveS2CPacket(left));
            if (!came.isEmpty()) player.networkHandler.sendPacket(PlayerListS2CPacket.entryFromPlayer(came));
        }
        WorldAccess.startLocatorBarOver(server, players.keySet());
    }

    /** The game is carrying on: anything sent from here on reaches your screen, so show the entities it's missing. */
    public static void showUnseen() {
        for (Unseen u : unseen) {
            if (u.tracker != null && WorldAccess.trackers(u.world.getChunkManager().chunkLoadingManager).get(u.entity.getId()) == u.tracker) {
                WorldAccess.showTo(u.tracker, u.world.getPlayers());
            }
        }
        unseen.clear();
    }

    /**
     * A rewind winds the entity counter back, so new entities get the numbers they got the first time. Entities read
     * from disk after the save already hold some of those numbers, and two entities sharing one crashes the world.
     * Called right before an entity goes into any list sorted by number: if its number is taken, it gets a spare one.
     */
    public static void giveFreeNumber(@Nullable Object holder, Entity entity) {
        if (holder != null && holder != entity) entity.setId(spareNumber++);
    }

    // ================================================================ the checker

    /** Captures the same objects again (server thread) and lists what differs from the save. */
    public Copier.Diff check(int max) {
        Copier.Diff diff = new Copier.Diff(max);
        Copier.Capture now = new Copier.Capture();
        for (Snapshot r : roots) {
            diff.compare(r.name, r.node, r.skip != null ? now.root(r.target, r.skip) : now.root(r.target));
        }
        for (PlayerSnap p : players.values()) {
            ServerPlayerEntity live = p.world.getServer().getPlayerManager().getPlayer(p.player.getUuid());
            if (live == null) continue;
            diff.compare("player " + live.getName().getString(), p.node, now.root(live));
        }
        return diff;
    }

    /** A full copy of the server right now, for comparing two runs of the same ticks. Server thread. */
    public static List<Snapshot> snapshot(MinecraftServer server) {
        List<Snapshot> out = new ArrayList<>();
        Copier.Capture cap = new Copier.Capture();
        for (ServerWorld world : server.getWorlds()) {
            Set<Object> skip = WorldAccess.worldSkips(world);
            out.add(new Snapshot("world " + name(world), cap.root(world, skip), world, skip));
            for (Entity e : world.iterateEntities()) {
                out.add(new Snapshot("entity " + e.getType().getUntranslatedName() + " " + e.getUuid(), cap.root(e), e, null));
            }
            for (PersistentState state : WorldAccess.persistentStates(world)) {
                // Stopwatches run on the real clock, which is never the same in two runs.
                if (state instanceof ChunkTicketManager || state instanceof StopwatchPersistentState) continue;
                out.add(new Snapshot("saved data " + state.getClass().getSimpleName() + " in " + name(world),
                        cap.root(state), state, null));
            }
        }
        new ServerState().addServerRoots(server, cap, out);
        return out;
    }
}
