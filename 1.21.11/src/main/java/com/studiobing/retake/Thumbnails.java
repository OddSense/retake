package com.studiobing.retake;

import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalInt;
import java.util.function.Consumer;

/** The picture of each save for the saves menu: the frame on screen at the moment of the save. */
final class Thumbnails {
    private static final int SHRINK = 4;

    /**
     * The graphics card shrinks the frame before it's read back. Reading back the whole screen, pixel by pixel on the
     * drawing thread, was a stutter of its own right after every save.
     */
    static void take(MinecraftClient client, Save save) {
        if (Checker.active()) {
            // The checker compares every pixel, so it does need the full frame.
            ScreenshotRecorder.takeScreenshot(client.getFramebuffer(), full -> Util.getMainWorkerExecutor().execute(() -> {
                NativeImage small = shrink(full, SHRINK);
                finish(client, save, small);
                client.execute(() -> Checker.savedFrame(save, full));
            }));
            return;
        }
        grabSmall(client, small -> Util.getMainWorkerExecutor().execute(() -> finish(client, save, small)));
    }

    /** The first grab is slower than the rest, so one is made (and dropped) before any save. */
    static void practice(MinecraftClient client) {
        grabSmall(client, NativeImage::close);
    }

    private static void finish(MinecraftClient client, Save save, NativeImage small) {
        // Whether you host the world or not: a server may ask for it. And the world may be closing already, which waits for this.
        save.picture.complete(png(small));
        client.execute(() -> store(client, save, small));
    }

    /** Kept from one save to the next, because making new ones each time held up the frame. */
    private static @Nullable Framebuffer half, quarter;

    /** Halves the frame twice. Each halving averages neat blocks of four pixels, so nothing gets jagged. */
    private static void grabSmall(MinecraftClient client, Consumer<NativeImage> then) {
        Framebuffer frame = client.getFramebuffer();
        half = halve(frame, half);
        quarter = halve(half, quarter);
        ScreenshotRecorder.takeScreenshot(quarter, then);
    }

    private static Framebuffer halve(Framebuffer from, @Nullable Framebuffer last) {
        int w = Math.max(1, from.textureWidth / 2), h = Math.max(1, from.textureHeight / 2);
        Framebuffer to = last;
        if (to == null || to.textureWidth != w || to.textureHeight != h) {
            if (to != null) to.delete();
            to = new SimpleFramebuffer("Retake picture", w, h, false);
        }
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                .createRenderPass(() -> "Retake picture", to.getColorAttachmentView(), OptionalInt.empty())) {
            pass.setPipeline(RenderPipelines.TRACY_BLIT); // a plain copy, whatever its name
            pass.bindTexture("InSampler", from.getColorAttachmentView(), RenderSystem.getSamplerCache().get(FilterMode.LINEAR));
            pass.draw(0, 3);
        }
        return to;
    }

    private static byte[] png(NativeImage image) {
        try {
            Path file = Files.createTempFile("retake", ".png");
            try {
                image.writeTo(file);
                return Files.readAllBytes(file);
            } finally {
                Files.delete(file);
            }
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't make a picture file", e);
            return new byte[0];
        }
    }

    /** Any thread: shows a picture read back from a stored save. */
    static void show(MinecraftClient client, Save save, byte[] png) throws IOException {
        if (png.length == 0) return;
        NativeImage image = NativeImage.read(png);
        client.execute(() -> store(client, save, image));
    }

    // ================================================================ a friend's menu

    /** For the menu of a moderator whose own game has no picture of this save. */
    static void send(Party.Guest to, Save save) {
        save.picture.thenAcceptAsync(png -> {
            byte[] small = small(png);
            if (small.length > 0) to.send(new CustomPayloadS2CPacket(new Wire.Picture(save.number, small)));
        }, Util.getMainWorkerExecutor());
    }

    /** Off the render thread: just wide enough for the menu. Bigger ones would take a while to get to someone. */
    static byte[] small(byte[] png) {
        if (png.length == 0) return png;
        try (NativeImage image = NativeImage.read(png); NativeImage small = shrink(image, Math.max(1, Math.ceilDiv(image.getWidth(), Pictures.WIDE_ENOUGH)))) {
            return png(small);
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't make a picture smaller", e);
            return new byte[0];
        }
    }

    /** And that's how it arrives. */
    static void receive(MinecraftClient client, Save save, byte[] png) {
        Util.getMainWorkerExecutor().execute(() -> {
            try {
                show(client, save, png);
            } catch (IOException e) {
                Retake.LOG.warn("Couldn't read the picture of the host's save {}", save.number, e);
            }
        });
    }

    // ================================================================

    /** Each pixel is the average of the block it covers. Works for any size, odd ones included. */
    private static NativeImage shrink(NativeImage full, int factor) {
        int fw = full.getWidth(), fh = full.getHeight();
        int w = Math.max(1, fw / factor), h = Math.max(1, fh / factor);
        NativeImage small = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c0 = 0, c1 = 0, c2 = 0, c3 = 0, n = 0;
                for (int sy = y * factor; sy < Math.min(fh, (y + 1) * factor); sy++) {
                    for (int sx = x * factor; sx < Math.min(fw, (x + 1) * factor); sx++) {
                        int c = full.getColorArgb(sx, sy);
                        c0 += c & 0xFF;
                        c1 += (c >>> 8) & 0xFF;
                        c2 += (c >>> 16) & 0xFF;
                        c3 += c >>> 24;
                        n++;
                    }
                }
                small.setColorArgb(x, y, (c3 / n) << 24 | (c2 / n) << 16 | (c1 / n) << 8 | (c0 / n));
            }
        }
        return small;
    }

    private static int made;

    private static void store(MinecraftClient client, Save save, NativeImage image) {
        if (!Saves.all.contains(save) && !Follower.keeps(save)) {
            image.close();
            return;
        }
        drop(save);
        Identifier id = Identifier.of(Retake.ID, "thumbnail/" + made++);
        NativeImageBackedTexture texture = new NativeImageBackedTexture(() -> "Retake save " + save.number, image);
        client.getTextureManager().registerTexture(id, texture);
        save.thumbnail = texture;
        save.thumbnailId = id;
        save.thumbWidth = image.getWidth();
        save.thumbHeight = image.getHeight();
    }

    /** Nobody looks at it anymore. */
    static void drop(Save save) {
        if (save.thumbnailId != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(save.thumbnailId);
        save.thumbnailId = null;
        save.thumbnail = null;
    }

    private Thumbnails() {
    }
}
