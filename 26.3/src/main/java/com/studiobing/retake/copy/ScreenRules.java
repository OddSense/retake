package com.studiobing.retake.copy;

import com.mojang.blaze3d.audio.Listener;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.studiobing.retake.state.SoundState;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientRecipeContainer;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleResources;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MapRenderer;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.MapTextureManager;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.client.resources.WaypointStyleManager;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;

/**
 * {@link Rules} for everything a game has and a server doesn't: screens, drawing and sound. In a file of its own, because on a
 * server those classes don't even exist.
 */
public final class ScreenRules {
    private static final Class<?>[] BOUNDARY = {
            // The world and its big shared parts
            Minecraft.class, ClientRecipeContainer.class,
            // Screens and options
            Gui.class, Hud.class, Screen.class, DebugScreenOverlay.class, Options.class, KeyMapping.class,
            Window.class, Font.class,
            // Drawing: rebuilt from game state, or captured on its own where it carries state
            LevelRenderer.class, LevelExtractor.class, GameRenderer.class, Camera.class,
            FirstPersonHandsAndItemsRenderer.class, SkyRenderer.class, DeltaTracker.class,
            EntityRenderDispatcher.class, BlockEntityRenderDispatcher.class, EntityRenderer.class,
            BlockEntityRenderer.class, ItemModelResolver.class, MapRenderer.class, ModelManager.class,
            BlockStateModelPart.class, QuadCollection.class, WaypointStyleManager.class, BlockColors.class,
            Model.class, ModelPart.class, Font.class, TextureManager.class, AbstractTexture.class,
            TextureAtlasSprite.class, SpriteContents.class, AtlasManager.class, MapTextureManager.class,
            NativeImage.class, SkinManager.class, RenderBuffers.class, ByteBufferBuilder.class, ViewArea.class,
            SectionRenderDispatcher.class, RenderTarget.class, PostChain.class, ShaderManager.class, RenderType.class,
            ParticleEngine.class, ParticleResources.class, ParticleProvider.class, SpriteSet.class,
            ToastManager.class, net.minecraft.client.multiplayer.SessionSearchTrees.class,
            net.minecraft.client.multiplayer.ClientSuggestionProvider.class,
            net.minecraft.client.DebugQueryHandler.class, net.minecraft.client.multiplayer.PingDebugMonitor.class,
            GpuBuffer.class, RenderPipeline.class, GpuTexture.class, GpuTextureView.class,
            // Sound: captured by SoundState
            SoundManager.class, SoundEngine.class, SoundBufferLibrary.class, SoundEngineExecutor.class, ChannelAccess.class,
            Listener.class, Sound.class, WeighedSoundEvents.class, MusicManager.class,
            com.mojang.blaze3d.audio.Channel.class, ChannelAccess.ChannelHandle.class};

    /** Gone for good once they're closed. */
    private static final Class<?>[] GRAPHICS = {
            GpuBuffer.class, GpuBufferSlice.class, GpuFence.class, GpuTexture.class, GpuTextureView.class,
            MappableRingBuffer.class, RenderTarget.class, AbstractTexture.class, NativeImage.class, ByteBufferBuilder.class};

    /** Sound instances are plain state (volume, position, done) that the rewind restores. */
    private static final Class<?>[] OWNED = {SoundInstance.class};

    /** When the game starts. */
    public static void add() {
        Rules.alsoKnow(BOUNDARY, OWNED, GRAPHICS, Minecraft.class);
    }

    private ScreenRules() {
    }
}
