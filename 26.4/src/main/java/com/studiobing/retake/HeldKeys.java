package com.studiobing.retake;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;

/**
 * Which movement and click keys were held at a save. Only for showing: after a rewind the game listens to the real
 * keyboard and nothing else.
 */
public final class HeldKeys {
    static Set<KeyMapping> now(Minecraft client) {
        Set<KeyMapping> out = new HashSet<>();
        for (KeyMapping k : keys(client.options)) if (k.isDown()) out.add(k);
        return out;
    }

    /** The keys that were held at a save, in keyboard order. */
    public static List<KeyMapping> at(Save save) {
        List<KeyMapping> out = new ArrayList<>();
        for (KeyMapping k : keys(Minecraft.getInstance().options)) if (save.heldKeys.contains(k)) out.add(k);
        return out;
    }

    static Set<KeyMapping> byId(List<String> ids) {
        Set<KeyMapping> out = new HashSet<>();
        for (KeyMapping k : keys(Minecraft.getInstance().options)) if (ids.contains(k.getName())) out.add(k);
        return out;
    }

    private static KeyMapping[] keys(Options o) {
        return new KeyMapping[]{o.keyUp, o.keyLeft, o.keyDown, o.keyRight, o.keyJump, o.keyShift, o.keySprint,
                o.keyAttack, o.keyUse};
    }

    private HeldKeys() {
    }
}
