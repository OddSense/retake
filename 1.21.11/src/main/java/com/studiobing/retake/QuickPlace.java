package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.block.pattern.CachedBlockPosition;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PlaceableOnWaterItem;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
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
    public static void onPress(InputUtil.Key button) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!Settings.quickPlace() || !Access.boundTo(client.options.useKey, button) || !ready(client)) return;
        ClientPlayerEntity player = client.player;
        if (!switchSlot(client.options, player) || !holdsBlock(player)) return;
        // What the last frame showed in the crosshair, or what's there since a click after that frame.
        Access.aim(client);
        // With no room for a block, the next tick may still find some. In slow motion that's too far off: by then
        // you could be looking anywhere, and a block would show up there.
        if (!SlowMotion.slowed() && !fits(client, player)) return;
        Access.tellView(player);
        Access.use(client);
        Access.setItemUseCooldown(client, USUAL_PAUSE);
        Access.forgetPresses(client.options.useKey);
    }

    /** Whether the game would do something with the click if the tick was right now. */
    private static boolean ready(MinecraftClient client) {
        if (client.getServer() == null && !Remote.on() || client.world == null || client.player == null || client.interactionManager == null) return false;
        if (client.currentScreen != null || client.getOverlay() != null || client.isPaused()) return false;
        if (Timeline.clientFrozen || Curtain.up() || Checker.active()) return false;
        ClientPlayerEntity player = client.player;
        if (player.isDead() || player.isSpectator() || player.isUsingItem() || player.isRiding() || client.getCameraEntity() != player) return false;
        return !client.interactionManager.isBreakingBlock() && !waitsForOthers(client.options);
    }

    /** What the game goes through before it places anything: these can change what you hold, or open a screen. */
    private static boolean waitsForOthers(GameOptions keys) {
        for (KeyBinding key : new KeyBinding[]{keys.inventoryKey, keys.swapHandsKey, keys.dropKey, keys.chatKey, keys.commandKey,
                keys.advancementsKey, keys.socialInteractionsKey, keys.quickActionsKey}) {
            if (Access.presses(key) > 0) return true;
        }
        // A hit comes first too. In slow motion that would hold up every block for the rest of a long tick.
        return Access.presses(keys.attackKey) > 0 && !SlowMotion.slowed();
    }

    /** Number keys wait for the tick as well, and the click has to be with the slot that was picked before it. */
    private static boolean switchSlot(GameOptions keys, ClientPlayerEntity player) {
        boolean wholeHotbar = player.isInCreativeMode() && (keys.saveToolbarActivatorKey.isPressed() || keys.loadToolbarActivatorKey.isPressed());
        for (int slot = 0; slot < keys.hotbarKeys.length; slot++) {
            if (Access.presses(keys.hotbarKeys[slot]) == 0) continue;
            if (wholeHotbar) return false;
            Access.forgetPresses(keys.hotbarKeys[slot]);
            player.getInventory().setSelectedSlot(slot);
        }
        return true;
    }

    private static boolean holdsBlock(ClientPlayerEntity player) {
        return player.getMainHandStack().getItem() instanceof BlockItem || player.getOffHandStack().getItem() instanceof BlockItem;
    }

    /** Whether there's room for the block you're holding right where you're looking. */
    private static boolean fits(MinecraftClient client, ClientPlayerEntity player) {
        for (Hand hand : Hand.values()) {
            ItemStack stack = player.getStackInHand(hand);
            if (!(stack.getItem() instanceof BlockItem block)) continue;
            BlockHitResult spot = spot(client, player, block);
            if (spot == null) return false;
            if (!player.getAbilities().allowModifyWorld && !stack.canPlaceOn(new CachedBlockPosition(client.world, spot.getBlockPos(), false))) return false;
            return Access.fits(block, new ItemPlacementContext(player, hand, stack, spot));
        }
        return false;
    }

    private static @Nullable BlockHitResult spot(MinecraftClient client, ClientPlayerEntity player, BlockItem block) {
        // Lily pads go on the water you look at, and the crosshair goes right through that.
        if (block instanceof PlaceableOnWaterItem) return Access.onWater(client.world, player);
        return client.crosshairTarget instanceof BlockHitResult spot && spot.getType() == HitResult.Type.BLOCK ? spot : null;
    }

    private QuickPlace() {
    }
}
