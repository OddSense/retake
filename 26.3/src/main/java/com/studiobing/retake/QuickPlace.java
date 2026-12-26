package com.studiobing.retake;

import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.state.Access;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;

/**
 * Places a block the moment you click instead of at the next tick, so there can be any number of them in one tick.
 *
 * <p>The game only counts your clicks, and its next tick goes through them. By then they're all for the one spot you're
 * looking at, and once the first has filled it there's no room for the others. Here every click is done right away, for
 * the spot it was made on. The world gets them in the same order and has all of them in its own next tick.
 *
 * <p>Holding the button isn't clicking, so that still places one every four ticks.
 */
public final class QuickPlace {
    /** A click right before a tick, the way the game counts it: that tick takes one off right away. */
    private static final int USUAL_PAUSE = 4 + 1;

    /** Render thread: a key or mouse button went down, and the game has just counted it. */
    public static void onPress(InputConstants.Key button) {
        Minecraft client = Minecraft.getInstance();
        if (!Settings.quickPlace() || !Access.boundTo(client.options.keyUse, button) || !ready(client)) return;
        LocalPlayer player = client.player;
        if (!switchSlot(client.options, player) || !holdsBlock(player)) return;
        // What the last frame showed in the crosshair, or what's there since a click after that frame.
        Access.aim(client);
        // With no room for a block, the next tick may still find some. In slow motion that's too far off: by then
        // you could be looking anywhere, and a block would show up there.
        if (!SlowMotion.slowed() && !fits(client, player)) return;
        Access.tellView(player);
        Access.use(client);
        Access.setItemUseCooldown(client, USUAL_PAUSE);
        Access.forgetPresses(client.options.keyUse);
    }

    /** Whether the game would do something with the click if the tick was right now. */
    private static boolean ready(Minecraft client) {
        if (client.getSingleplayerServer() == null && !Remote.on() || client.level == null || client.player == null || client.gameMode == null) return false;
        if (client.gui.screen() != null || client.gui.overlay() != null || client.isPaused()) return false;
        if (Timeline.clientFrozen || Curtain.up() || Checker.active()) return false;
        LocalPlayer player = client.player;
        if (player.isDeadOrDying() || player.isSpectator() || player.isUsingItem() || player.isHandsBusy() || client.getCameraEntity() != player) return false;
        return !client.gameMode.isDestroying() && !waitsForOthers(client.options);
    }

    /** What the game goes through before it places anything: these can change what you hold, or open a screen. */
    private static boolean waitsForOthers(Options keys) {
        for (KeyMapping key : new KeyMapping[]{keys.keyInventory, keys.keySwapOffhand, keys.keyDrop, keys.keyChat, keys.keyCommand,
                keys.keyAdvancements, keys.keySocialInteractions, keys.keyQuickActions}) {
            if (Access.presses(key) > 0) return true;
        }
        // A hit comes first too. In slow motion that would hold up every block for the rest of a long tick.
        return Access.presses(keys.keyAttack) > 0 && !SlowMotion.slowed();
    }

    /** Number keys wait for the tick as well, and the click has to be with the slot that was picked before it. */
    private static boolean switchSlot(Options keys, LocalPlayer player) {
        boolean wholeHotbar = player.hasInfiniteMaterials() && (keys.keySaveHotbarActivator.isDown() || keys.keyLoadHotbarActivator.isDown());
        for (int slot = 0; slot < keys.keyHotbarSlots.length; slot++) {
            if (Access.presses(keys.keyHotbarSlots[slot]) == 0) continue;
            if (wholeHotbar) return false;
            Access.forgetPresses(keys.keyHotbarSlots[slot]);
            player.getInventory().setSelectedSlot(slot);
        }
        return true;
    }

    private static boolean holdsBlock(LocalPlayer player) {
        return player.getMainHandItem().getItem() instanceof BlockItem || player.getOffhandItem().getItem() instanceof BlockItem;
    }

    /** Whether there's room for the block you're holding right where you're looking. */
    private static boolean fits(Minecraft client, LocalPlayer player) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (!(stack.getItem() instanceof BlockItem block)) continue;
            BlockHitResult spot = spot(client, player, block);
            if (spot == null) return false;
            if (!player.getAbilities().mayBuild && !stack.canPlaceOnBlockInAdventureMode(new BlockInWorld(client.level, spot.getBlockPos(), false))) return false;
            return Access.fits(block, new BlockPlaceContext(player, hand, stack, spot));
        }
        return false;
    }

    private static @Nullable BlockHitResult spot(Minecraft client, LocalPlayer player, BlockItem block) {
        // Lily pads go on the water you look at, and the crosshair goes right through that.
        if (block instanceof PlaceOnWaterBlockItem) return Access.onWater(client.level, player);
        return client.hitResult instanceof BlockHitResult spot && spot.getType() == HitResult.Type.BLOCK ? spot : null;
    }

    private QuickPlace() {
    }
}
