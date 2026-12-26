package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Smoke over a campfire, ash in the Nether, falling leaves. A world that was just opened has none, and it takes seconds until the
 * air is full of them. Here that's done in one go, behind the picture.
 */
public final class Drifting {
    /** About as long as the smoke of a campfire lasts. */
    private static final int TICKS = 120;

    public static void grow(Minecraft client) {
        ClientLevel world = client.level;
        LocalPlayer you = client.player;
        if (world == null || you == null) return;
        try {
            List<TickingBlockEntity> campfires = new ArrayList<>(world.blockEntityTickers);
            campfires.addAll(world.pendingBlockEntityTickers);
            campfires.removeIf(one -> one.isRemoved() || !(world.getBlockEntity(one.getPos()) instanceof CampfireBlockEntity));
            for (int i = 0; i < TICKS; i++) {
                world.animateTick(you.getBlockX(), you.getBlockY(), you.getBlockZ());
                campfires.forEach(TickingBlockEntity::tick);
                client.particleEngine.tick();
            }
        } catch (RuntimeException e) {
            Retake.LOG.warn("Couldn't fill the air", e);
        }
    }

    private Drifting() {
    }
}
