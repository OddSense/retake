package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.option.KeyBinding;

/**
 * Opening a world makes a save by itself, called Initial Join. A world only ever has one, and it's never deleted
 * on its own.
 *
 * <p>It waits until everything in view is there, or its picture would be of a half loaded world. Playing before that
 * makes it right away: a moment later you'd have changed something already.
 */
final class InitialJoin {
    private static final int QUIET_TICKS = 16;
    /** Something in view might never stop changing, like a redstone clock. */
    private static final int MAX_TICKS = 200;
    private static boolean wanted;
    private static int ticks, quietTicks, chunks;

    /** You're in a world, and its saves are listed. */
    static void joined(MinecraftClient client) {
        // Behind the curtain you're going back to a save, not opening the world.
        wanted = client.getServer() != null && !Curtain.up() && Saves.all.stream().noneMatch(save -> save.initial);
        ticks = quietTicks = chunks = 0;
    }

    /** Whether it's still to come. */
    static boolean waiting() {
        return wanted;
    }

    static void tick(MinecraftClient client) {
        if (!wanted || client.currentScreen instanceof LevelLoadingScreen) return;
        // Nothing happens while the game is paused, and the menu would be in the picture.
        if (client.currentScreen != null && client.currentScreen.shouldPause()) return;
        ticks++;
        int loaded = client.world.getChunkManager().getLoadedChunkCount();
        quietTicks = loaded == chunks && Access.terrainReady(client.worldRenderer) ? quietTicks + 1 : 0;
        chunks = loaded;
        boolean settled = quietTicks >= QUIET_TICKS && WarmUp.done() || ticks >= MAX_TICKS;
        if ((settled || playing(client)) && Timeline.requestSave(client, true)) wanted = false;
    }

    /** Looking around doesn't count, that changes nothing. */
    private static boolean playing(MinecraftClient client) {
        if (client.currentScreen != null) return true;
        for (KeyBinding key : client.options.allKeys) {
            // Going back to an older save, or to the menu for one, has nothing to do with this world's first moment.
            if (key.isPressed() && key != Retake.rewindKey && key != Retake.secondsKey && key != Retake.savesKey) return true;
        }
        return false;
    }

    private InitialJoin() {
    }
}
