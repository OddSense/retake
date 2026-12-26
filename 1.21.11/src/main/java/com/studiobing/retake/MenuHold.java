package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import com.studiobing.retake.ui.ModeratorScreen;
import com.studiobing.retake.ui.SavesScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/**
 * Holds still what keeps going while the saves menu is open. The game pauses the world by itself, but not the music,
 * the shimmer on enchanted things, the messages in the corner or stopwatches. With those held too, the menu closes on the very
 * moment it opened at, so the Retake Cutter app can leave it out of a video and nobody can tell.
 *
 * <p>With friends in the world the game wouldn't pause it for a menu. For this one it does, and everyone's game stands still
 * with yours. It's the same if the menu is in the game of someone else: for as long as that one is open, this one stands still.
 */
public final class MenuHold {
    private static boolean on;
    /** It's not up to a screen in this game when it's over, but to the host's game or a friend's. */
    private static boolean elsewhere;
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
        boolean hosting = client.getServer() != null;
        elsewhere = !hosting || !Moderator.you();
        if (hosting) Party.hold(true);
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
        if (elsewhere ? still() : isMenu(client.currentScreen)) return;
        // In a friend's world the menu waits for this to go away.
        boolean here = !elsewhere || Remote.menuGone();
        if (here && isMenu(client.currentScreen)) client.setScreen(Remote.under());
        end();
        SoundManager sounds = client.getSoundManager();
        if (elsewhere) Access.clearKeyPresses();
        if (!here) {
            sounds.resumeAll();
            return;
        }
        // Or the click on Done is still heard after the menu is gone.
        sounds.stopSounds(null, SoundCategory.UI);
        Screen screen = client.currentScreen;
        if (screen == null || client.world == null) return;
        // The menu was opened on top of another screen. The game only lets sounds carry on once no screen is left.
        sounds.resumeAll();
        IntegratedServer server = client.getServer();
        if (screen.shouldPause() && server != null && !server.isRemote()) sounds.pauseAllExcept(SoundCategory.MUSIC, SoundCategory.UI);
        Access.moveCursor(client, cursorX, cursorY);
    }

    /** Whether this is the saves menu, or a question it asks. */
    static boolean isMenu(@Nullable Screen screen) {
        return screen instanceof SavesScreen || screen instanceof ModeratorScreen || screen instanceof ConfirmScreen;
    }

    /** Whether everything stands still because of a saves menu that isn't this game's to close. Any thread. */
    public static boolean still() {
        return Follower.held() || Moderator.menu();
    }

    /** Whether what's in the open chest or bag has to stay as it is for now. */
    public static boolean handsOff(MinecraftClient client) {
        return still() && client.currentScreen instanceof HandledScreen<?>;
    }

    /** The game has no ticks now, but if the menu is in this one it needs them. */
    public static void tickMenu(MinecraftClient client) {
        if (isMenu(client.currentScreen)) client.currentScreen.tick();
    }

    /** The menu is gone, or a rewind is about to take it away. */
    static void end() {
        if (!on) return;
        on = false;
        IntegratedServer server = MinecraftClient.getInstance().getServer();
        if (server != null) Party.hold(false);
        // A rewind can come before it's said that the menu is gone.
        Moderator.menuGone();
        Remote.menuGone();
        TakeLog.menu(false);
        RealClock.runPatterns(patterns);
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
