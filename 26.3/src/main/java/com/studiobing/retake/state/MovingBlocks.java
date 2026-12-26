package com.studiobing.retake.state;

import com.studiobing.retake.copy.Copier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChestLidController;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The book over an enchanting table, the mob in a spawner, the lid of a chest: only your game knows how far those are, and the
 * world's files don't. Without this the book would open and the lid would swing up after every rewind to a save from an earlier
 * session.
 */
final class MovingBlocks {
    /** Farther away the game draws none of them. */
    private static final int CHUNKS = 4;
    private static final int MOST = 1000;
    /** Farther away nobody can have one open. */
    private static final int REACH = 10;

    /** What knows how far it is, and whether that's worth a note. */
    private record Part(Object of, Class<?> as, boolean open, boolean moves) {
        Part(Object of, Class<?> as) {
            this(of, as, false, true);
        }
    }

    private static @Nullable Part part(BlockEntity be) {
        return switch (be) {
            case EnchantingTableBlockEntity table -> new Part(table, EnchantingTableBlockEntity.class);
            case ConduitBlockEntity conduit -> new Part(conduit, ConduitBlockEntity.class);
            case SpawnerBlockEntity spawner -> new Part(spawner.getSpawner(), BaseSpawner.class);
            case TrialSpawnerBlockEntity spawner -> new Part(spawner.getTrialSpawner().getStateData(), spawner.getTrialSpawner().getStateData().getClass());
            case VaultBlockEntity vault -> new Part(vault.getClientData(), vault.getClientData().getClass());
            // The jaws of a dragon's.
            case SkullBlockEntity head -> new Part(head, SkullBlockEntity.class, false, head.animationTickCount > 0);
            case ChestBlockEntity chest -> lid(chest.chestLidController);
            case EnderChestBlockEntity chest -> lid(chest.chestLidController);
            case ShulkerBoxBlockEntity box -> new Part(box, ShulkerBoxBlockEntity.class, box.openCount > 0, box.progress > 0 || box.progressOld > 0);
            default -> null;
        };
    }

    private static Part lid(ChestLidController lid) {
        return new Part(lid, ChestLidController.class, lid.shouldBeOpen, lid.openness > 0 || lid.oOpenness > 0);
    }

    /** Null if there's nothing to say about it. */
    static Stance.@Nullable Block note(BlockEntity be) {
        Part part = part(be);
        if (part == null || !part.moves) return null;
        Stance.Block b = new Stance.Block();
        b.x = be.getBlockPos().getX();
        b.y = be.getBlockPos().getY();
        b.z = be.getBlockPos().getZ();
        b.open = part.open;
        b.numbers = Copier.numbers(part.of, part.as);
        return b;
    }

    /** At a save. */
    static void note(Minecraft client, List<Stance.Block> notes) {
        ChunkPos here = client.player.chunkPosition();
        for (int x = here.x - CHUNKS; x <= here.x + CHUNKS; x++) {
            for (int z = here.z - CHUNKS; z <= here.z + CHUNKS; z++) {
                LevelChunk chunk = client.level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    Stance.Block b = notes.size() < MOST ? note(be) : null;
                    if (b != null) notes.add(b);
                }
            }
        }
    }

    /** Right before a reopened save is copied. */
    static void show(Minecraft client, List<Stance.Block> notes) {
        for (Stance.Block b : notes) {
            BlockPos pos = new BlockPos(b.x, b.y, b.z);
            BlockEntity be = client.level.getBlockEntity(pos);
            // If nobody has it open anymore, nothing would ever close it again.
            if (b.open && client.level.players().stream().noneMatch(player -> pos.closerToCenterThan(player.position(), REACH)
                    && (player != client.player || player.containerMenu.containerId != 0))) continue;
            if (be != null) show(be, b);
        }
    }

    static void show(BlockEntity be, Stance.Block b) {
        Part part = part(be);
        if (part == null) return;
        if (Copier.setNumbers(part.of, part.as, b.numbers) && be instanceof ShulkerBoxBlockEntity box) {
            box.animationStatus = !b.open ? ShulkerBoxBlockEntity.AnimationStatus.CLOSING
                    : box.progress >= 1 ? ShulkerBoxBlockEntity.AnimationStatus.OPENED : ShulkerBoxBlockEntity.AnimationStatus.OPENING;
        }
    }

    private MovingBlocks() {
    }
}
