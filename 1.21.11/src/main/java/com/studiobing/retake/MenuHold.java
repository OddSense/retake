package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import com.studiobing.retake.ui.SavesScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Util;

/**
 * Holds still what keeps going while the saves menu is open. The game pauses the world by itself, but not the music,
 * the shimmer on enchanted things, the messages in the corner or stopwatches. With those held too, the menu closes on the very
 * moment it opened at, so the Retake Cutter app can leave it out of a video and nobody can tell.
 *
 * <p>With friends in the world the game wouldn't pause it for a menu. For this one it does, and everyone's game stands still
 * with yours. In a friend's world it's this one that stands still, for as long as they have theirs open.
 */
public final class MenuHold {
    private static boolean on;
    /** It's the host's menu, and not one in this game. */
    private static boolean hosts;
    private static long patterns;
    private static long lastFrame;
    private static long start;
    private static double cursorX, cursorY;
    /** The frame the game's clock stopped at for the menu, in milliseconds, or -1. */
    private static long stoppedAt = -1;

    /** The menu is coming up. Also called when it's back from asking whether to delete a save. */
    public static void start(MinecraftClient client) {
        if (on || client.world == null) return;
        on = true;
        hosts = !Party.inCharge(client);
        if (!hosts) Party.hold(true);
        TakeLog.menu(true);
        start = lastFrame = Util.getMeasuringTimeMs();
        patterns = RealClock.pattern(lastFrame);
        RealClock.holdPatterns(patterns);
        client.getSoundManager().pauseAllExcept(SoundCategory.UI);
        cursorX = Access.cursorX(client.mouse);
        cursorY = Access.cursorY(client.mouse);
    }

    /** Start of every frame, after the keys and clicks that can close the menu. */
    static void onFrame(MinecraftClient client) {
        if (!on) return;
        long now = Util.getMeasuringTimeMs();
        RealClock.shift(client, now - lastFrame);
        lastFrame = now;
        Screen screen = client.currentScreen;
        if (hosts ? Follower.held() : screen instanceof SavesScreen || screen instanceof ConfirmScreen) return;
        end();
        SoundManager sounds = client.getSoundManager();
        if (hosts) {
            sounds.resumeAll();
            Access.clearKeyPresses();
            return;
        }
        // Or the click on Done is still heard after the menu is gone.
        sounds.stopSounds(null, SoundCategory.UI);
        if (screen == null || client.world == null) return;
        // The menu was opened on top of another screen. The game only lets sounds carry on once no screen is left.
        sounds.resumeAll();
        if (screen.shouldPause()) sounds.pauseAllExcept(SoundCategory.MUSIC, SoundCategory.UI);
        Access.moveCursor(client, cursorX, cursorY);
    }

    /** The menu is gone, or a rewind is about to take it away. */
    static void end() {
        if (!on) return;
        on = false;
        if (!hosts) Party.hold(false);
        TakeLog.menu(false);
        RealClock.runPatterns(patterns);
        IntegratedServer server = MinecraftClient.getInstance().getServer();
        long held = Util.getMeasuringTimeMs() - start;
        if (Timeline.alive(server)) server.execute(() -> Access.shiftStopwatches(server, held));
    }

    /** A rewind is about to take the menu away, and sets the game's clock anyway. */
    static void leave() {
        end();
        stoppedAt = -1;
    }

    /** End of every frame, when the game tells its clock whether to stand still until the next one. */
    public static void onClock(MinecraftClient client, boolean paused) {
        if (!on && stoppedAt < 0) return;
        long frame = Access.lastTimeMillis((RenderTickCounter.Dynamic) client.getRenderTickCounter());
        if (on) {
            if (paused && stoppedAt < 0) stoppedAt = frame;
            return;
        }
        long still = frame - stoppedAt, gone = GameClock.wholeSteps(still);
        stoppedAt = -1;
        GameClock.setBehind(GameClock.behind() + still - gone);
        TakeLog.stoodStill(gone);
    }

    /** Whether the menu is open, so no new music may start. */
    public static boolean on() {
        return on;
    }

    private MenuHold() {
    }
}
