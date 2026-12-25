package com.studiobing.retake.state;

import java.util.Optional;
import com.studiobing.retake.Party;
import com.studiobing.retake.Save;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.RemoteChatSession;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Stopwatches;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The server half of a save: every dimension's world state, every loaded entity and what the server's entity tracker
 * last told your game about it, every player, and the server-wide pieces (scoreboard, boss bars, tick rate, the
 * numbering of new entities).
 *
 * <p>Friends make it less simple: by the time of a rewind some may have come and others gone, and not everyone's game goes
 * back by itself (see {@link Party}). Whoever wasn't here at the save goes back to how they came in.
 *
 * <p>Runs on the server thread, between two ticks.
 */
public final class ServerState {
    private final List<Snapshot> roots = new ArrayList<>();
    private final Map<UUID, PlayerSnap> players = new HashMap<>();
    private int ticks;
    private int ticksUntilAutosave;
    private int nextEntityId;
    private long luck;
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
     */
    private record PlayerSnap(ServerPlayer player, ServerLevel world, Copier.Node node, Copier.Node handler,
                              ServerGamePacketListenerImpl connection, int id, Copier.@Nullable Node tracker, LongSet seen,
                              SectionPos watched, Vec3 pos, float yaw, float pitch) {
    }

    /** How everyone but you was when they came in. */
    private static final Map<UUID, PlayerSnap> ARRIVED = new ConcurrentHashMap<>();

    // ================================================================ capture

    private static int lastSize = 8192;

    /** Everything a save copies, for practice runs. */
    public static List<Consumer<Copier.Capture>> everything(MinecraftServer server) {
        List<Consumer<Copier.Capture>> out = new ArrayList<>();
        for (ServerLevel world : server.getAllLevels()) {
            for (Entity e : world.getAllEntities()) out.add(c -> c.root(e));
            Set<Object> skip = Access.worldSkips(world);
            out.add(c -> c.root(world, skip));
        }
        return out;
    }

    public static ServerState capture(MinecraftServer server, Save save) {
        ServerState s = new ServerState();
        Copier.Capture capture = new Copier.Capture(lastSize);
        s.ticks = Access.serverTicks(server);
        s.ticksUntilAutosave = Access.ticksUntilAutosave(server);
        s.nextEntityId = Access.nextEntityId();
        s.luck = Luck.server();

        for (ServerLevel world : server.getAllLevels()) {
            WorldJournal wj = new WorldJournal(world, false);
            save.journals.put(world, wj);
            s.captureWorld(world, wj, capture);
        }
        for (ServerPlayer p : server.getPlayerList().getPlayers()) s.players.put(p.getUUID(), copyPlayer(p, capture));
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

    private static PlayerSnap copyPlayer(ServerPlayer p, Copier.Capture capture) {
        ServerLevel world = p.level();
        Object tracker = Party.any() ? Access.trackers(world.getChunkSource().chunkMap).get(p.getId()) : null;
        return new PlayerSnap(p, world, capture.root(p, Access.playerSkips(p)), capture.root(p.connection), p.connection, p.getId(),
                tracker == null ? null : new Copier.Capture().root(tracker),
                Party.isHost(p.connection) ? LongSets.EMPTY_SET : Access.chunksSent(p),
                p.getLastSectionPos(), p.position(), p.getYRot(), p.getXRot());
    }

    /** Server thread: a friend just came in. */
    public static void arrived(ServerPlayer player) {
        ARRIVED.put(player.getUUID(), copyPlayer(player, new Copier.Capture()));
    }

    /** They left again. */
    public static void left(UUID player) {
        ARRIVED.remove(player);
    }

    public static void allLeft() {
        ARRIVED.clear();
    }

    /** What everyone who's here now goes back to. */
    private List<PlayerSnap> here(MinecraftServer server) {
        List<PlayerSnap> here = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            PlayerSnap snap = players.get(p.getUUID());
            if (snap == null) snap = ARRIVED.get(p.getUUID());
            if (snap != null) here.add(snap);
        }
        return here;
    }

    /** Whether anyone but you is here, or was at the save. */
    private boolean together() {
        return Party.any() || players.size() > 1;
    }

    /** Hands out every copy in here, once. */
    public List<Copier.Node> takeCopies() {
        List<Copier.Node> all = copies;
        copies = List.of();
        return all;
    }

    private void captureWorld(ServerLevel world, WorldJournal wj, Copier.Capture capture) {
        ChunkMap manager = world.getChunkSource().chunkMap;
        List<LevelChunk> chunks = new ArrayList<>();
        for (ChunkHolder holder : Access.chunkHolders(manager)) {
            LevelChunk chunk = loaded(holder);
            if (chunk == null) continue;
            long key = chunk.getPos().toLong();
            wj.loadedAtSave.add(key);
            wj.ticks.put(key, captureTicks(chunk));
            wj.inhabited.put(key, chunk.getInhabitedTime());
            if (world.entityManager.canPositionTick(chunk.getPos())) wj.tickingAtSave.add(key);
            chunks.add(chunk);
        }
        wj.lastChunkTurn = world.getChunkSource().lastInhabitedUpdate;
        Order.capture(world, wj);
        // Block entities can change without telling anyone (a chest's viewer count, a ticking furnace), so all of them
        // are copied now rather than when they change.
        copies.addAll(Journals.copyBlockEntities(wj, chunks));
        Map<Integer, Object> trackers = Access.trackers(manager);
        List<Entity> entities = new ArrayList<>();
        List<Object> tracked = new ArrayList<>();
        Set<Entity> hasTracker = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity e : Access.allEntities(world)) {
            if (e instanceof ServerPlayer) continue;
            boolean inUse = Access.isInUse(world, e);
            // Its chunk is on its way out, so it could be read from disk again by the time of a rewind.
            if (!inUse) wj.entitiesReadSince.add(e.chunkPosition().toLong());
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
            wj.entities.put(e.getUUID(), new WorldJournal.EntityRecord(e, e.getUUID(), nodes[i],
                    hasTracker.contains(e) ? nodes[t++] : null));
        }
        wj.statesAtSave.putAll(Access.states(world));
        Access.allPlacesTaken(world, wj.placesKnown, wj.placesTaken);
        wj.burnouts = Access.burnouts(world);
        Set<Object> skip = Access.worldSkips(world);
        roots.add(new Snapshot("world " + name(world), capture.root(world, skip), world, skip));
        for (SavedData state : Access.persistentStates(world)) {
            if (state instanceof TicketStorage) continue; // which chunks are loaded is the live game's business
            roots.add(new Snapshot("saved data " + state.getClass().getSimpleName() + " in " + name(world),
                    capture.root(state), state, null));
        }
    }

    private void addServerRoots(MinecraftServer server, Copier.Capture cap, List<Snapshot> out) {
        out.add(new Snapshot("scoreboard", cap.root(server.getScoreboard()), server.getScoreboard(), null));
        out.add(new Snapshot("boss bars", cap.root(server.getCustomBossEvents()), server.getCustomBossEvents(), null));
        out.add(new Snapshot("tick rate", cap.root(server.tickRateManager()), server.tickRateManager(), null));
        out.add(new Snapshot("id random", cap.root(Access.idRandom()), Access.idRandom(), null));
    }

    private static String name(ServerLevel world) {
        return world.dimension().identifier().toString();
    }

    static WorldJournal.Ticks captureTicks(LevelChunk chunk) {
        List<ScheduledTick<Block>> blocks = List.of();
        List<ScheduledTick<Fluid>> fluids = List.of();
        if (chunk.getBlockTicks() instanceof LevelChunkTicks<Block> b && b.count() > 0) blocks = b.getAll().toList();
        if (chunk.getFluidTicks() instanceof LevelChunkTicks<Fluid> f && f.count() > 0) fluids = f.getAll().toList();
        return blocks.isEmpty() && fluids.isEmpty() ? WorldJournal.Ticks.NONE : new WorldJournal.Ticks(blocks, fluids);
    }

    private static @Nullable LevelChunk loaded(ChunkHolder holder) {
        CompletableFuture<ChunkResult<LevelChunk>> f = holder.getFullChunkFuture();
        ChunkResult<LevelChunk> oc = f.getNow(null);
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
            List<PlayerSnap> here = here(server);
            bringPlayersBack(server, here);
            for (ServerLevel world : server.getAllLevels()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) restoreWorld(world, wj, restore);
            }
            TIMING.lap("chunks and blocks");
            restorePlayers(here, restore);
            for (ServerLevel world : server.getAllLevels()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) Access.waitForTicking(world, wj.tickingAtSave);
            }
            TIMING.lap("chunks coming to life");
            for (ServerLevel world : server.getAllLevels()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) restoreTrackers(world, wj, restore);
            }
            if (together()) {
                restorePlayerTrackers(server, here, restore);
                sendHome(server, restore);
                Access.fixRiding(server);
            }
            TIMING.lap("entities on screen");
            for (Snapshot r : roots) {
                restore.root(r.node);
                // The files may hold something newer by now, so it has to be written again.
                if (r.target instanceof SavedData state) state.setDirty();
            }
            for (ServerLevel world : server.getAllLevels()) {
                WorldJournal wj = save.journals.get(world);
                if (wj != null) restoreStates(world, wj, restore);
                LithiumLists.refresh(world);
            }
            for (PlayerSnap snap : here) Access.watchAdvancements(server, snap.player);
            Access.setServerTicks(server, ticks);
            Access.setTicksUntilAutosave(server, ticksUntilAutosave);
            Access.setNextEntityId(nextEntityId);
            Luck.setServer(luck);
            for (ServerLevel world : server.getAllLevels()) {
                WorldJournal wj = save.journals.get(world);
                if (wj == null) continue;
                LongOpenHashSet all = new LongOpenHashSet(wj.loadedAtSave);
                all.addAll(wj.loadedSince);
                all.addAll(wj.sections.keySet());
                for (long key : all) Access.clearBlockUpdates(world, key);
            }
        } finally {
            Journals.restoring = null;
        }
        TIMING.lap("everything else");
    }

    private void restoreWorld(ServerLevel world, WorldJournal wj, Copier.Restore restore) {
        // 1. Every chunk that matters has to be loaded: the ones loaded at the save, and the ones loaded since.
        LongOpenHashSet needed = new LongOpenHashSet(wj.loadedAtSave);
        needed.addAll(wj.loadedSince);
        needed.addAll(wj.sections.keySet());
        needed.addAll(wj.entitiesReadSince);
        for (BlockPos pos : wj.blockEntities.keySet()) needed.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        // Ask for all missing ones first, so they're read side by side instead of one after another.
        for (long key : needed) Access.startLoading(world, ChunkPos.getX(key), ChunkPos.getZ(key));
        for (long key : needed) world.getChunk(ChunkPos.getX(key), ChunkPos.getZ(key));
        Access.waitForEntities(world, needed);

        TIMING.lap("loading chunks");

        // 2. Blocks.
        for (var entry : wj.sections.long2ObjectEntrySet()) {
            LevelChunk chunk = world.getChunkSource().getChunkNow(ChunkPos.getX(entry.getLongKey()),
                    ChunkPos.getZ(entry.getLongKey()));
            if (chunk == null) continue;
            LevelChunkSection[] saved = entry.getValue();
            for (int i = 0; i < saved.length; i++) if (saved[i] != null) Blocks.writeSection(chunk, i, saved[i], false);
        }

        // 3. Block entities.
        for (Map.Entry<BlockPos, Object> e : wj.blockEntities.entrySet()) {
            LevelChunk chunk = world.getChunkSource().getChunkNow(e.getKey().getX() >> 4, e.getKey().getZ() >> 4);
            if (chunk != null) Blocks.restoreBlockEntity(chunk, e.getKey(), e.getValue(), restore);
        }

        // 4. Scheduled ticks and how long each chunk has been lived in.
        for (var entry : wj.ticks.long2ObjectEntrySet()) {
            LevelChunk chunk = world.getChunkSource().getChunkNow(ChunkPos.getX(entry.getLongKey()),
                    ChunkPos.getZ(entry.getLongKey()));
            if (chunk != null) restoreTicks(world, chunk, entry.getValue());
        }
        for (var entry : wj.inhabited.long2LongEntrySet()) {
            LevelChunk chunk = world.getChunkSource().getChunkNow(ChunkPos.getX(entry.getLongKey()),
                    ChunkPos.getZ(entry.getLongKey()));
            if (chunk != null) chunk.setInhabitedTime(entry.getLongValue());
        }

        world.getChunkSource().lastInhabitedUpdate = wj.lastChunkTurn;

        // 5. Entities. Anything that wasn't there goes quietly (no drops, no death); everything that was comes back
        //    as the very same object, so other things that point at it stay connected.
        Set<Entity> there = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity e : Access.allEntities(world)) {
            if (e instanceof ServerPlayer) continue;
            WorldJournal.EntityRecord r = wj.entities.get(e.getUUID());
            if (r == null) e.setRemoved(Entity.RemovalReason.DISCARDED);
            else if (r.entity() != e) e.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            else there.add(e);
        }
        // An entity keeps the number it has now. It only ever differs from the saved one if the entity had to take a
        // spare number since (see giveFreeNumber), and every list the world keeps is sorted by the current one.
        Map<Entity, Integer> numbers = new IdentityHashMap<>();
        for (WorldJournal.EntityRecord r : wj.entities.values()) numbers.put(r.entity(), r.entity().getId());
        for (WorldJournal.EntityRecord r : wj.entities.values()) restore.root(r.node());
        for (WorldJournal.EntityRecord r : wj.entities.values()) {
            Entity e = r.entity();
            if (e.getId() != numbers.get(e)) e.setId(numbers.get(e));
            if (e.level() != world) continue;
            if (there.contains(e)) Access.updateSection(e);
            else Access.addEntity(world, e);
        }
        Blocks.finishServer(world);
        for (long key : wj.writtenSince) {
            LevelChunk chunk = world.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk != null) chunk.markUnsaved(); // the files may hold something newer by now
        }
    }

    /** Maps and other saved data: ones read since the save go back to how they were read, ones made since are gone. */
    private static void restoreStates(ServerLevel world, WorldJournal wj, Copier.Restore restore) {
        Map<SavedDataType<?>, Optional<SavedData>> live = Access.states(world);
        live.putAll(wj.statesAtSave);
        for (Map.Entry<SavedDataType<?>, Object> e : wj.statesSince.entrySet()) {
            if (e.getValue() instanceof Copier.Node node) {
                restore.root(node);
                SavedData state = (SavedData) node.target;
                state.setDirty();
                live.put(e.getKey(), Optional.of(state));
            } else {
                live.put(e.getKey(), Optional.empty());
            }
        }
        Access.setBurnouts(world, wj.burnouts);
    }

    /** The very last thing before the game carries on, because everything put back until then goes to the end of the line. */
    public static void restoreOrder(MinecraftServer server, Save save) {
        for (ServerLevel world : server.getAllLevels()) {
            WorldJournal wj = save.journals.get(world);
            if (wj != null) Order.restore(world, wj);
        }
    }

    /**
     * Which beds and workstations are taken. The game only updates its list of them after the blocks are back, so this
     * waits until the game carries on.
     */
    public static void restorePlaces(MinecraftServer server, Save save) {
        for (ServerLevel world : server.getAllLevels()) {
            WorldJournal wj = save.journals.get(world);
            if (wj != null) Access.restorePlaces(world, wj.placesKnown, wj.placesTaken);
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
            ServerPlayer now = server.getPlayerList().getPlayer(snap.player.getUUID());
            ServerPlayer then = snap.player;
            if (now == then && now.level() == snap.world && !now.isRemoved()) continue;
            if (!now.isRemoved()) now.level().removePlayerImmediately(now, Entity.RemovalReason.CHANGED_DIMENSION);
            if (now != then) Access.replacePlayer(server, now, then);
            then.unsetRemoved();
            // The one their own game knows them by. It's a new one each time they come in.
            then.setId(now.getId());
            then.setServerLevel(snap.world);
            then.snapTo(snap.pos, snap.yaw, snap.pitch);
            snap.world.addDuringTeleport(then);
        }
    }

    private void restoreTicks(ServerLevel world, LevelChunk chunk, WorldJournal.Ticks t) {
        ChunkPos pos = chunk.getPos();
        if (chunk.getBlockTicks() instanceof LevelChunkTicks<Block> b) b.removeIf(x -> true);
        if (chunk.getFluidTicks() instanceof LevelChunkTicks<Fluid> f) f.removeIf(x -> true);
        LevelTicks<Block> blocks = world.getBlockTicks();
        LevelTicks<Fluid> fluids = world.getFluidTicks();
        Access.forgetTickSchedule(blocks, pos);
        Access.forgetTickSchedule(fluids, pos);
        for (ScheduledTick<Block> tick : t.blocks()) blocks.schedule(tick);
        for (ScheduledTick<Fluid> tick : t.fluids()) fluids.schedule(tick);
    }

    private static void restorePlayers(List<PlayerSnap> here, Copier.Restore restore) {
        for (PlayerSnap snap : here) {
            ServerPlayer now = snap.player;
            int id = now.getId();
            ClientInformation options = now.clientInformation();
            RemoteChatSession session = now.getChatSession();
            SectionPos before = now.getLastSectionPos();
            restore.root(snap.node);
            if (now.getId() != id) now.setId(id);
            if (!Party.exact(now.connection)) {
                // Their game stays as it is and gets told what's different, so what the two agreed on still counts.
                now.updateOptions(options);
                now.setChatSession(session);
                now.setLastSectionPos(before);
                Access.updateSection(now);
                snap.world.getChunkSource().chunkMap.move(now);
                continue;
            }
            Runnable keepAlive = Access.keepAlive(now.connection);
            restore.root(snap.handler);
            keepAlive.run();

            // The server's idea of which chunks your game has follows your position: move it back with you, then
            // put back exactly what it believed at the save.
            Object filter = Access.chunkFilter(now);
            Copier.Node sender = Access.copySender(now.connection);
            now.setLastSectionPos(before);
            Access.updateSection(now);
            snap.world.getChunkSource().chunkMap.move(now);
            Access.setChunkFilter(now, filter);
            new Copier.Restore().root(sender);
            now.setLastSectionPos(snap.watched);
        }
    }

    private void restoreTrackers(ServerLevel world, WorldJournal wj, Copier.Restore restore) {
        Map<Integer, Object> trackers = Access.trackers(world.getChunkSource().chunkMap);
        for (WorldJournal.EntityRecord r : wj.entities.values()) {
            Object tracker = trackers.get(r.entity().getId());
            if (tracker == null || !Access.isInUse(world, r.entity())) continue;
            if (r.tracker() != null) {
                restore.into(r.tracker(), tracker);
                continue;
            }
            // Read from disk after the save, so your screen (put back to the save) doesn't have it, while the tracker
            // thinks it does. Start a new tracker that nobody sees yet; showUnseen shows it once the game carries on.
            Entity e = r.entity();
            if (Access.isInWorld(world, e)) unseen.add(new Unseen(world, e, Access.freshTracker(world, e)));
        }
    }

    /** What everyone's game was told about the other players. */
    private static void restorePlayerTrackers(MinecraftServer server, List<PlayerSnap> here, Copier.Restore restore) {
        for (PlayerSnap snap : here) {
            Object tracker = Access.trackers(snap.world.getChunkSource().chunkMap).get(snap.player.getId());
            if (tracker == null) continue;
            if (snap.tracker != null && snap.id == snap.player.getId()) restore.into(snap.tracker, tracker);
            else unseen.add(new Unseen(snap.world, snap.player, Access.freshPlayerTracker(snap.world, snap.player)));
        }
        // Only games that went back by themselves show what everyone was shown at the save.
        for (ServerLevel world : server.getAllLevels()) {
            for (Object tracker : Access.trackers(world.getChunkSource().chunkMap).values()) Access.forgetListeners(tracker, listener -> !Party.exact(listener));
        }
    }

    /** Whoever was here at the save and has left since: when they come back, they have what they had at the save. */
    private void sendHome(MinecraftServer server, Copier.Restore restore) {
        for (PlayerSnap snap : players.values()) {
            if (server.getPlayerList().getPlayer(snap.player.getUUID()) != null) continue;
            restore.root(snap.node);
            Access.sendHome(server, snap.player);
        }
    }

    // ================================================================ entities that weren't there at the save

    private record Unseen(ServerLevel world, Entity entity, @Nullable Object tracker) {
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
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // Everyone else's game was just told about its chunks.
            PlayerSnap snap = players.get(player.getUUID());
            if (snap == null || !Party.exact(player.connection)) continue;
            LongSet there = Party.isHost(player.connection) ? onScreen : snap.seen;
            ChunkMap manager = player.level().getChunkSource().chunkMap;
            player.getChunkTrackingView().forEach(pos -> {
                if (there.contains(pos.toLong())) return;
                LevelChunk chunk = manager.getChunkToSend(pos.toLong());
                if (chunk != null) player.connection.chunkSender.markChunkPendingToSend(chunk);
            });
        }
    }

    /** Tells the games that went back by themselves who has come and gone since. For them nobody has. */
    public void introduce(MinecraftServer server) {
        List<ServerPlayer> now = server.getPlayerList().getPlayers();
        List<UUID> left = new ArrayList<>();
        IntList numbers = new IntArrayList();
        List<ServerPlayer> came = new ArrayList<>();
        for (PlayerSnap snap : players.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(snap.player.getUUID());
            if (player == null) left.add(snap.player.getUUID());
            if (player == null || player.getId() != snap.id) numbers.add(snap.id);
        }
        for (ServerPlayer player : now) {
            PlayerSnap snap = players.get(player.getUUID());
            if (snap == null || snap.connection != player.connection) came.add(player);
        }
        for (ServerPlayer player : now) {
            if (!Party.exact(player.connection)) continue;
            if (!numbers.isEmpty()) player.connection.send(new ClientboundRemoveEntitiesPacket(numbers));
            if (!left.isEmpty()) player.connection.send(new ClientboundPlayerInfoRemovePacket(left));
            if (!came.isEmpty()) player.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(came));
        }
        Access.startLocatorBarOver(server, players.keySet());
    }

    /** The game is carrying on: anything sent from here on reaches your screen, so show the entities it's missing. */
    public static void showUnseen() {
        for (Unseen u : unseen) {
            if (u.tracker != null && Access.trackers(u.world.getChunkSource().chunkMap).get(u.entity.getId()) == u.tracker) {
                Access.showTo(u.tracker, u.world.players());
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
            ServerPlayer live = p.world.getServer().getPlayerList().getPlayer(p.player.getUUID());
            if (live == null) continue;
            diff.compare("player " + live.getName().getString(), p.node, now.root(live));
        }
        return diff;
    }

    /** A full copy of the server right now, for comparing two runs of the same ticks. Server thread. */
    public static List<Snapshot> snapshot(MinecraftServer server) {
        List<Snapshot> out = new ArrayList<>();
        Copier.Capture cap = new Copier.Capture();
        for (ServerLevel world : server.getAllLevels()) {
            Set<Object> skip = Access.worldSkips(world);
            out.add(new Snapshot("world " + name(world), cap.root(world, skip), world, skip));
            for (Entity e : world.getAllEntities()) {
                out.add(new Snapshot("entity " + e.getType().toShortString() + " " + e.getUUID(), cap.root(e), e, null));
            }
            for (SavedData state : Access.persistentStates(world)) {
                // Stopwatches run on the real clock, which is never the same in two runs.
                if (state instanceof TicketStorage || state instanceof Stopwatches) continue;
                out.add(new Snapshot("saved data " + state.getClass().getSimpleName() + " in " + name(world),
                        cap.root(state), state, null));
            }
        }
        new ServerState().addServerRoots(server, cap, out);
        return out;
    }
}
