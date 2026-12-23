package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import com.studiobing.retake.Saves;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.DimensionDataStorage;

/**
 * The hooks that keep every save's copy-on-write journal up to date. Each one runs on the thread that owns the world
 * being changed (server worlds on the server thread, the drawn world on the render thread), so a journal is only ever
 * touched by one thread.
 */
public final class Journals {
    /** Set while a rewind is writing blocks back, so its own writes still get journaled for the other saves. */
    static @Nullable Save restoring;

    private static @Nullable WorldJournal journal(Save save, Level world) {
        return save.journals.get(world);
    }

    /** Before any block in a chunk changes. */
    public static void beforeBlockChange(LevelChunk chunk, BlockPos pos) {
        Level world = chunk.getLevel();
        if (world instanceof ServerLevel sw) StoredSaves.beforeChange(sw, chunk);
        if (Saves.active.isEmpty()) return;
        int index = chunk.getSectionIndex(pos.getY());
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null) continue;
            if (wj.client && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            copySection(wj, chunk, index);
            copyBlockEntity(wj, chunk, pos);
        }
    }

    /** The game just wrote a chunk to the world's files. */
    public static void onServerChunkWritten(ServerLevel world, ChunkPos pos) {
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj != null) wj.writtenSince.add(pos.toLong());
        }
    }

    /** Before a block entity's data, presence or ticker changes. */
    public static void beforeBlockEntityChange(Level world, BlockPos pos) {
        if (Saves.active.isEmpty() || world == null) return;
        LevelChunk chunk = loadedChunk(world, pos);
        if (chunk == null) return;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj == null) continue;
            if (wj.client && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            copyBlockEntity(wj, chunk, pos);
        }
    }

    /** The client is about to overwrite a whole chunk it already had with fresh data from the server. */
    public static void beforeChunkReload(LevelChunk chunk) {
        if (Saves.active.isEmpty()) return;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getLevel());
            if (wj == null || !wj.client || wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) continue;
            for (int i = 0; i < chunk.getSections().length; i++) copySection(wj, chunk, i);
            for (BlockPos pos : chunk.getBlockEntities().keySet().toArray(BlockPos[]::new)) copyBlockEntity(wj, chunk, pos);
        }
    }

    /** The client is about to drop a chunk. Keep what's needed to put it back: its light and block entities. */
    public static void beforeClientChunkDrop(LevelChunk chunk) {
        if (Saves.active.isEmpty()) return;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getLevel());
            if (wj == null || !wj.client) continue;
            if (wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk || wj.unloaded.containsKey(chunk)) continue;
            for (BlockPos pos : chunk.getBlockEntities().keySet().toArray(BlockPos[]::new)) copyBlockEntity(wj, chunk, pos);
            wj.unloaded.put(chunk, captureLight(chunk));
        }
    }

    /**
     * A server chunk finished loading. If it wasn't loaded at the save, it has sat untouched on disk since before the
     * save, so its scheduled ticks and block entities are remembered as they are now.
     */
    public static void onServerChunkLoaded(LevelChunk chunk) {
        if (Saves.active.isEmpty() || !(chunk.getLevel() instanceof ServerLevel)) return;
        long key = chunk.getPos().toLong();
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, chunk.getLevel());
            if (wj == null || wj.loadedAtSave.contains(key) || !wj.loadedSince.add(key)) continue;
            wj.ticks.put(key, ServerState.captureTicks(chunk));
            wj.inhabited.put(key, chunk.getInhabitedTime());
            for (BlockPos pos : chunk.getBlockEntities().keySet().toArray(BlockPos[]::new)) copyBlockEntity(wj, chunk, pos);
        }
    }

    /** Saved data was read for the first time ({@code state}), or is about to be made ({@code null}). */
    public static void onStateRead(DimensionDataStorage manager, SavedDataType<?> type, @Nullable SavedData state) {
        for (Save save : Saves.active) {
            for (WorldJournal wj : save.journals.values()) {
                if (!(wj.world instanceof ServerLevel sw) || sw.getDataStorage() != manager) continue;
                if (wj.statesAtSave.containsKey(type) || wj.statesSince.containsKey(type)) continue;
                wj.statesSince.put(type, state == null ? WorldJournal.NONE : new Copier.Capture().root(state));
            }
        }
    }

    /** The beds and workstations of a chunk were read. They sat there untouched since before the save. */
    public static void onPlacesRead(PoiManager storage, ChunkPos pos) {
        if (!(Access.worldOf(storage) instanceof ServerLevel world)) return;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, world);
            if (wj != null && wj.placesKnown.add(pos.toLong())) {
                Access.placesTaken(storage, pos, world, wj.placesTaken);
            }
        }
    }

    /** The entities of a chunk are about to be read, so a rewind has to bring that chunk back too. */
    public static void onEntitiesReading(PersistentEntitySectionManager<?> manager, long chunk) {
        for (Save save : Saves.active) {
            for (WorldJournal wj : save.journals.values()) {
                if (Access.isManagerOf(manager, wj.world)) wj.entitiesReadSince.add(chunk);
            }
        }
    }

    /** An entity came to be: a mob spawned, an item dropped, or something arrived from another dimension. */
    public static void onServerEntityMade(Entity entity) {
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, entity.level());
            if (wj == null || wj.client || wj.entities.containsKey(entity.getUUID())) continue;
            wj.madeSince.add(entity.getUUID());
        }
    }

    /**
     * An entity was read from disk, or came with newly made land. If it wasn't made after the save, it hasn't been
     * touched since, so this is how it has to be after a rewind.
     */
    public static void onServerEntityRead(Entity entity) {
        if (Saves.active.isEmpty()) return;
        for (Save save : Saves.active) {
            WorldJournal wj = journal(save, entity.level());
            if (wj == null || wj.client || wj.entities.containsKey(entity.getUUID())) continue;
            wj.entitiesReadSince.add(entity.chunkPosition().toLong());
            // Dying does this: what you dropped is written to disk once you respawn far away, and read again later.
            if (wj.madeSince.contains(entity.getUUID())) continue;
            Copier.Capture capture = new Copier.Capture();
            wj.entities.put(entity.getUUID(), new WorldJournal.EntityRecord(entity, entity.getUUID(), capture.root(entity), null));
        }
    }

    // ---------------------------------------------------------------- copying

    static void copySection(WorldJournal wj, LevelChunk chunk, int index) {
        LevelChunkSection[] live = chunk.getSections();
        if (index < 0 || index >= live.length) return;
        long key = chunk.getPos().toLong();
        LevelChunkSection[] saved = wj.sections.get(key);
        if (saved == null) {
            saved = new LevelChunkSection[live.length];
            wj.sections.put(key, saved);
        }
        if (saved[index] == null) saved[index] = live[index].copy();
    }

    /** Every block entity in these chunks, for a brand new journal. */
    static void copyBlockEntities(WorldJournal wj, List<LevelChunk> chunks) {
        List<BlockPos> positions = new ArrayList<>();
        List<BlockEntity> found = new ArrayList<>();
        for (LevelChunk chunk : chunks) {
            for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
                if (e.getValue().isRemoved()) {
                    wj.blockEntities.put(e.getKey().immutable(), WorldJournal.NONE);
                } else {
                    positions.add(e.getKey().immutable());
                    found.add(e.getValue());
                }
            }
        }
        Copier.Node[] nodes = Together.capture(found, true);
        for (int i = 0; i < nodes.length; i++) wj.blockEntities.put(positions.get(i), new WorldJournal.BeRecord(found.get(i), nodes[i]));
    }

    static void copyBlockEntity(WorldJournal wj, LevelChunk chunk, BlockPos pos) {
        if (wj.blockEntities.containsKey(pos)) return;
        BlockEntity be = chunk.getBlockEntities().get(pos);
        if (be == null && !wj.client) be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        BlockPos key = pos.immutable();
        if (be == null || be.isRemoved()) {
            wj.blockEntities.put(key, WorldJournal.NONE);
        } else {
            wj.blockEntities.put(key, new WorldJournal.BeRecord(be, new Copier.Capture().root(be)));
        }
    }

    static WorldJournal.Unloaded captureLight(LevelChunk chunk) {
        LevelLightEngine light = chunk.getLevel().getLightEngine();
        int bottom = light.getMinLightSection();
        int height = light.getMaxLightSection() - bottom;
        DataLayer[] block = new DataLayer[height];
        DataLayer[] sky = new DataLayer[height];
        ChunkPos pos = chunk.getPos();
        for (int i = 0; i < height; i++) {
            SectionPos sp = SectionPos.of(pos, bottom + i);
            DataLayer b = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(sp);
            DataLayer s = light.getLayerListener(LightLayer.SKY).getDataLayerData(sp);
            block[i] = b == null ? null : b.copy();
            sky[i] = s == null ? null : s.copy();
        }
        return new WorldJournal.Unloaded(block, sky, java.util.List.of());
    }

    static @Nullable LevelChunk loadedChunk(Level world, BlockPos pos) {
        if (world instanceof ServerLevel sw) {
            return sw.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        }
        return world.getChunkSource().getChunk(pos.getX() >> 4, pos.getZ() >> 4, false);
    }

    private Journals() {
    }
}
