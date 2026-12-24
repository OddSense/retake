package com.studiobing.retake;

import com.mojang.blaze3d.Blaze3D;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.*;
import net.minecraft.util.SmoothDouble;
import java.lang.reflect.*; import java.util.*;

/** Moves a made up mouse around for hours, through the game's own mouse code, with the cursor gliding after it. */
public class CursorTest {
    static final sun.misc.Unsafe U; static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static final long HANDLE = 77;
    static int wrong; static final Map<String, Integer> KINDS = new TreeMap<>();

    static Field field(Class<?> c, String name) throws Exception { Field f = c.getDeclaredField(name); f.setAccessible(true); return f; }
    static void set(Object o, Class<?> c, String name, Object to) throws Exception { U.putObject(o, U.objectFieldOffset(c.getDeclaredField(name)), to); }
    static void check(boolean good, String what) { if (!good) { wrong++; KINDS.merge(what.replaceAll("[0-9.E-]+", "#"), 1, Integer::sum); if (wrong < 4) System.out.println("wrong: " + what); } }

    public static void main(String[] a) throws Exception {
        Minecraft client = (Minecraft) U.allocateInstance(Minecraft.class); Window window = (Window) U.allocateInstance(Window.class); field(Window.class, "handle").setLong(window, HANDLE);
        Options options = (Options) U.allocateInstance(Options.class); OptionInstance<?> slider = (OptionInstance<?>) U.allocateInstance(OptionInstance.class);
        set(options, Options.class, "sensitivity", slider); set(client, Minecraft.class, "options", options); set(client, Minecraft.class, "window", window);
        set(client, Minecraft.class, "gui", U.allocateInstance(net.minecraft.client.gui.Gui.class));
        MouseHandler mouse = new MouseHandler(client); set(client, Minecraft.class, "mouseHandler", mouse);
        // Finding the game is what the hooks do first.
        for (Field f : Minecraft.class.getDeclaredFields()) if (f.getType() == Minecraft.class && Modifier.isStatic(f.getModifiers())) U.putObject(U.staticFieldBase(f), U.staticFieldOffset(f), client);
        Field x = field(MouseHandler.class, "xpos"), y = field(MouseHandler.class, "ypos"), last = field(MouseHandler.class, "lastHandleMovementTime");
        Field gliding = field(CinematicCursor.class, "gliding"); Map<String, Field> own = new HashMap<>(); for (String n : new String[]{"mouseX", "mouseY", "lastX", "lastY", "SMOOTH_X", "SMOOTH_Y"}) own.put(n, field(CinematicCursor.class, n));
        Random dice = new Random(5); long frames = 0, compared = 0; double worst = 0, farthest = 0; StringBuilder arrives = new StringBuilder();
        mouse.onMove(HANDLE, 100, 100, 0, 0);
        mouse.onMove(HANDLE, 960, 540, 0, 0); check(x.getDouble(mouse) == 960, "not gliding, the cursor goes right there");
        mouse.handleAccumulatedMovement();
        for (int round = 0; round < 3000; round++) {
            double setting = round % 3 == 0 ? 0.5 : round % 3 == 1 ? 0.6768 : dice.nextDouble(), s = setting * 0.6F + 0.2F, sens = s * s * s * 8;
            set(slider, OptionInstance.class, "value", setting);
            // What the mod does once the real cursor is hidden.
            double handX = x.getDouble(mouse), handY = y.getDouble(mouse), lowX = handX, highX = handX;
            for (String n : new String[]{"mouseX", "lastX"}) own.get(n).setDouble(null, handX); for (String n : new String[]{"mouseY", "lastY"}) own.get(n).setDouble(null, handY);
            ((SmoothDouble) own.get("SMOOTH_X").get(null)).reset(); ((SmoothDouble) own.get("SMOOTH_Y").get(null)).reset(); gliding.setBoolean(null, true);
            SmoothDouble camera = new SmoothDouble(); double view = handX, frame = new double[]{1 / 60.0, 1 / 120.0, 1 / 30.0}[round % 3]; boolean spikes = round % 5 == 4, calm = true;
            for (int i = 0; i < 400; i++, frames++) {
                double before = handX;
                if (i < 200) for (int events = dice.nextInt(4); events > 0; events--) { handX = Math.clamp(handX + dice.nextGaussian() * 40, 0, 1920); handY = Math.clamp(handY + dice.nextGaussian() * 40, 0, 1080); mouse.onMove(HANDLE, handX, handY, 0, 0); }
                lowX = Math.min(lowX, handX); highX = Math.max(highX, handX);
                double took = spikes && dice.nextInt(40) == 0 ? 5 : frame, was = x.getDouble(mouse);
                double from = Blaze3D.getTime() - took; last.setDouble(mouse, from);
                mouse.handleAccumulatedMovement();
                // The computer was busy with something else in between, so there's no telling what time the cursor went by.
                if (last.getDouble(mouse) - from - took > 0.0005) calm = false;
                double now = x.getDouble(mouse); double past = Math.max(lowX - now, now - highX); farthest = Math.max(farthest, past); check(past < 20, "past where the mouse has been: " + now + " in " + lowX + " to " + highX);
                if (!spikes && calm) { compared++; view += camera.getNewDeltaValue((handX - before) * sens, took * sens) / sens; double off = Math.abs(view - now); if (off > worst) worst = off; check(off < 0.8, "not where the cinematic camera would be, off by " + off); }
            }
            // The mouse is still now. How long until the cursor is there?
            double seconds = 0, close = -1; while ((x.getDouble(mouse) != handX || y.getDouble(mouse) != handY) && seconds < 200) { last.setDouble(mouse, Blaze3D.getTime() - 1 / 60.0); mouse.handleAccumulatedMovement(); seconds += 1 / 60.0; frames++; }
            check(x.getDouble(mouse) == handX && y.getDouble(mouse) == handY || setting < 0.1, "never arrives, " + (handX - x.getDouble(mouse)));
            gliding.setBoolean(null, false);
            mouse.onMove(HANDLE, 960, 540, 0, 0); check(x.getDouble(mouse) == 960, "after gliding, the cursor goes right there again"); mouse.handleAccumulatedMovement();
        }
        // From one corner of a chest to the other, how long until it's within a slot, and within a pixel.
        for (double setting : new double[]{0.5, 0.6768}) {
            set(slider, OptionInstance.class, "value", setting); mouse.onMove(HANDLE, 500, 500, 0, 0); mouse.handleAccumulatedMovement();
            for (String n : new String[]{"mouseX", "lastX", "mouseY", "lastY"}) own.get(n).setDouble(null, 500); ((SmoothDouble) own.get("SMOOTH_X").get(null)).reset(); ((SmoothDouble) own.get("SMOOTH_Y").get(null)).reset(); gliding.setBoolean(null, true);
            mouse.onMove(HANDLE, 900, 500, 0, 0); double t = 0, slot = 0, pixel = 0;
            while (pixel == 0) { last.setDouble(mouse, Blaze3D.getTime() - 1 / 120.0); mouse.handleAccumulatedMovement(); t += 1 / 120.0; double left = 900 - x.getDouble(mouse); if (slot == 0 && left < 20) slot = t; if (left < 1) pixel = t; }
            arrives.append(String.format(", sensitivity %.0f%%: over the slot after %.1f s, there after %.1f s", setting * 200, slot, pixel)); gliding.setBoolean(null, false);
        }
        check(compared > 500_000, "too few frames compared");
        System.out.println("DRYCURSOR " + wrong + " wrong, " + frames + " frames, " + compared + " of them compared, never more than " + String.format("%.2f", worst) + " pixels from the cinematic camera or " + String.format("%.1f", farthest) + " past where the mouse has been" + arrives + (wrong == 0 ? "" : " " + KINDS));
    }
}
