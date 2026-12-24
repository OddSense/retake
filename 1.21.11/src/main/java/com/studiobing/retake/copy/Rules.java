package com.studiobing.retake.copy;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.studiobing.retake.Retake;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.Framebuffer;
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
import net.minecraft.component.ComponentMap;
import net.minecraft.component.ComponentType;
import net.minecraft.component.MergedComponentMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityDimensions;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ai.brain.Activity;
import net.minecraft.entity.ai.brain.Memory;
import net.minecraft.entity.ai.brain.MemoryModuleType;
import net.minecraft.entity.ai.brain.sensor.SensorType;
import net.minecraft.entity.ai.brain.task.LookAtMobWithIntervalTask;
import net.minecraft.entity.ai.brain.task.Task;
import net.minecraft.entity.ai.brain.task.TaskRunnable;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.TrackedDataHandler;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.fluid.Fluid;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleType;
import net.minecraft.recipe.ServerRecipeManager;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.ReloadableRegistries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.resource.ResourceManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.ServerAdvancementLoader;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.debug.SubscriptionTracker;
import net.minecraft.server.network.ServerWaypointHandler;
import net.minecraft.server.world.ChunkHolder;
import net.minecraft.server.world.ChunkTicketManager;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerEntityManager;
import net.minecraft.sound.SoundEvent;
import net.minecraft.stat.Stat;
import net.minecraft.stat.StatType;
import net.minecraft.state.State;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.collection.ShufflingList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Vec3i;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.PersistentStateManager;
import net.minecraft.world.StructureLocator;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkManager;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.light.LightingProvider;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.entity.ClientEntityManager;
import net.minecraft.world.entity.EntityChangeListener;
import net.minecraft.world.entity.EntityLookup;
import net.minecraft.world.entity.SectionedEntityCache;
import net.minecraft.world.event.GameEvent;
import net.minecraft.world.event.listener.GameEventDispatchManager;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.poi.PointOfInterestType;
import net.minecraft.world.tick.QueryableTickScheduler;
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
            "io.netty.", "org.lwjgl.", "org.slf4j.", "org.apache.logging.", "com.mojang.blaze3d.", "com.mojang.brigadier.",
            "com.mojang.jtracy.", "com.google.common.cache.", "com.google.common.util.concurrent.", "oshi.",
            "org.joml.Matrix", "net.fabricmc.", "net.irisshaders.", "net.caffeinemc.",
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
            World.class, BlockView.class, Entity.class, BlockEntity.class, MinecraftServer.class, MinecraftClient.class,
            ChunkManager.class, ChunkHolder.class, ServerChunkLoadingManager.class, PlayerManager.class,
            PacketListener.class, ClientConnection.class, Registry.class, RegistryWrapper.class,
            RegistryWrapper.WrapperLookup.class, ReloadableRegistries.class, ResourceManager.class,
            EntityChangeListener.class, Heightmap.class, ChunkSection.class, PalettedContainer.class,
            LightingProvider.class, QueryableTickScheduler.class, PointOfInterestStorage.class,
            PersistentStateManager.class, ChunkTicketManager.class, ServerEntityManager.class,
            ClientEntityManager.class, EntityLookup.class, SectionedEntityCache.class,
            GameEventDispatchManager.class, ServerWaypointHandler.class, SubscriptionTracker.class,
            StructureLocator.class, ChunkGenerator.class, NoiseConfig.class, ServerAdvancementLoader.class,
            ServerRecipeManager.class, ClientRecipeManager.class, CommandManager.class, ServerCommandSource.class,
            DefaultAttributeContainer.class,
            // Screens and options
            Screen.class, DebugHud.class, GameOptions.class, KeyBinding.class, Window.class,
            // Drawing: rebuilt from game state, or captured on its own where it carries state
            WorldRenderer.class, GameRenderer.class, Camera.class, HeldItemRenderer.class, RenderTickCounter.class,
            EntityRenderManager.class, BlockEntityRenderManager.class, EntityRenderer.class, BlockEntityRenderer.class,
            ItemModelManager.class, ItemRenderer.class, MapRenderer.class, BlockRenderManager.class,
            BakedModelManager.class, BlockColors.class, Model.class, ModelPart.class, TextRenderer.class,
            TextureManager.class, AbstractTexture.class, Sprite.class, SpriteContents.class, AtlasManager.class,
            MapTextureManager.class, NativeImage.class, PlayerSkinProvider.class, BufferBuilderStorage.class,
            VertexConsumerProvider.class, BufferAllocator.class, BuiltChunkStorage.class, ChunkBuilder.class,
            LightmapTextureManager.class, Framebuffer.class, PostEffectProcessor.class, ShaderLoader.class,
            RenderLayer.class, RenderPipeline.class, GpuTexture.class, GpuTextureView.class, GpuBuffer.class,
            ParticleManager.class, ParticleSpriteManager.class, ParticleFactory.class, SpriteProvider.class,
            ToastManager.class, net.minecraft.client.search.SearchManager.class,
            net.minecraft.client.network.ClientCommandSource.class, net.minecraft.client.network.DataQueryHandler.class,
            net.minecraft.recipe.BrewingRecipeRegistry.class, net.minecraft.item.FuelRegistry.class,
            net.minecraft.client.network.PingMeasurer.class, net.minecraft.resource.featuretoggle.FeatureSet.class,
            // Sound: captured by SoundState
            SoundManager.class, SoundSystem.class, SoundLoader.class, SoundExecutor.class, Channel.class,
            SoundListener.class, Sound.class, WeightedSoundSet.class, MusicTracker.class,
            net.minecraft.client.sound.Source.class, Channel.SourceManager.class,
            // Global tables shared by every chunk
            net.minecraft.util.collection.IdList.class, net.minecraft.world.chunk.PalettesFactory.class};

    private static final Class<?>[] VALUE_TYPES = {
            String.class, Number.class, Boolean.class, Character.class, Class.class, Enum.class, java.util.UUID.class,
            java.util.Optional.class, java.util.OptionalInt.class, java.util.OptionalLong.class,
            java.util.OptionalDouble.class, java.util.Locale.class, java.lang.ref.Reference.class, Packet.class,
            Identifier.class, RegistryKey.class, RegistryEntry.class, RegistryEntryList.class, TagKey.class,
            Block.class, Item.class, Fluid.class, EntityType.class, BlockEntityType.class, StatusEffect.class,
            SoundEvent.class, ParticleType.class, ParticleEffect.class, MemoryModuleType.class, SensorType.class,
            Activity.class, PointOfInterestType.class, EntityAttribute.class, StatType.class, Stat.class,
            GameEvent.class, Biome.class, DimensionType.class, DamageSource.class, ComponentType.class,
            TrackedDataHandler.class, State.class, Text.class, Style.class, TextColor.class, Vec3d.class, ChunkPos.class,
            ChunkSectionPos.class, Box.class, Vec2f.class, VoxelShape.class, EntityDimensions.class};

    public static Kind kind(Object v) {
        if (v == ItemStack.EMPTY) return Kind.VALUE;
        if (v instanceof java.util.Optional<?> o) {
            return o.isPresent() && o.get() instanceof Memory ? Kind.THROUGH : Kind.VALUE;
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
        if (Vec3i.class.isAssignableFrom(c) && c != BlockPos.Mutable.class) return Kind.VALUE;
        if (ComponentMap.class.isAssignableFrom(c) && !MergedComponentMap.class.isAssignableFrom(c)) return Kind.VALUE;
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
        return v instanceof Mutable || v instanceof Task || v instanceof TaskRunnable || v instanceof ShufflingList
                || v instanceof LookAtMobWithIntervalTask.Interval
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
        return World.class.isAssignableFrom(t) || PacketListener.class.isAssignableFrom(t)
                || EntityChangeListener.class.isAssignableFrom(t) || MinecraftServer.class.isAssignableFrom(t)
                || MinecraftClient.class.isAssignableFrom(t) || ClientConnection.class.isAssignableFrom(t)
                || PlayerManager.class.isAssignableFrom(t) || t.getName().startsWith(LIVE_PACKAGE);
    }

    private static final Set<Class<?>> WARNED = Collections.newSetFromMap(new ConcurrentHashMap<>());

    static void warnOnce(Class<?> c, Throwable t) {
        if (WARNED.add(c)) Retake.LOG.warn("Couldn't restore a {}: {}", c.getName(), t.toString());
    }

    private Rules() {
    }
}
