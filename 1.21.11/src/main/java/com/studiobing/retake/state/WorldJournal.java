package com.studiobing.retake.state;

import java.util.Optional;
import net.minecraft.block.RedstoneTorchBlock;
import net.minecraft.world.PersistentStateType;
import net.minecraft.world.PersistentState;
import com.studiobing.retake.copy.Copier;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.fluid.Fluid;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkNibbleArray;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.tick.OrderedTick;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything one save remembers about one world (a server dimension, or the world your game draws).
 *
 * <p>Blocks are copy-on-write: nothing is copied when you save. The first time a 16×16×16 section changes afterwards,
 * its state from the save moment is copied here. That keeps saving instant in a huge world, which matters because a
 * stutter at the save moment would show up in the recording.
 */
public final class WorldJournal {
    public final World world;
    public final boolean client;

    /** Chunk position → section copies as they were at the save (null where the section hasn't changed since). */
    final Long2ObjectOpenHashMap<ChunkSection[]> sections = new Long2ObjectOpenHashMap<>();
    /** Block position → the block entity there at the save, or {@link #NONE}. First change after the save wins. */
    final Map<BlockPos, Object> blockEntities = new HashMap<>();

    // ---- server worlds
    final LongOpenHashSet loadedAtSave = new LongOpenHashSet();
    final LongOpenHashSet loadedSince = new LongOpenHashSet();
    /** Chunks the game wrote to the world's files since the save, so the files hold something newer than the save. */
    final LongOpenHashSet writtenSince = new LongOpenHashSet();
    final Long2ObjectOpenHashMap<Ticks> ticks = new Long2ObjectOpenHashMap<>();
    final Long2LongOpenHashMap inhabited = new Long2LongOpenHashMap();
    /** Chunks whose entities were read since. That can happen just before the chunk itself is there. */
    final LongOpenHashSet entitiesReadSince = new LongOpenHashSet();
    /** Saved data (maps, raids) known at the save, and what was read or made since: a copy, or {@link #NONE} if it's new. */
    final Map<PersistentStateType<?>, Optional<PersistentState>> statesAtSave = new HashMap<>();
    final Map<PersistentStateType<?>, Object> statesSince = new HashMap<>();
    /** Chunks whose beds and workstations are remembered, and how many spots are left at the ones in use. */
    final LongOpenHashSet placesKnown = new LongOpenHashSet();
    final Map<BlockPos, Integer> placesTaken = new HashMap<>();
    /** Redstone torches that switched off lately, which is what makes them burn out. */
    List<RedstoneTorchBlock.BurnoutEntry> burnouts = List.of();
    /** Entities that existed at the save, plus ones read from disk later (they were sitting on disk at the save). */
    final Map<UUID, EntityRecord> entities = new LinkedHashMap<>();
    /** Entities that came to be since the save. Some end up on disk too, when their chunk unloads. */
    final Set<UUID> madeSince = new HashSet<>();

    /** Whose turn comes when: entities in the world, entities within their section, and blocks like spawners. */
    final Map<UUID, Integer> turns = new HashMap<>();
    final Map<UUID, Integer> places = new HashMap<>();
    final Map<BlockPos, Integer> blockTurns = new HashMap<>();
    /** Chunks whose entities were moving. */
    final LongOpenHashSet tickingAtSave = new LongOpenHashSet();
    /** The world's time when its chunks last had their turn. The time since then is added to how long each was lived in. */
    long lastChunkTurn;

    // ---- the client world
    final Long2ObjectOpenHashMap<WorldChunk> chunksAtSave = new Long2ObjectOpenHashMap<>();
    final IdentityHashMap<WorldChunk, Unloaded> unloaded = new IdentityHashMap<>();
    final List<EntityRecord> clientEntities = new ArrayList<>();
    int centerX, centerZ, radius;

    static final Object NONE = new Object();

    WorldJournal(World world, boolean client) {
        this.world = world;
        this.client = client;
    }

    record BeRecord(BlockEntity be, Copier.Node node) {
    }

    record EntityRecord(Entity entity, UUID uuid, Copier.Node node, Copier.Node tracker) {
    }

    record Ticks(List<OrderedTick<Block>> blocks, List<OrderedTick<Fluid>> fluids) {
        /** Most chunks have nothing going on, and there are thousands of them. */
        static final Ticks NONE = new Ticks(List.of(), List.of());
    }

    /** What a client chunk held when it was dropped after the save, so it can be put back exactly. */
    record Unloaded(ChunkNibbleArray[] blockLight, ChunkNibbleArray[] skyLight, List<BeRecord> blockEntities) {
    }
}
