package com.studiobing.retake;

import com.studiobing.retake.state.Access;
import com.studiobing.retake.ui.ModeratorScreen;
import com.studiobing.retake.ui.SavesScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundSource;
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
    public static void start(Minecraft client) {
        if (on || client.level == null) return;
        on = true;
        boolean hosting = client.getSingleplayerServer() != null;
        elsewhere = !hosting || !Moderator.you();
        if (hosting) Party.hold(true);
        TakeLog.menu(true);
        start = lastFrame = Util.getMillis();
        patterns = RealClock.pattern(lastFrame);
        RealClock.holdPatterns(patterns);
        client.getSoundManager().pauseAllExcept(SoundSource.UI);
        cursorX = Access.cursorX(client.mouseHandler);
        cursorY = Access.cursorY(client.mouseHandler);
    }

    /** Start of every frame, after the keys and clicks that can close the menu. */
    static void onFrame(Minecraft client) {
        if (!on) return;
        long now = Util.getMillis();
        RealClock.shift(client, now - lastFrame);
        lastFrame = now;
        if (elsewhere ? still() : isMenu(client.gui.screen())) return;
        // In a friend's world the menu waits for this to go away.
        boolean here = !elsewhere || Remote.menuGone();
        if (here && isMenu(client.gui.screen())) client.gui.setScreen(Remote.under());
        end();
        SoundManager sounds = client.getSoundManager();
        if (elsewhere) Access.clearKeyPresses();
        if (!here) {
            sounds.resume();
            return;
        }
        // Or the click on Done is still heard after the menu is gone.
        sounds.stop(null, SoundSource.UI);
        Screen screen = client.gui.screen();
        if (screen == null || client.level == null) return;
        // The menu was opened on top of another screen. The game only lets sounds carry on once no screen is left.
        sounds.resume();
        IntegratedServer server = client.getSingleplayerServer();
        if (screen.isPauseScreen() && server != null && !server.isPublished()) sounds.pauseAllExcept(SoundSource.MUSIC, SoundSource.UI);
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
    public static boolean handsOff(Minecraft client) {
        return still() && client.gui.screen() instanceof AbstractContainerScreen<?>;
    }

    /** The game has no ticks now, but if the menu is in this one it needs them. */
    public static void tickMenu(Minecraft client) {
        if (isMenu(client.gui.screen())) client.gui.screen().tick();
    }

    /** The menu is gone, or a rewind is about to take it away. */
    static void end() {
        if (!on) return;
        on = false;
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) Party.hold(false);
        // A rewind can come before it's said that the menu is gone.
        Moderator.menuGone();
        Remote.menuGone();
        TakeLog.menu(false);
        RealClock.runPatterns(patterns);
        long held = Util.getMillis() - start;
        if (Timeline.alive(server)) server.execute(() -> Access.shiftStopwatches(server, held));
    }

    /** A rewind is about to take the menu away, and sets the game's clock anyway. */
    static void leave() {
        end();
        stoppedAt = -1;
    }

    /** End of every frame, when the game tells its clock whether to stand still until the next one. */
    public static void onClock(Minecraft client, boolean paused) {
        if (!on && stoppedAt < 0) return;
        long frame = Access.lastTimeMillis((DeltaTracker.Timer) client.getDeltaTracker());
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
