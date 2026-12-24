package com.studiobing.retake;

import java.util.Locale;
import net.minecraft.network.chat.Component;

/** What glides after the mouse in slow motion, instead of going right where it goes. */
public enum Cinematic {
    NONE,
    /** Your view, the way the game's own cinematic camera moves it. */
    CAMERA,
    /** Your view, and in a screen the cursor as well. */
    CURSOR;

    public Component title() {
        return Component.translatable("retake.saves.cinematic." + name().toLowerCase(Locale.ROOT));
    }

    /** Whether your view glides right now. */
    public static boolean smoothsView() {
        return SlowMotion.slowed() && Settings.cinematic() != NONE;
    }

    static boolean smoothsCursor() {
        return SlowMotion.slowed() && Settings.cinematic() == CURSOR;
    }
}
