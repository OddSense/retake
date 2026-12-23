package com.studiobing.retake;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Which movement and click keys were held at a save. Only for showing: after a rewind the game listens to the real
 * keyboard and nothing else.
 */
public final class HeldKeys {
    static Set<KeyBinding> now(MinecraftClient client) {
        Set<KeyBinding> out = new HashSet<>();
        for (KeyBinding k : keys(client.options)) if (k.isPressed()) out.add(k);
        return out;
    }

    /** The keys that were held at a save, in keyboard order. */
    public static List<KeyBinding> at(Save save) {
        List<KeyBinding> out = new ArrayList<>();
        for (KeyBinding k : keys(MinecraftClient.getInstance().options)) if (save.heldKeys.contains(k)) out.add(k);
        return out;
    }

    static Set<KeyBinding> byId(List<String> ids) {
        Set<KeyBinding> out = new HashSet<>();
        for (KeyBinding k : keys(MinecraftClient.getInstance().options)) if (ids.contains(k.getId())) out.add(k);
        return out;
    }

    private static KeyBinding[] keys(GameOptions o) {
        return new KeyBinding[]{o.forwardKey, o.leftKey, o.backKey, o.rightKey, o.jumpKey, o.sneakKey, o.sprintKey,
                o.attackKey, o.useKey};
    }

    private HeldKeys() {
    }
}
