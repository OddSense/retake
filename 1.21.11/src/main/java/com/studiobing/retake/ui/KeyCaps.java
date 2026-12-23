package com.studiobing.retake.ui;

import com.studiobing.retake.HeldKeys;
import com.studiobing.retake.Save;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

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
    static void drawOnCard(DrawContext context, TextRenderer font, Save save, int x, int y, int width, int height) {
        draw(context, font, labels(save), x + 3, y + height - 3, width - 6);
    }

    /** Rows of keys that end at {@code bottom}, wrapping upward when they don't fit in {@code maxWidth}. */
    private static void draw(DrawContext context, TextRenderer font, List<Text> labels, int x, int bottom, int maxWidth) {
        List<List<Text>> rows = new ArrayList<>();
        List<Text> row = new ArrayList<>();
        for (Text label : labels) {
            row.add(label);
            if (row.size() > 1 && rowWidth(font, row) > maxWidth) {
                row.removeLast();
                rows.add(row);
                row = new ArrayList<>(List.of(label));
            }
        }
        if (!row.isEmpty()) rows.add(row);
        int y = bottom - rows.size() * (CAP_H + GAP) + GAP;
        for (List<Text> r : rows) {
            int cx = x;
            for (Text label : r) {
                int w = capWidth(font, label);
                drawKey(context, font, label, cx, y, false);
                cx += w + GAP;
            }
            y += CAP_H + GAP;
        }
    }

    /** One key with its label, {@link #capWidth} wide. The Rename button is one too, and lights up under the mouse. */
    static void drawKey(DrawContext context, TextRenderer font, Text label, int x, int y, boolean hovered) {
        int w = capWidth(font, label);
        drawCap(context, x, y, w, hovered);
        context.drawText(font, label, x + (w - font.getWidth(label) + 1) / 2, y + 3, 0xFFFFFFFF, false);
    }

    /** Built like the trash can button, but near black: dark outline, lighter top and left edge, dark bottom and right edge. */
    private static void drawCap(DrawContext context, int x, int y, int w, boolean hovered) {
        int right = x + w, bottom = y + CAP_H;
        context.fill(x, y, right, bottom, OUTLINE);
        context.fill(x + 1, y + 1, right - 1, bottom - 1, hovered ? SHADE_HOVERED : SHADE);
        context.fill(x + 1, y + 1, right - 2, bottom - 2, hovered ? LIGHT_HOVERED : LIGHT);
        context.fill(x + 2, y + 2, right - 2, bottom - 2, hovered ? FACE_HOVERED : FACE);
    }

    static int capWidth(TextRenderer font, Text label) {
        return Math.max(CAP_H, font.getWidth(label) + 7);
    }

    private static int rowWidth(TextRenderer font, List<Text> row) {
        int w = -GAP;
        for (Text label : row) w += capWidth(font, label) + GAP;
        return w;
    }

    private static List<Text> labels(Save save) {
        List<Text> out = new ArrayList<>();
        for (KeyBinding key : HeldKeys.at(save)) out.add(label(key));
        return out;
    }

    private static Text label(KeyBinding key) {
        InputUtil.Key bound = KeyBindingHelper.getBoundKeyOf(key);
        if (bound.getCategory() == InputUtil.Type.MOUSE) {
            if (bound.getCode() == GLFW.GLFW_MOUSE_BUTTON_LEFT) return Text.translatable("retake.keys.left_click");
            if (bound.getCode() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) return Text.translatable("retake.keys.right_click");
        } else if (bound.getCategory() == InputUtil.Type.KEYSYM) {
            switch (bound.getCode()) {
                case GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_RIGHT_SHIFT -> {
                    return Text.translatable("retake.keys.shift");
                }
                case GLFW.GLFW_KEY_LEFT_CONTROL, GLFW.GLFW_KEY_RIGHT_CONTROL -> {
                    return Text.translatable("retake.keys.ctrl");
                }
                default -> {
                }
            }
        }
        return key.getBoundKeyLocalizedText();
    }

    private KeyCaps() {
    }
}
