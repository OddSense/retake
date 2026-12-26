package com.studiobing.retake.state;

import com.studiobing.retake.Save;
import com.studiobing.retake.Saves;
import com.studiobing.retake.copy.Copier;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;

/**
 * Writes saved blocks and block entities back into live chunks, and then fixes up everything the game normally works
 * out from blocks: heightmaps, which sections are empty, light, and (on the server) points of interest like beds.
 *
 * <p>Sections are swapped whole instead of setting blocks one by one, because setting a block runs game logic (a
 * removed chest drops its items, placed sand starts falling). A rewind must not run any game logic.
 */
final class Blocks {
    /** Positions whose block changed during this rewind, per world, for the follow-up passes. */
    private static final List<Changed> changed = new ArrayList<>();

    /** Whether the current rewind changed anything that has to be drawn again. Render thread only. */
    static boolean redraw;

    private record Changed(LevelChunk chunk, BlockPos pos, BlockState before, BlockState after) {
    }

    static void writeSection(LevelChunk chunk, int index, LevelChunkSection saved, boolean client) {
        LevelChunkSection[] live = chunk.getSections();
        LevelChunkSection current = live[index];
        if (current == saved || WorldAccess.storedAlike(current.getStates(), saved.getStates())
                && WorldAccess.storedAlike(current.getBiomes(), saved.getBiomes())) return;
        Level world = chunk.getLevel();
        int sectionY = chunk.getSectionYFromSectionIndex(index);
        ChunkPos cp = chunk.getPos();
        int baseX = cp.getMinBlockX(), baseY = SectionPos.sectionToBlockCoord(sectionY), baseZ = cp.getMinBlockZ();

        // Which of the 27 sections around (and including) this one show a block that differs.
        int touched = 0;
        List<Changed> differs = new ArrayList<>();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState before = current.getBlockState(x, y, z);
                    BlockState after = saved.getBlockState(x, y, z);
                    if (before == after) continue;
                    differs.add(new Changed(chunk, new BlockPos(baseX + x, baseY + y, baseZ + z), before, after));
                    touched |= around(x, y, z);
                }
            }
        }
        boolean otherBiomes = !sameBiomes(current, saved);
        // A door opened and closed again leaves nothing to put back, and nothing to draw again.
        if (differs.isEmpty() && !otherBiomes) return;
        // Every other save that is recording still needs this section as it is right now.
        journalForOthers(chunk, index);

        // Built through the normal constructor, not copy(): it runs calculateCounts, which is where mods such as
        // Lithium set up their own per-section data. A copy() section has none, and the next block change crashes.
        LevelChunkSection fresh = new LevelChunkSection(saved.getStates().copy(), saved.getBiomes().copy());
        boolean wasEmpty = current.hasOnlyAir();
        changed.addAll(differs);
        live[index] = fresh;

        boolean nowEmpty = fresh.hasOnlyAir();
        if (wasEmpty != nowEmpty) {
            SectionPos sp = SectionPos.of(cp, sectionY);
            world.getChunkSource().getLightEngine().updateSectionStatus(sp, nowEmpty);
            world.getChunkSource().onSectionEmptinessChanged(cp.x(), sectionY, cp.z(), nowEmpty);
        }
        chunk.markUnsaved();
        if (client) {
            // Changed light schedules its own redraws, so only sections touching a changed block are asked for here.
            redraw = true;
            if (otherBiomes) screen.mixColorsAgain(cp);
            for (int i = 0; i < 27; i++) {
                if (otherBiomes || (touched & 1 << i) != 0) screen.drawAgain(cp.x + i % 3 - 1, sectionY + i / 9 - 1, cp.z + i / 3 % 3 - 1);
            }
        }
    }

    /** What shows a world. A server has none. */
    public interface Screen {
        void drawAgain(int sectionX, int sectionY, int sectionZ);

        /** Grass, leaves and water have other colors there now. */
        default void mixColorsAgain(ChunkPos pos) {
        }
    }

    public static Screen screen = (x, y, z) -> { };

    /** The sections that have to be drawn again when the block at this spot changes: its own, and any it borders. */
    static int around(int x, int y, int z) {
        int out = 0;
        for (int dy = y == 0 ? -1 : 0; dy <= (y == 15 ? 1 : 0); dy++) {
            for (int dz = z == 0 ? -1 : 0; dz <= (z == 15 ? 1 : 0); dz++) {
                for (int dx = x == 0 ? -1 : 0; dx <= (x == 15 ? 1 : 0); dx++) {
                    out |= 1 << (dy + 1) * 9 + (dz + 1) * 3 + dx + 1;
                }
            }
        }
        return out;
    }

    private static boolean sameBiomes(LevelChunkSection a, LevelChunkSection b) {
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) if (a.getNoiseBiome(x, y, z) != b.getNoiseBiome(x, y, z)) return false;
            }
        }
        return true;
    }

    private static void journalForOthers(LevelChunk chunk, int index) {
        Save restoring = Journals.restoring;
        LevelChunkSection copy = null;
        for (Save save : Saves.active) {
            if (save == restoring) continue;
            WorldJournal wj = save.journals.get(chunk.getLevel());
            if (wj == null) continue;
            if (wj.client && wj.chunksAtSave.get(chunk.getPos().pack()) != chunk) continue;
            copy = Journals.copySection(wj, chunk, index, copy);
        }
    }

    /** Puts one block entity back: the same object with its saved data, or nothing if there was none. */
    static void restoreBlockEntity(LevelChunk chunk, BlockPos pos, Object saved, Copier.Restore restore) {
        Save restoring = Journals.restoring;
        Object copy = null;
        for (Save save : Saves.active) {
            if (save == restoring) continue;
            WorldJournal wj = save.journals.get(chunk.getLevel());
            if (wj == null || (wj.client && wj.chunksAtSave.get(chunk.getPos().pack()) != chunk)) continue;
            copy = Journals.copyBlockEntity(wj, chunk, pos, copy);
        }
        BlockEntity live = chunk.getBlockEntities().get(pos);
        if (saved == WorldJournal.NONE) {
            if (live != null) {
                removeQuietly(chunk, pos, live);
                drawAgain(chunk, pos);
            }
            return;
        }
        WorldJournal.BeRecord r = (WorldJournal.BeRecord) saved;
        if (live != null && live != r.be()) removeQuietly(chunk, pos, live);
        restore.root(r.node());
        if (chunk.getBlockEntities().get(pos) != r.be()) {
            chunk.addAndRegisterBlockEntity(r.be());
            drawAgain(chunk, pos);
        } else WorldAccess.updateTicker(chunk, r.be());
    }

    /** A drawn section remembers the chests and signs in it, so it has to be drawn again when one is swapped. */
    private static void drawAgain(LevelChunk chunk, BlockPos pos) {
        if (!chunk.getLevel().isClientSide()) return;
        redraw = true;
        screen.drawAgain(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }

    /**
     * Takes a block entity out without the game reacting: removing one by itself never drops items (that happens
     * when its block is broken, which a rewind doesn't do).
     */
    private static void removeQuietly(LevelChunk chunk, BlockPos pos, BlockEntity be) {
        chunk.removeBlockEntity(pos);
        if (!be.isRemoved()) be.setRemoved();
    }

    /** After all sections of a world are back: heightmaps, sky light sources, light checks, beds and other POIs. */
    static void finishServer(ServerLevel world) {
        finish(world);
    }

    static void finishClient(Level world) {
        finish(world);
    }

    private static void finish(Level world) {
        LevelLightEngine light = world.getChunkSource().getLightEngine();
        java.util.Set<LevelChunk> chunks = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Changed c : changed) if (c.chunk.getLevel() == world) chunks.add(c.chunk);
        // Before any light is asked for: a server works that out on another thread, which begins once there's enough of it and
        // doesn't wait for the rest. With the surface of the take that's thrown away it would get it wrong for good.
        for (LevelChunk chunk : chunks) {
            EnumSet<Heightmap.Types> types = EnumSet.noneOf(Heightmap.Types.class);
            for (var e : chunk.getHeightmaps()) types.add(e.getKey());
            Heightmap.primeHeightmaps(chunk, types);
            chunk.getSkyLightSources().fillFrom(chunk);
        }
        for (Changed c : changed) {
            if (c.chunk.getLevel() != world) continue;
            if (LightEngine.hasDifferentLightProperties(c.before, c.after)) light.checkBlock(c.pos);
            if (world instanceof ServerLevel sw) sw.updatePOIOnBlockStateChange(c.pos, c.before, c.after);
        }
        changed.removeIf(c -> c.chunk.getLevel() == world);
    }

    private Blocks() {
    }
}
