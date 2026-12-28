package com.studiobing.retake.copy;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.studiobing.retake.state.SoundState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.MappableRingBuffer;
import net.minecraft.client.gl.PostEffectProcessor;
import net.minecraft.client.gl.ShaderLoader;
import net.minecraft.client.gui.hud.DebugHud;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.item.ItemModelManager;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.particle.ParticleFactory;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.particle.ParticleSpriteManager;
import net.minecraft.client.particle.SpriteProvider;
import net.minecraft.client.recipebook.ClientRecipeManager;
import net.minecraft.client.render.BufferBuilderStorage;
import net.minecraft.client.render.BuiltChunkStorage;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.MapRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.render.block.entity.BlockEntityRenderManager;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.chunk.ChunkBuilder;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.render.item.ItemRenderer;
import net.minecraft.client.render.model.BakedModelManager;
import net.minecraft.client.sound.Channel;
import net.minecraft.client.sound.MusicTracker;
import net.minecraft.client.sound.Sound;
import net.minecraft.client.sound.SoundExecutor;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundListener;
import net.minecraft.client.sound.SoundLoader;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.client.sound.WeightedSoundSet;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.AtlasManager;
import net.minecraft.client.texture.MapTextureManager;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.PlayerSkinProvider;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.texture.SpriteContents;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.Window;

/**
 * {@link Rules} for everything a game has and a server doesn't: screens, drawing and sound. In a file of its own, because on a
 * server those classes don't even exist.
 */
public final class ScreenRules {
    private static final Class<?>[] BOUNDARY = {
            // The world and its big shared parts
            MinecraftClient.class, ClientRecipeManager.class,
            // Screens and options
            Screen.class, DebugHud.class, GameOptions.class, KeyBinding.class, Window.class,
            TextRenderer.class,
            // Drawing: rebuilt from game state, or captured on its own where it carries state
            WorldRenderer.class, GameRenderer.class, Camera.class, HeldItemRenderer.class, RenderTickCounter.class,
            EntityRenderManager.class, BlockEntityRenderManager.class, EntityRenderer.class,
            BlockEntityRenderer.class, ItemModelManager.class, ItemRenderer.class, MapRenderer.class,
            BlockRenderManager.class, BakedModelManager.class, BlockColors.class, Model.class, ModelPart.class,
            TextRenderer.class, TextureManager.class, AbstractTexture.class, Sprite.class, SpriteContents.class,
            AtlasManager.class, MapTextureManager.class, NativeImage.class, PlayerSkinProvider.class,
            BufferBuilderStorage.class, VertexConsumerProvider.class, BufferAllocator.class, BuiltChunkStorage.class,
            ChunkBuilder.class, LightmapTextureManager.class, Framebuffer.class, PostEffectProcessor.class,
            ShaderLoader.class, RenderLayer.class, RenderPipeline.class, GpuTexture.class, GpuTextureView.class,
            GpuBuffer.class, ParticleManager.class, ParticleSpriteManager.class, ParticleFactory.class,
            SpriteProvider.class, ToastManager.class, net.minecraft.client.search.SearchManager.class,
            net.minecraft.client.network.ClientCommandSource.class,
            net.minecraft.client.network.DataQueryHandler.class, net.minecraft.client.network.PingMeasurer.class,
            // Sound: captured by SoundState
            SoundManager.class, SoundSystem.class, SoundLoader.class, SoundExecutor.class, Channel.class,
            SoundListener.class, Sound.class, WeightedSoundSet.class, MusicTracker.class,
            net.minecraft.client.sound.Source.class, Channel.SourceManager.class};

    /** Gone for good once they're closed. */
    private static final Class<?>[] GRAPHICS = {
            GpuBuffer.class, GpuBufferSlice.class, GpuFence.class, GpuTexture.class, GpuTextureView.class,
            MappableRingBuffer.class, Framebuffer.class, AbstractTexture.class, NativeImage.class, BufferAllocator.class};

    /** Sound instances are plain state (volume, position, done) that the rewind restores. */
    private static final Class<?>[] OWNED = {SoundInstance.class};

    /** When the game starts. */
    public static void add() {
        Rules.alsoKnow(BOUNDARY, OWNED, GRAPHICS, MinecraftClient.class);
    }

    private ScreenRules() {
    }
}
