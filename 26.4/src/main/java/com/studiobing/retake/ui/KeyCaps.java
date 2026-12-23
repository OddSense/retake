package com.studiobing.retake.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.HeldKeys;
import com.studiobing.retake.Save;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** The keys that were held at a save, drawn as little keyboard keys. Shows the key itself (W), not what it does. */
public final class KeyCaps {
    static final int CAP_H = 13;
    private static final int GAP = 2;

    private static final int OUTLINE = 0xFF050506;
    private static final int LIGHT = 0xFF515158;
    private static final int FACE = 0xFF29292D;
    private static final int SHADE = 0xFF161619;
    private static final int LIGHT_HOVERED = 0xFF797982;
    private static final int FACE_HOVERED = 0xFF47474E;
    private static final int SHADE_HOVERED = 0xFF29292D;

    /** In the bottom left corner of a save's picture. */
    static void drawOnCard(GuiGraphicsExtractor context, Font font, Save save, int x, int y, int width, int height) {
        draw(context, font, labels(save), x + 3, y + height - 3, width - 6);
    }

    /** Rows of keys that end at {@code bottom}, wrapping upward when they don't fit in {@code maxWidth}. */
    private static void draw(GuiGraphicsExtractor context, Font font, List<Component> labels, int x, int bottom, int maxWidth) {
        List<List<Component>> rows = new ArrayList<>();
        List<Component> row = new ArrayList<>();
        for (Component label : labels) {
            row.add(label);
            if (row.size() > 1 && rowWidth(font, row) > maxWidth) {
                row.removeLast();
                rows.add(row);
                row = new ArrayList<>(List.of(label));
            }
        }
        if (!row.isEmpty()) rows.add(row);
        int y = bottom - rows.size() * (CAP_H + GAP) + GAP;
        for (List<Component> r : rows) {
            int cx = x;
            for (Component label : r) {
                int w = capWidth(font, label);
                drawKey(context, font, label, cx, y, false);
                cx += w + GAP;
            }
            y += CAP_H + GAP;
        }
    }

    /** One key with its label, {@link #capWidth} wide. The Rename button is one too, and lights up under the mouse. */
    static void drawKey(GuiGraphicsExtractor context, Font font, Component label, int x, int y, boolean hovered) {
        int w = capWidth(font, label);
        drawCap(context, x, y, w, hovered);
        context.text(font, label, x + (w - font.width(label) + 1) / 2, y + 3, 0xFFFFFFFF, false);
    }

    /** Built like the trash can button, but near black: dark outline, lighter top and left edge, dark bottom and right edge. */
    private static void drawCap(GuiGraphicsExtractor context, int x, int y, int w, boolean hovered) {
        int right = x + w, bottom = y + CAP_H;
        context.fill(x, y, right, bottom, OUTLINE);
        context.fill(x + 1, y + 1, right - 1, bottom - 1, hovered ? SHADE_HOVERED : SHADE);
        context.fill(x + 1, y + 1, right - 2, bottom - 2, hovered ? LIGHT_HOVERED : LIGHT);
        context.fill(x + 2, y + 2, right - 2, bottom - 2, hovered ? FACE_HOVERED : FACE);
    }

    static int capWidth(Font font, Component label) {
        return Math.max(CAP_H, font.width(label) + 7);
    }

    private static int rowWidth(Font font, List<Component> row) {
        int w = -GAP;
        for (Component label : row) w += capWidth(font, label) + GAP;
        return w;
    }

    private static List<Component> labels(Save save) {
        List<Component> out = new ArrayList<>();
        for (KeyMapping key : HeldKeys.at(save)) out.add(label(key));
        return out;
    }

    private static Component label(KeyMapping key) {
        InputConstants.Key bound = KeyMappingHelper.getBoundKeyOf(key);
        if (bound.getType() == InputConstants.Type.MOUSE) {
            if (bound.getValue() == InputConstants.MOUSE_BUTTON_LEFT) return Component.translatable("retake.keys.left_click");
            if (bound.getValue() == InputConstants.MOUSE_BUTTON_RIGHT) return Component.translatable("retake.keys.right_click");
        } else if (bound.getType() == InputConstants.Type.KEYBOARD) {
            switch (bound.getValue()) {
                case InputConstants.KEY_LSHIFT, InputConstants.KEY_RSHIFT -> {
                    return Component.translatable("retake.keys.shift");
                }
                case InputConstants.KEY_LCONTROL, InputConstants.KEY_RCONTROL -> {
                    return Component.translatable("retake.keys.ctrl");
                }
                default -> {
                }
            }
        }
        return key.getTranslatedKeyMessage();
    }

    private KeyCaps() {
    }
}
