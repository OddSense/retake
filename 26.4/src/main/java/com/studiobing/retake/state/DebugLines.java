package com.studiobing.retake.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.client.gui.components.debug.DebugScreenEntryList;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.client.gui.components.debug.DebugScreenProfile;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/** F3 and what's turned on with it, like hitboxes and chunk borders. It's on screen, so it goes back like everything else. */
record DebugLines(boolean open, Map<ResourceKey<DebugScreenEntry>, DebugScreenEntryStatus> lines) {
    static DebugLines now(Minecraft client) {
        DebugScreenEntryList live = client.debugEntries;
        return new DebugLines(live.isOverlayVisible, Map.copyOf(live.allStatuses));
    }

    void back(Minecraft client) {
        DebugScreenEntryList live = client.debugEntries;
        boolean same = live.allStatuses.equals(lines);
        if (same && live.isOverlayVisible == open) return;
        live.isOverlayVisible = open;
        if (!same) {
            live.allStatuses = new HashMap<>(lines);
            live.profile = null;
            for (DebugScreenProfile type : DebugScreenProfile.values()) if (lines.equals(DebugScreenEntries.PROFILES.get(type))) live.profile = type;
            live.save();
        }
        live.rebuildCurrentList();
    }

    /** For the notes. */
    Map<String, String> written() {
        Map<String, String> all = new TreeMap<>();
        lines.forEach((id, when) -> all.put(id.identifier().toString(), when.name()));
        return all;
    }

    static DebugLines read(boolean open, Map<String, String> written) {
        Map<ResourceKey<DebugScreenEntry>, DebugScreenEntryStatus> all = new HashMap<>();
        written.forEach((id, name) -> {
            Identifier line = Identifier.tryParse(id);
            for (DebugScreenEntryStatus when : DebugScreenEntryStatus.values()) if (line != null && when.name().equals(name)) all.put(ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, line), when);
        });
        return new DebugLines(open, all);
    }
}
