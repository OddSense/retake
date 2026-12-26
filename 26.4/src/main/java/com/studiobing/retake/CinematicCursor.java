package com.studiobing.retake;

import com.mojang.blaze3d.Blaze3D;
import com.studiobing.retake.state.Access;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.SmoothDouble;

/**
 * Has the cursor glide after the mouse in every screen, by the same math the game's cinematic camera turns your view with.
 *
 * <p>The cursor belongs to the system, which always puts it right where the mouse is. So the real one is hidden while it
 * glides, and the game draws one that looks the same ({@link PointerPictures}). Everything in a screen goes by that one:
 * what lights up, what a click hits, and where the item you're holding is.
 *
 * <p>Everything here runs on the render thread.
 */
public final class CinematicCursor {
    /** For this many frames both cursors show, one on top of the other. Until a frame gets to the screen, there'd be none. */
    private static final int BOTH = 3;
    /** This close it has arrived, in pixels. By the math alone it never would. */
    private static final double CLOSE = 0.05;
    /** No frame counts for longer than this, in seconds. Catching up on a big stutter all at once, it would shoot past the mouse. */
    private static final double LONGEST = 0.1;

    private static final SmoothDouble SMOOTH_X = new SmoothDouble(), SMOOTH_Y = new SmoothDouble();
    /** How many frames the drawn cursor has been showing for. */
    private static int frames;
    /** The real cursor is hidden, and the drawn one glides. */
    private static boolean gliding;
    /** Where the mouse is, and where it was a frame ago. */
    private static double mouseX, mouseY, lastX, lastY;

    /** Gets ready at a moment when it doesn't matter if that takes a little. */
    public static void prepare(Minecraft client) {
        if (Settings.cinematic() == Cinematic.CURSOR) PointerPictures.prepare(client);
    }

    /** Start of every frame, when it's known whether this one is slow. */
    static void onFrame(Minecraft client) {
        MouseHandler mouse = client.mouseHandler;
        if (!Cinematic.smoothsCursor() || client.gui.screen() == null || mouse.isMouseGrabbed()
                || mouse.cursorHidden || !client.isWindowActive()) {
            stop(client);
            return;
        }
        if (gliding || ++frames <= BOTH) return;
        mouseX = lastX = Access.cursorX(mouse);
        mouseY = lastY = Access.cursorY(mouse);
        SMOOTH_X.reset();
        SMOOTH_Y.reset();
        gliding = true;
        Access.hidePointer(client);
    }

    /** The real cursor comes back, right where the drawn one is. */
    private static void stop(Minecraft client) {
        frames = 0;
        if (!gliding) return;
        if (client.gui.screen() != null && !client.mouseHandler.isMouseGrabbed() && client.isWindowActive() && !Curtain.up()) {
            Access.moveCursor(client, Access.cursorX(client.mouseHandler), Access.cursorY(client.mouseHandler));
        }
        startOver(client);
    }

    /** The game or this mod is putting the real cursor somewhere. */
    public static void startOver(Minecraft client) {
        frames = 0;
        if (!gliding) return;
        gliding = false;
        Access.showPointer(client);
    }

    public static boolean glides() {
        return gliding;
    }

    /** The mouse is at {@code x, y} now. Returns whether the cursor glides there, and the game shouldn't put it there. */
    public static boolean mouseMoved(double x, double y) {
        if (!gliding) return false;
        mouseX = x;
        mouseY = y;
        return true;
    }

    /** Once a frame, right before the game tells the screen how far the cursor went. */
    public static void glide(Minecraft client) {
        if (!gliding) return;
        MouseHandler mouse = client.mouseHandler;
        // The camera is slower to follow the lower the sensitivity is, so the cursor is too.
        double sensitivity = client.options.sensitivity().get() * 0.6F + 0.2F;
        double seconds = Blaze3D.getTime() - Access.lastMouseTime(mouse);
        double share = Math.clamp(seconds, 0, LONGEST) * sensitivity * sensitivity * sensitivity * 8;
        double x = follow(SMOOTH_X, mouseX - lastX, Access.cursorX(mouse), mouseX, share);
        double y = follow(SMOOTH_Y, mouseY - lastY, Access.cursorY(mouse), mouseY, share);
        lastX = mouseX;
        lastY = mouseY;
        Access.glideCursor(mouse, x, y);
    }

    private static double follow(SmoothDouble smoother, double moved, double from, double to, double share) {
        if (moved == 0 && Math.abs(to - from) < CLOSE) {
            smoother.reset();
            return to;
        }
        return from + smoother.getNewDeltaValue(moved, share);
    }

    /** On top of everything else in the frame. */
    public static void draw(GuiGraphicsExtractor context) {
        if (frames == 0) return;
        Minecraft client = Minecraft.getInstance();
        double x = Access.cursorX(client.mouseHandler), y = Access.cursorY(client.mouseHandler);
        // Outside the window, the real one shows again. This one still finishes its way to the edge.
        boolean arrived = !gliding || Math.hypot(mouseX - x, mouseY - y) < 1;
        if (arrived && !Access.pointerInWindow(client)) return;
        PointerPictures.draw(client, context, x, y);
    }

    private CinematicCursor() {
    }
}
