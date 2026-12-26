package com.studiobing.retake.state;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.debug.DebugHudEntries;
import net.minecraft.client.gui.hud.debug.DebugHudEntryVisibility;
import net.minecraft.client.gui.hud.debug.DebugHudProfile;
import net.minecraft.client.gui.hud.debug.DebugProfileType;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/** F3 and what's turned on with it, like hitboxes and chunk borders. It's on screen, so it goes back like everything else. */
record DebugLines(boolean open, Map<Identifier, DebugHudEntryVisibility> lines) {
    static DebugLines now(MinecraftClient client) {
        DebugHudProfile live = client.debugHudEntryList;
        return new DebugLines(live.f3Enabled, Map.copyOf(live.visibilityMap));
    }

    void back(MinecraftClient client) {
        DebugHudProfile live = client.debugHudEntryList;
        boolean same = live.visibilityMap.equals(lines);
        if (same && live.f3Enabled == open) return;
        live.f3Enabled = open;
        if (!same) {
            live.visibilityMap = new HashMap<>(lines);
            live.type = null;
            for (DebugProfileType type : DebugProfileType.values()) if (lines.equals(DebugHudEntries.PROFILES.get(type))) live.type = type;
            live.saveProfileFile();
        }
        live.updateVisibleEntries();
    }

    /** For the notes. */
    Map<String, String> written() {
        Map<String, String> all = new TreeMap<>();
        lines.forEach((id, when) -> all.put(id.toString(), when.name()));
        return all;
    }

    static DebugLines read(boolean open, Map<String, String> written) {
        Map<Identifier, DebugHudEntryVisibility> all = new HashMap<>();
        written.forEach((id, name) -> {
            Identifier line = Identifier.tryParse(id);
            for (DebugHudEntryVisibility when : DebugHudEntryVisibility.values()) if (line != null && when.name().equals(name)) all.put(line, when);
        });
        return new DebugLines(open, all);
    }
}
