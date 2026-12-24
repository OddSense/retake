package com.studiobing.retake.copy;

import com.mojang.blaze3d.audio.Listener;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.studiobing.retake.Retake;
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
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.MapRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.MapTextureManager;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.client.resources.WaypointStyleManager;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.PatchedDataComponentMap;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerRegistries;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.stats.Stat;
import net.minecraft.stats.StatType;
import net.minecraft.tags.TagKey;
import net.minecraft.util.debug.LevelDebugSynchronizers;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.SetEntityLookTargetSometimes;
import net.minecraft.world.entity.ai.behavior.ShufflingList;
import net.minecraft.world.entity.ai.behavior.declarative.Trigger;
import net.minecraft.world.entity.ai.memory.ExpirableValue;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.sensing.SensorType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.TransientEntitySectionManager;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventDispatcher;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureCheck;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.ticks.LevelTickAccess;
import org.apache.commons.lang3.mutable.Mutable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sorts every class into one of three kinds for {@link Copier}.
 *
 * <ul>
 *   <li><b>VALUE</b>: never changes once made (text, block states, registry entries, records). Remembered by reference.</li>
 *   <li><b>BOUNDARY</b>: a shared game structure (a world, another entity, the renderer, the sound engine). Remembered by
 *   reference; its own state is captured separately where it matters, or not at all when it's rebuilt from other state.</li>
 *   <li><b>THROUGH</b>: never changes itself, but holds on to something that does: a piece of game code that keeps its own
 *   timer (villagers looking for a bed), or a mob's memory with a time limit. Remembered by reference, and what's inside
 *   is copied.</li>
 *   <li><b>OWNED</b>: everything else. Copied field by field, all the way down.</li>
 * </ul>
 *
 * <p>The default is OWNED on purpose: a class nobody thought about gets copied rather than forgotten. The checker
 * ({@code /retake check}) is what tells us when that default was wrong.
 *
 * <p>Game classes are always named here as class literals, never as text. In the released game Minecraft's classes are
 * renamed ({@code net.minecraft.class_1234}), and only class literals get renamed along with them when the mod is built.
 */
public final class Rules {
    public enum Kind { VALUE, BOUNDARY, THROUGH, OWNED }

    private static final ClassValue<Kind> KINDS = new ClassValue<>() {
        @Override
        protected Kind computeValue(Class<?> type) {
            return classify(type);
        }
    };

    /** JDK containers that are safe to empty and refill through their own interface. */
    private static final Set<String> PLAIN = Set.of(
            "java.util.ArrayList", "java.util.LinkedList", "java.util.ArrayDeque", "java.util.HashSet",
            "java.util.LinkedHashSet", "java.util.TreeSet", "java.util.HashMap", "java.util.LinkedHashMap",
            "java.util.TreeMap", "java.util.EnumMap", "java.util.IdentityHashMap", "java.util.PriorityQueue",
            "java.util.Vector", "java.util.Stack", "java.util.concurrent.ConcurrentHashMap",
            "java.util.concurrent.ConcurrentLinkedQueue", "java.util.concurrent.ConcurrentLinkedDeque",
            "java.util.concurrent.CopyOnWriteArrayList", "java.util.concurrent.CopyOnWriteArraySet",
            "java.util.concurrent.ConcurrentSkipListMap", "java.util.concurrent.ConcurrentSkipListSet",
            "java.util.concurrent.LinkedBlockingQueue", "java.util.concurrent.LinkedBlockingDeque",
            "java.util.concurrent.ArrayBlockingQueue");

    /**
     * Library collections that can't change. ({@code Arrays.asList} is left out on purpose: its {@code set} writes
     * through, and an inventory is one of those.)
     */
    private static final String[] IMMUTABLE_PREFIXES = {
            "java.util.ImmutableCollections", "java.util.Collections$Unmodifiable", "java.util.Collections$Empty",
            "java.util.Collections$Singleton", "java.util.Collections$CopiesList",
            "com.google.common.collect.Immutable", "com.google.common.collect.Regular", "com.google.common.collect.Singleton",
            "com.google.common.collect.Empty", "com.google.common.collect.SparseImmutable",
            "com.google.common.collect.DenseImmutable",
            "it.unimi.dsi.fastutil.objects.ObjectLists$Empty", "it.unimi.dsi.fastutil.objects.ObjectLists$Singleton",
            "it.unimi.dsi.fastutil.objects.ObjectLists$Unmodifiable"};

    /** Library packages (their names are the same in the released game). */
    private static final String[] BOUNDARY_PACKAGES = {
            "java.io.", "java.nio.", "java.net.", "java.lang.reflect.", "java.lang.invoke.", "java.util.logging.",
            "java.util.concurrent.locks.", "java.util.stream.", "javax.", "sun.", "jdk.",
            "io.netty.", "org.lwjgl.", "org.slf4j.", "org.apache.logging.", "com.mojang.blaze3d.", "com.mojang.renderpearl.",
            "com.mojang.brigadier.",
            "com.mojang.jtracy.", "com.google.common.cache.", "com.google.common.util.concurrent.", "oshi.",
            "net.fabricmc.", "net.irisshaders.", "net.caffeinemc.",
            // Online services that hang everything they have on the player list: friends, outfits, their own connections.
            // None of it belongs to the world, and copying it took longer than copying your whole game.
            "gg.essential.", "de.maxhenkel.voicechat.", "kotlin.coroutines.", "kotlinx."};

    /**
     * Parts of those packages that do hold game state. Lithium keeps the list of what every mob is doing right now in a
     * list of its own (left alone, a mob that was walking at the save stands still forever after a rewind), and swaps the
     * inside of chests and hoppers for a list of its own.
     */
    private static final String[] OWNED_PACKAGES = {
            "net.caffeinemc.mods.lithium.common.util.collections.", "net.caffeinemc.mods.lithium.common.hopper."};

    /** Lithium's listeners for things moving near a hopper. They're signed up with the world, so the live ones stay. */
    private static final String LIVE_PACKAGE = "net.caffeinemc.mods.lithium.common.tracking.";

    private static final String[] VALUE_PACKAGES = {
            "java.time.", "java.util.regex.", "com.mojang.serialization.", "com.mojang.datafixers.", "com.mojang.authlib.",
            "com.google.gson."};

    private static final Class<?>[] BOUNDARY_TYPES = {
            Thread.class, ThreadLocal.class, ClassLoader.class, Runnable.class,
            java.util.concurrent.Executor.class, java.util.concurrent.Future.class,
            java.util.concurrent.CompletionStage.class, java.util.concurrent.locks.Lock.class,
            java.util.concurrent.Semaphore.class, java.util.concurrent.CountDownLatch.class,
            java.util.Timer.class, java.util.WeakHashMap.class,
            // The world and its big shared parts
            Level.class, BlockGetter.class, Entity.class, BlockEntity.class, MinecraftServer.class, Minecraft.class,
            ChunkSource.class, ChunkHolder.class, ChunkMap.class, PlayerList.class,
            PacketListener.class, Connection.class, Registry.class, HolderLookup.class,
            HolderLookup.Provider.class, HolderGetter.class, ReloadableServerRegistries.class, ResourceManager.class,
            EntityInLevelCallback.class, Heightmap.class, LevelChunkSection.class, PalettedContainer.class,
            LevelLightEngine.class, LevelTickAccess.class, PoiManager.class,
            SavedDataStorage.class, TicketStorage.class, PersistentEntitySectionManager.class,
            TransientEntitySectionManager.class, LevelEntityGetter.class, EntitySectionStorage.class,
            GameEventDispatcher.class, ServerWaypointManager.class, LevelDebugSynchronizers.class,
            StructureCheck.class, ChunkGenerator.class, BiomeResolver.class, HolderGetter.Provider.class, SuggestionBox.class, RandomState.class, ServerAdvancementManager.class,
            RecipeManager.class, ClientRecipeContainer.class, Commands.class, CommandSourceStack.class,
            AttributeSupplier.class,
            // Screens and options
            Gui.class, Hud.class, Screen.class, DebugScreenOverlay.class, Options.class, KeyMapping.class, Window.class,
            // Drawing: rebuilt from game state, or captured on its own where it carries state
            LevelRenderer.class, LevelExtractor.class, GameRenderer.class, Camera.class, FirstPersonHandsAndItemsRenderer.class,
            SkyRenderer.class, DeltaTracker.class,
            EntityRenderDispatcher.class, BlockEntityRenderDispatcher.class, EntityRenderer.class, BlockEntityRenderer.class,
            ItemModelResolver.class, MapRenderer.class,
            ModelManager.class, BlockStateModelPart.class, QuadCollection.class, WaypointStyleManager.class, BlockColors.class, Model.class, ModelPart.class, Font.class,
            TextureManager.class, TextureHandle.class, TextureAtlasSprite.class, SpriteContents.class, AtlasManager.class,
            MapTextureManager.class, NativeImage.class, SkinManager.class, RenderBuffers.class,
            ByteBufferBuilder.class, ViewArea.class, SectionRenderDispatcher.class,
            RenderTarget.class, PostChain.class, ShaderManager.class,
            RenderType.class, RenderPipeline.class, GpuTexture.class, GpuTextureView.class, GpuBuffer.class,
            ParticleEngine.class, ParticleResources.class, ParticleProvider.class, SpriteSet.class,
            ToastManager.class, net.minecraft.client.multiplayer.SessionSearchTrees.class,
            net.minecraft.client.multiplayer.ClientSuggestionContext.class, net.minecraft.client.DebugQueryHandler.class,
            net.minecraft.client.multiplayer.PingDebugMonitor.class, net.minecraft.world.flag.FeatureFlagSet.class,
            // Sound: captured by SoundState
            SoundManager.class, SoundEngine.class, SoundBufferLibrary.class, SoundEngineExecutor.class, ChannelAccess.class,
            Listener.class, Sound.class, WeighedSoundEvents.class, MusicManager.class,
            com.mojang.blaze3d.audio.Channel.class, ChannelAccess.ChannelHandle.class,
            // Global tables shared by every chunk
            net.minecraft.core.IdMapper.class, net.minecraft.world.level.chunk.PalettedContainerFactory.class};

    private static final Class<?>[] VALUE_TYPES = {
            String.class, Number.class, Boolean.class, Character.class, Class.class, Enum.class, java.util.UUID.class,
            java.util.Optional.class, java.util.OptionalInt.class, java.util.OptionalLong.class,
            java.util.OptionalDouble.class, java.util.Locale.class, java.lang.ref.Reference.class, Packet.class,
            Identifier.class, ResourceKey.class, Holder.class, HolderSet.class, TagKey.class,
            Block.class, Item.class, Fluid.class, EntityType.class, BlockEntityType.class, MobEffect.class,
            SoundEvent.class, ParticleLimit.class, ParticleType.class, ParticleOptions.class, MemoryModuleType.class, SensorType.class,
            Activity.class, PoiType.class, Attribute.class, StatType.class, Stat.class,
            GameEvent.class, GameRule.class, Biome.class, DimensionType.class, DamageSource.class, DataComponentType.class,
            EntityDataSerializer.class, StateHolder.class, Component.class, Style.class, TextColor.class, Vec3.class, ChunkPos.class,
            SectionPos.class, AABB.class, Vec2.class, VoxelShape.class, EntityDimensions.class};

    public static Kind kind(Object v) {
        if (v == ItemStack.EMPTY) return Kind.VALUE;
        if (v instanceof java.util.Optional<?> o) {
            return o.isPresent() && o.get() instanceof ExpirableValue ? Kind.THROUGH : Kind.VALUE;
        }
        return KINDS.get(v.getClass());
    }

    static Kind classify(Class<?> c) {
        if (c.isArray()) return Kind.OWNED;
        // Atomics extend Number, so they have to be caught before the value check below.
        if (java.util.concurrent.atomic.AtomicLong.class == c || java.util.concurrent.atomic.AtomicInteger.class == c
                || java.util.concurrent.atomic.AtomicBoolean.class == c
                || java.util.concurrent.atomic.AtomicReference.class == c) {
            return Kind.OWNED;
        }
        // So do these small boxes around a number the game counts with.
        if (Mutable.class.isAssignableFrom(c)) return Kind.OWNED;
        if (c.isPrimitive() || c.isRecord() || c.isHidden() || c.isSynthetic() || c.getName().contains("$$Lambda")) {
            return !c.isRecord() && c.getName().startsWith("net.minecraft.") && lambdaFields(c).length > 0
                    ? Kind.THROUGH : Kind.VALUE;
        }
        String name = c.getName();
        for (String p : IMMUTABLE_PREFIXES) if (name.startsWith(p)) return Kind.VALUE;
        for (Class<?> t : VALUE_TYPES) if (t.isAssignableFrom(c)) return Kind.VALUE;
        if (Vec3i.class.isAssignableFrom(c) && c != BlockPos.MutableBlockPos.class) return Kind.VALUE;
        if (DataComponentMap.class.isAssignableFrom(c) && !PatchedDataComponentMap.class.isAssignableFrom(c)) return Kind.VALUE;
        // Sound instances are plain state (volume, position, done) that the rewind restores.
        if (SoundInstance.class.isAssignableFrom(c)) return Kind.OWNED;
        for (Class<?> t : BOUNDARY_TYPES) if (t.isAssignableFrom(c)) return Kind.BOUNDARY;
        for (String p : VALUE_PACKAGES) if (name.startsWith(p)) return Kind.VALUE;
        for (String p : OWNED_PACKAGES) if (name.startsWith(p)) return Kind.OWNED;
        for (String p : BOUNDARY_PACKAGES) if (name.startsWith(p)) return Kind.BOUNDARY;
        return Kind.OWNED;
    }

    private static final Field[] NONE = {};

    private static final ClassValue<Field[]> LAMBDA_FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            List<Field> out = new ArrayList<>();
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                Kind kind = classify(f.getType());
                if (kind == Kind.VALUE || kind == Kind.BOUNDARY) continue;
                try {
                    f.setAccessible(true);
                    out.add(f);
                } catch (RuntimeException e) {
                    // Not ours to look into.
                }
            }
            return out.isEmpty() ? NONE : out.toArray(Field[]::new);
        }
    };

    /** The variables a piece of game code took along when it was made, if they could be ones that change. */
    static Field[] lambdaFields(Class<?> lambda) {
        return LAMBDA_FIELDS.get(lambda);
    }

    /**
     * Whether something found inside a piece of game code is worth copying: counters, lists of what was tried, and the
     * parts of a mob's brain. Anything else in there is only being pointed at, and is copied where it belongs.
     */
    static boolean insideLambda(Object v) {
        Kind kind = kind(v);
        if (kind == Kind.THROUGH) return true;
        if (kind != Kind.OWNED) return false;
        return v instanceof Mutable || v instanceof BehaviorControl || v instanceof Trigger || v instanceof ShufflingList
                || v instanceof SetEntityLookTargetSometimes.Ticker
                || v instanceof java.util.concurrent.atomic.AtomicInteger
                || v instanceof java.util.concurrent.atomic.AtomicLong
                || v instanceof java.util.concurrent.atomic.AtomicBoolean
                || v.getClass().getName().startsWith("it.unimi.dsi.fastutil.");
    }

    /** JDK containers handled through their interface (fast). Everything else is copied field by field. */
    static boolean isPlainContainer(Class<?> c) {
        return PLAIN.contains(c.getName());
    }

    /** Fields never copied at all. */
    static boolean skipField(Field f) {
        Class<?> t = f.getType();
        return t == org.slf4j.Logger.class;
    }

    /**
     * References that must stay pointing at what they point at now: which world an object is in, its network
     * connection and the entity manager's listener all belong to the live game, and the rewind fixes them itself.
     */
    static boolean keepCurrent(Field f) {
        Class<?> t = f.getType();
        return Level.class.isAssignableFrom(t) || PacketListener.class.isAssignableFrom(t)
                || EntityInLevelCallback.class.isAssignableFrom(t) || MinecraftServer.class.isAssignableFrom(t)
                || Minecraft.class.isAssignableFrom(t) || Connection.class.isAssignableFrom(t)
                || PlayerList.class.isAssignableFrom(t) || t.getName().startsWith(LIVE_PACKAGE);
    }

    private static final Set<Class<?>> WARNED = Collections.newSetFromMap(new ConcurrentHashMap<>());

    static void warnOnce(Class<?> c, Throwable t) {
        if (WARNED.add(c)) Retake.LOG.warn("Couldn't restore a {}: {}", c.getName(), t.toString());
    }

    private Rules() {
    }
}
