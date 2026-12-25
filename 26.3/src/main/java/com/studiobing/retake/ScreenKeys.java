package com.studiobing.retake;

import com.studiobing.retake.ui.SavesScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;
import org.jspecify.annotations.Nullable;

/**
 * The game ignores key bindings while a screen is open. Ours work anyway, in any screen, unless you're typing.
 *
 * <p>Every screen has its own idea of a text box, so instead of looking for one, a press waits for the letter that
 * comes right behind it. If the screen takes the letter, it was typing and the press doesn't count.
 */
public final class ScreenKeys {
    private static @Nullable KeyMapping pressed;

    public static void onPress(Minecraft client, KeyEvent input) {
        Screen screen = client.gui.screen();
        if (screen == null || client.level == null || client.gui.overlay() != null) return;
        // Choosing a new key for something.
        if (screen instanceof KeyBindsScreen keys && keys.selectedKey != null) return;
        if (screen.getFocused() instanceof EditBox field && field.canConsumeInput()) return;
        for (KeyMapping key : Retake.keys()) {
            if (key.matches(input)) pressed = key;
        }
    }

    /** The screen took a typed letter. */
    public static void onTyped() {
        pressed = null;
    }

    /** Start of every frame, after all key presses were handled. */
    static void onFrame(Minecraft client) {
        KeyMapping key = pressed;
        pressed = null;
        Screen screen = client.gui.screen();
        if (key == null || screen == null || client.level == null) return;
        if (!Party.inCharge(client) || Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        boolean ours = screen instanceof SavesScreen || screen instanceof ConfirmScreen;
        if (key == Retake.rewindKey) {
            Retake.rewindToLast();
        } else if (key == Retake.secondsKey) {
            Trail.rewind(client);
        } else if (key == Retake.saveKey) {
            // A save would show the menu of saves in its own picture.
            if (!ours) Timeline.requestSave(client);
        } else if (key == Retake.slowKey) {
            // Nothing moves behind the menu of saves, so nobody would see what the key just did.
            if (!ours) SlowMotion.toggle();
        } else if (screen instanceof SavesScreen) {
            screen.onClose();
        } else if (!ours) {
            client.gui.setScreen(new SavesScreen(screen));
        }
    }

    private ScreenKeys() {
    }
}
