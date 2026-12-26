package com.studiobing.retake;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/** The picture of each save for the saves menu: the frame on screen at the moment of the save. */
final class Thumbnails {
    private static final int SHRINK = 4;

    /**
     * The graphics card shrinks the frame before it's read back. Reading back the whole screen, pixel by pixel on the
     * drawing thread, was a stutter of its own right after every save.
     */
    static void take(Minecraft client, Save save) {
        if (Checker.active()) {
            // The checker compares every pixel, so it does need the full frame.
            Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), full -> Util.backgroundExecutor().execute(() -> {
                NativeImage small = shrink(full, SHRINK);
                finish(client, save, small);
                client.execute(() -> Checker.savedFrame(save, full));
            }));
            return;
        }
        grabSmall(client, small -> Util.backgroundExecutor().execute(() -> finish(client, save, small)));
    }

    /** The first grab is slower than the rest, so one is made (and dropped) before any save. */
    static void practice(Minecraft client) {
        grabSmall(client, NativeImage::close);
    }

    private static void finish(Minecraft client, Save save, NativeImage small) {
        // Whether you host the world or not: a server may ask for it. And the world may be closing already, which waits for this.
        save.picture.complete(png(small));
        client.execute(() -> store(client, save, small));
    }

    /** Kept from one save to the next, because making new ones each time held up the frame. */
    private static @Nullable RenderTarget half, quarter;

    /** Halves the frame twice. Each halving averages neat blocks of four pixels, so nothing gets jagged. */
    private static void grabSmall(Minecraft client, Consumer<NativeImage> then) {
        RenderTarget frame = client.gameRenderer.mainRenderTarget();
        half = halve(frame, half);
        quarter = halve(half, quarter);
        Screenshot.takeScreenshot(quarter, then);
    }

    private static RenderTarget halve(RenderTarget from, @Nullable RenderTarget last) {
        int w = Math.max(1, from.width / 2), h = Math.max(1, from.height / 2);
        RenderTarget to = last;
        if (to == null || to.width != w || to.height != h) {
            if (to != null) to.destroyBuffers();
            to = new TextureTarget("Retake picture", w, h, GpuFormat.RGBA8_UNORM, null);
        }
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                .createRenderPass(() -> "Retake picture", to.getColorTextureView(), Optional.empty())) {
            RenderSystem.bindDefaultUniforms(pass);
            pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT)); // a plain copy, whatever its name
            pass.setUniform("InSampler", from.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.draw(3, 1, 0, 0);
        }
        return to;
    }

    private static byte[] png(NativeImage image) {
        try {
            Path file = Files.createTempFile("retake", ".png");
            try {
                image.writeToFile(file);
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
    static void show(Minecraft client, Save save, byte[] png) throws IOException {
        if (png.length == 0) return;
        NativeImage image = NativeImage.read(png);
        client.execute(() -> store(client, save, image));
    }

    // ================================================================ a friend's menu

    /** For the menu of a moderator whose own game has no picture of this save. */
    static void send(Party.Guest to, Save save) {
        save.picture.thenAcceptAsync(png -> {
            byte[] small = small(png);
            if (small.length > 0) to.send(new ClientboundCustomPayloadPacket(new Wire.Picture(save.number, small)));
        }, Util.backgroundExecutor());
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
    static void receive(Minecraft client, Save save, byte[] png) {
        Util.backgroundExecutor().execute(() -> {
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
                        int c = full.getPixel(sx, sy);
                        c0 += c & 0xFF;
                        c1 += (c >>> 8) & 0xFF;
                        c2 += (c >>> 16) & 0xFF;
                        c3 += c >>> 24;
                        n++;
                    }
                }
                small.setPixel(x, y, (c3 / n) << 24 | (c2 / n) << 16 | (c1 / n) << 8 | (c0 / n));
            }
        }
        return small;
    }

    private static int made;

    private static void store(Minecraft client, Save save, NativeImage image) {
        if (!Saves.all.contains(save) && !Follower.keeps(save)) {
            image.close();
            return;
        }
        drop(save);
        Identifier id = Identifier.fromNamespaceAndPath(Retake.ID, "thumbnail/" + made++);
        DynamicTexture texture = new DynamicTexture(() -> "Retake save " + save.number, image);
        client.getTextureManager().register(id, texture);
        save.thumbnail = texture;
        save.thumbnailId = id;
        save.thumbWidth = image.getWidth();
        save.thumbHeight = image.getHeight();
    }

    /** Nobody looks at it anymore. */
    static void drop(Save save) {
        if (save.thumbnailId != null) Minecraft.getInstance().getTextureManager().release(save.thumbnailId);
        save.thumbnailId = null;
        save.thumbnail = null;
    }

    private Thumbnails() {
    }
}
