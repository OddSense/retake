package com.studiobing.retake.state;

import com.studiobing.retake.copy.Copier;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.ChestLidAnimator;
import net.minecraft.block.entity.ConduitBlockEntity;
import net.minecraft.block.entity.EnchantingTableBlockEntity;
import net.minecraft.block.entity.EnderChestBlockEntity;
import net.minecraft.block.entity.MobSpawnerBlockEntity;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.block.entity.SkullBlockEntity;
import net.minecraft.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.block.entity.VaultBlockEntity;
import net.minecraft.block.spawner.MobSpawnerLogic;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.WorldChunk;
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
            case MobSpawnerBlockEntity spawner -> new Part(spawner.getLogic(), MobSpawnerLogic.class);
            case TrialSpawnerBlockEntity spawner -> new Part(spawner.getSpawner().getData(), spawner.getSpawner().getData().getClass());
            case VaultBlockEntity vault -> new Part(vault.getClientData(), vault.getClientData().getClass());
            // The jaws of a dragon's.
            case SkullBlockEntity head -> new Part(head, SkullBlockEntity.class, false, head.poweredTicks > 0);
            case ChestBlockEntity chest -> lid(chest.lidAnimator);
            case EnderChestBlockEntity chest -> lid(chest.lidAnimator);
            case ShulkerBoxBlockEntity box -> new Part(box, ShulkerBoxBlockEntity.class, box.viewerCount > 0, box.animationProgress > 0 || box.lastAnimationProgress > 0);
            default -> null;
        };
    }

    private static Part lid(ChestLidAnimator lid) {
        return new Part(lid, ChestLidAnimator.class, lid.open, lid.progress > 0 || lid.lastProgress > 0);
    }

    /** Null if there's nothing to say about it. */
    static Stance.@Nullable Block note(BlockEntity be) {
        Part part = part(be);
        if (part == null || !part.moves) return null;
        Stance.Block b = new Stance.Block();
        b.x = be.getPos().getX();
        b.y = be.getPos().getY();
        b.z = be.getPos().getZ();
        b.open = part.open;
        b.numbers = Copier.numbers(part.of, part.as);
        return b;
    }

    /** At a save. */
    static void note(MinecraftClient client, List<Stance.Block> notes) {
        ChunkPos here = client.player.getChunkPos();
        for (int x = here.x - CHUNKS; x <= here.x + CHUNKS; x++) {
            for (int z = here.z - CHUNKS; z <= here.z + CHUNKS; z++) {
                WorldChunk chunk = client.world.getChunkManager().getWorldChunk(x, z);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    Stance.Block b = notes.size() < MOST ? note(be) : null;
                    if (b != null) notes.add(b);
                }
            }
        }
    }

    /** Right before a reopened save is copied. */
    static void show(MinecraftClient client, List<Stance.Block> notes) {
        for (Stance.Block b : notes) {
            BlockPos pos = new BlockPos(b.x, b.y, b.z);
            BlockEntity be = client.world.getBlockEntity(pos);
            // If nobody has it open anymore, nothing would ever close it again.
            if (b.open && client.world.getPlayers().stream().noneMatch(player -> pos.isWithinDistance(player.getEntityPos(), REACH)
                    && (player != client.player || player.currentScreenHandler.syncId != 0))) continue;
            if (be != null) show(be, b);
        }
    }

    static void show(BlockEntity be, Stance.Block b) {
        Part part = part(be);
        if (part == null) return;
        if (Copier.setNumbers(part.of, part.as, b.numbers) && be instanceof ShulkerBoxBlockEntity box) {
            box.animationStage = !b.open ? ShulkerBoxBlockEntity.AnimationStage.CLOSING
                    : box.animationProgress >= 1 ? ShulkerBoxBlockEntity.AnimationStage.OPENED : ShulkerBoxBlockEntity.AnimationStage.OPENING;
        }
    }

    private MovingBlocks() {
    }
}
