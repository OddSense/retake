package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import net.minecraft.block.entity.CampfireBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.chunk.BlockEntityTickInvoker;

import java.util.ArrayList;
import java.util.List;

/**
 * Smoke over a campfire, ash in the Nether, falling leaves. A world that was just opened has none, and it takes seconds until the
 * air is full of them. Here that's done in one go, behind the picture.
 */
public final class Drifting {
    /** About as long as the smoke of a campfire lasts. */
    private static final int TICKS = 120;

    public static void grow(MinecraftClient client) {
        ClientWorld world = client.world;
        ClientPlayerEntity you = client.player;
        if (world == null || you == null) return;
        try {
            List<BlockEntityTickInvoker> campfires = new ArrayList<>(world.blockEntityTickers);
            campfires.addAll(world.pendingBlockEntityTickers);
            campfires.removeIf(one -> one.isRemoved() || !(world.getBlockEntity(one.getPos()) instanceof CampfireBlockEntity));
            for (int i = 0; i < TICKS; i++) {
                world.doRandomBlockDisplayTicks(you.getBlockX(), you.getBlockY(), you.getBlockZ());
                campfires.forEach(BlockEntityTickInvoker::tick);
                client.particleManager.tick();
            }
        } catch (RuntimeException e) {
            Retake.LOG.warn("Couldn't fill the air", e);
        }
    }

    private Drifting() {
    }
}
