package com.studiobing.retake;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.Map;

/**
 * Every shape the game gives the cursor, as a picture to draw. On a Mac these are the system's own, to the pixel, so in a
 * recording nobody can tell which of the two they're looking at. Windows and Linux don't hand theirs out as readily,
 * and get ones that come with the mod.
 */
final class PointerPictures {
    /** Named like the game names them, with where on the mod's own picture a click goes and what a Mac calls it. */
    private enum Shape {
        ARROW(5, 5, "arrowCursor"),
        POINTING_HAND(12, 4, "pointingHandCursor"),
        IBEAM(16, 16, "IBeamCursor"),
        CROSSHAIR(16, 16, "crosshairCursor"),
        RESIZE_EW(16, 16, "_windowResizeEastWestCursor", "resizeLeftRightCursor"),
        RESIZE_NS(16, 16, "_windowResizeNorthSouthCursor", "resizeUpDownCursor"),
        RESIZE_ALL(16, 16, "closedHandCursor"),
        NOT_ALLOWED(5, 5, "operationNotAllowedCursor");

        final int hotX, hotY;
        final String[] onMac;
        final String file = name().toLowerCase(java.util.Locale.ROOT);
        final Identifier id = Identifier.of(Retake.ID, "pointer_" + file);

        Shape(int hotX, int hotY, String... onMac) {
            this.hotX = hotX;
            this.hotY = hotY;
            this.onMac = onMac;
        }

        static Shape of(String name) {
            for (Shape shape : values()) if (shape.file.equals(name)) return shape;
            return ARROW;
        }
    }

    /** All in points, except for {@code pixelsWide} and {@code pixelsHigh}. */
    private record Look(double width, double height, double hotX, double hotY, int pixelsWide, int pixelsHigh) {
    }

    /** How many points the mod's own pictures are wide and tall. */
    private static final int OWN = 32;
    private static final Map<Shape, Look> PICTURES = new EnumMap<>(Shape.class);
    /** How many pixels a point was wide when these were made. */
    private static double madeFor;

    /** Makes them, if that hasn't happened yet for the screen the window is on. Render thread. */
    static void prepare(MinecraftClient client) {
        double scale = Access.pointerScale(client);
        if (scale == madeFor) return;
        madeFor = scale;
        for (Shape shape : Shape.values()) {
            try {
                PICTURES.put(shape, make(client, shape, scale));
            } catch (IOException e) {
                Retake.LOG.warn("No picture for the {} cursor", shape.file, e);
            }
        }
    }

    private static Look make(MinecraftClient client, Shape shape, double scale) throws IOException {
        MacPointer.Picture mac = askMac(shape, scale);
        if (mac != null) {
            NativeImage image = NativeImage.read(mac.png());
            Look picture = new Look(mac.width(), mac.height(), mac.hotX(), mac.hotY(), image.getWidth(), image.getHeight());
            register(client, shape, image);
            return picture;
        }
        String file = "/assets/" + Retake.ID + "/textures/pointer/" + (scale > 1 ? "2x/" : "1x/") + shape.file + ".png";
        try (InputStream in = PointerPictures.class.getResourceAsStream(file)) {
            if (in == null) throw new IOException("Missing " + file);
            NativeImage image = NativeImage.read(in);
            Look picture = new Look(OWN, OWN, shape.hotX, shape.hotY, image.getWidth(), image.getHeight());
            register(client, shape, image);
            return picture;
        }
    }

    private static MacPointer.@Nullable Picture askMac(Shape shape, double scale) {
        if (Util.getOperatingSystem() != Util.OperatingSystem.OSX) return null;
        try {
            return MacPointer.read(scale, shape.onMac);
        } catch (RuntimeException | LinkageError e) {
            Retake.LOG.warn("macOS didn't give its {} cursor", shape.file, e);
            return null;
        }
    }

    private static void register(MinecraftClient client, Shape shape, NativeImage image) {
        NativeImageBackedTexture texture = new NativeImageBackedTexture(() -> "Retake cursor " + shape.file, image);
        texture.sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        client.getTextureManager().registerTexture(shape.id, texture);
    }

    /** Draws the cursor the game would show now, clicking at {@code x, y} in the window. */
    static void draw(MinecraftClient client, DrawContext context, double x, double y) {
        prepare(client);
        Shape shape = Shape.of(Access.pointerShape(client));
        Look picture = PICTURES.get(shape);
        if (picture == null) return;
        double pixels = Access.pixelsPerPoint(client);
        int width = (int) Math.round(picture.width * madeFor), height = (int) Math.round(picture.height * madeFor);
        // On whole pixels, like the real one. In between, its edges would go soft.
        int left = (int) Math.round(x * pixels - picture.hotX * madeFor), top = (int) Math.round(y * pixels - picture.hotY * madeFor);
        float scale = client.getWindow().getScaleFactor();
        context.createNewRootLayer();
        context.getMatrices().pushMatrix();
        context.getMatrices().scale(1 / scale, 1 / scale);
        context.drawTexture(RenderPipelines.GUI_TEXTURED, shape.id, left, top, 0, 0, width, height,
                picture.pixelsWide, picture.pixelsHigh, picture.pixelsWide, picture.pixelsHigh);
        context.getMatrices().popMatrix();
    }

    private PointerPictures() {
    }
}
