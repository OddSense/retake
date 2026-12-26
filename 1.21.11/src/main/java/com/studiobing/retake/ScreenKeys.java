package com.studiobing.retake;

import com.studiobing.retake.ui.SavesScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.option.KeybindsScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.KeyBinding;
import org.jspecify.annotations.Nullable;

/**
 * The game ignores key bindings while a screen is open. Ours work anyway, in any screen, unless you're typing.
 *
 * <p>Every screen has its own idea of a text box, so instead of looking for one, a press waits for the letter that
 * comes right behind it. If the screen takes the letter, it was typing and the press doesn't count.
 */
public final class ScreenKeys {
    private static @Nullable KeyBinding pressed;

    public static void onPress(MinecraftClient client, KeyInput input) {
        Screen screen = client.currentScreen;
        if (screen == null || client.world == null || client.getOverlay() != null) return;
        // Choosing a new key for something.
        if (screen instanceof KeybindsScreen keys && keys.selectedKeyBinding != null) return;
        if (screen.getFocused() instanceof TextFieldWidget field && field.isActive()) return;
        for (KeyBinding key : RetakeClient.keys()) {
            if (key.matchesKey(input)) pressed = key;
        }
    }

    /** The screen took a typed letter. */
    public static void onTyped() {
        pressed = null;
    }

    /** Start of every frame, after all key presses were handled. */
    static void onFrame(MinecraftClient client) {
        KeyBinding key = pressed;
        pressed = null;
        Screen screen = client.currentScreen;
        if (key == null || screen == null || client.world == null) return;
        if (!RetakeClient.inCharge(client) || Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        boolean ours = MenuHold.isMenu(screen);
        if (key == RetakeClient.rewindKey) {
            RetakeClient.rewindToLast();
        } else if (key == RetakeClient.secondsKey) {
            RetakeClient.rewindSeconds(client);
        } else if (key == RetakeClient.saveKey) {
            // A save would show the menu of saves in its own picture.
            if (!ours) RetakeClient.save(client);
        } else if (key == RetakeClient.slowKey) {
            // Nothing moves behind the menu of saves, so nobody would see what the key just did.
            if (!ours) RetakeClient.slowMotion();
        } else if (screen instanceof SavesScreen) {
            screen.close();
        } else if (!ours) {
            RetakeClient.openMenu(client, screen);
        }
    }

    private ScreenKeys() {
    }
}
