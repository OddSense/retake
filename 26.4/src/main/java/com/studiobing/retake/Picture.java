package com.studiobing.retake;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** A picture ready to be drawn, with its pixels kept next to it. Whoever makes one also has to close it. */
public final class Picture {
    private final Identifier id;
    private final NativeImage pixels;
    private final TextureResources texture;

    Picture(Identifier id, NativeImage pixels, FilterMode stretched) {
        this.id = id;
        this.pixels = pixels;
        texture = TextureResources.from2dImage(id::toString, pixels, RenderSystem.getSamplerCache().getClampToEdge(stretched));
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(texture));
    }

    NativeImage getPixels() {
        return pixels;
    }

    void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        texture.close();
        pixels.close();
    }
}
