package com.studiobing.retake.copy;

import com.studiobing.retake.Retake;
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
import net.minecraft.network.chat.SignedMessageChain;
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
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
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
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sorts every class into one of five kinds for {@link Copier}.
 *
 * <ul>
 *   <li><b>VALUE</b>: never changes once made (text, block states, registry entries, records). Remembered by reference.</li>
 *   <li><b>BOUNDARY</b>: a shared game structure (a world, another entity, the renderer, the sound engine). Remembered by
 *   reference; its own state is captured separately where it matters, or not at all when it's rebuilt from other state.</li>
 *   <li><b>THROUGH</b>: never changes itself, but holds on to something that does: a piece of game code that keeps its own
 *   timer (villagers looking for a bed), or a mob's memory with a time limit. Remembered by reference, and what's inside
 *   is copied.</li>
 *   <li><b>LIVE</b>: belongs to another mod and only works as it is right now, like a buffer on the graphics card or an open file. Not even
 *   what points at it is put back.</li>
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
    public enum Kind { VALUE, BOUNDARY, THROUGH, LIVE, OWNED }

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
            "net.fabricmc.", "net.irisshaders.", "net.caffeinemc.", "kotlin.coroutines.", "kotlinx."};

    /**
     * Parts of those packages that do hold game state. Lithium keeps the list of what every mob is doing right now in a
     * list of its own (left alone, a mob that was walking at the save stands still forever after a rewind), and swaps the
     * inside of chests and hoppers for a list of its own.
     */
    private static final String[] OWNED_PACKAGES = {
            "net.caffeinemc.mods.lithium.common.util.collections.", "net.caffeinemc.mods.lithium.common.hopper."};

    private static final String[] LIVE_PACKAGES = {
            // Lithium's listeners for things moving near a hopper. They're signed up with the world, so the live ones stay.
            "net.caffeinemc.mods.lithium.common.tracking.",
            // Online services that hang everything they have on the player list: friends, outfits, their own connections.
            // None of it belongs to the world, and copying it took longer than copying your whole game.
            "gg.essential.", "cc.cosmetica.", "de.maxhenkel.voicechat.", "su.plo.voice.",
            // Outfits and emotes on every player, drawn by a program outside of Java. It gets told where its things are in memory,
            // and if they aren't there anymore the game is gone without an error.
            "org.polyfrost.polyplus.", "org.polyfrost.plusrenderer.",
            // Maps, and land drawn far away. Xaero's hang the whole map on your connection, which is more than all of the game
            // has, and going back to a buffer they had thrown away since the save crashed the game.
            "xaero.", "com.seibel.distanthorizons.",
            // How Create draws, with memory it asks the computer for itself. There's not even an error if that's gone, only no game.
            "dev.engine_room.flywheel.", "com.zurrtum.create.client.flywheel.",
            // Controllers and headsets hang on the way you walk. One that was unplugged since the save can't be used anymore.
            "dev.isxander.controlify.", "org.vivecraft.",
            // What two games are sending each other, on your connection.
            "ch.endte.syncmatica.", "com.moulberry.axiom.world_",
            // Where every step's sound comes from, together with its settings, its files and a look for updates.
            "eu.ha3.presencefootsteps.sound.SoundEngine",
            // A list that another thread works through at the same time.
            "fun.qu_an.minecraft.asyncparticles.client.util.", "fabric.fun.qu_an.minecraft.asyncparticles.client.util."};

    /** Open files, connections and devices. Going back to one that was closed since the save would crash the game or hang it. */
    private static final Class<?>[] OPEN = {
            java.io.InputStream.class, java.io.OutputStream.class, java.io.RandomAccessFile.class, java.nio.Buffer.class,
            java.nio.channels.Channel.class, java.nio.file.WatchService.class, java.nio.file.WatchKey.class, java.net.Socket.class,
            // Whoever has one of these also has something outside of Java that gets thrown away together with it.
            java.lang.ref.Cleaner.class, java.lang.ref.Cleaner.Cleanable.class};

    private static final String[] VALUE_PACKAGES = {
            "java.time.", "java.util.regex.", "com.mojang.serialization.", "com.mojang.datafixers.", "com.mojang.authlib.",
            "com.google.gson."};

    private static final Class<?>[] BOUNDARY_TYPES = {
            Thread.class, ThreadLocal.class, ClassLoader.class, Runnable.class, java.util.concurrent.Executor.class,
            java.util.concurrent.Future.class, java.util.concurrent.CompletionStage.class,
            java.util.concurrent.locks.Lock.class, java.util.concurrent.Semaphore.class,
            java.util.concurrent.CountDownLatch.class, java.util.Timer.class, java.util.WeakHashMap.class,
            // The world and its big shared parts
            Level.class, BlockGetter.class, Entity.class, BlockEntity.class, MinecraftServer.class, ChunkSource.class,
            ChunkHolder.class, ChunkMap.class, PlayerList.class, PacketListener.class, Connection.class,
            Registry.class, HolderLookup.class, HolderLookup.Provider.class, HolderGetter.class,
            ReloadableServerRegistries.class, ResourceManager.class, EntityInLevelCallback.class, Heightmap.class,
            LevelChunkSection.class, PalettedContainer.class, LevelLightEngine.class, LevelTickAccess.class,
            PoiManager.class, SavedDataStorage.class, TicketStorage.class, PersistentEntitySectionManager.class,
            TransientEntitySectionManager.class, LevelEntityGetter.class, EntitySectionStorage.class,
            GameEventDispatcher.class, ServerWaypointManager.class, LevelDebugSynchronizers.class,
            StructureCheck.class, ChunkGenerator.class, BiomeResolver.class, HolderGetter.Provider.class,
            SuggestionBox.class, RandomState.class, ServerAdvancementManager.class, RecipeManager.class,
            Commands.class, CommandSourceStack.class, AttributeSupplier.class,
            // Global tables shared by every chunk
            net.minecraft.core.IdMapper.class, net.minecraft.world.level.chunk.PalettedContainerFactory.class};

    /** What only a game has, and a server doesn't (see {@link ScreenRules}). */
    private static volatile Class<?>[] boundaryToo = {}, ownedToo = {}, graphics = {};
    private static volatile @Nullable Class<?> keptToo;

    /** Before anything is copied, or it would be too late for what was looked at already. */
    static void alsoKnow(Class<?>[] boundary, Class<?>[] owned, Class<?>[] onGraphicsCard, Class<?> kept) {
        boundaryToo = boundary;
        ownedToo = owned;
        graphics = onGraphicsCard;
        keptToo = kept;
    }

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
        // The world doesn't know of these, only the dragon they're a part of.
        if (EnderDragonPart.class == c) return Kind.OWNED;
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
        for (Class<?> t : ownedToo) if (t.isAssignableFrom(c)) return Kind.OWNED;
        if (onGraphicsCard(c)) return Kind.LIVE;
        for (Class<?> t : boundaryToo) if (t.isAssignableFrom(c)) return Kind.BOUNDARY;
        for (Class<?> t : BOUNDARY_TYPES) if (t.isAssignableFrom(c)) return Kind.BOUNDARY;
        for (String p : VALUE_PACKAGES) if (name.startsWith(p)) return Kind.VALUE;
        for (String p : OWNED_PACKAGES) if (name.startsWith(p)) return Kind.OWNED;
        if (live(c) || outside(c)) return Kind.LIVE;
        for (String p : BOUNDARY_PACKAGES) if (name.startsWith(p)) return Kind.BOUNDARY;
        return draws(c) ? Kind.LIVE : Kind.OWNED;
    }

    /** From one of those packages, or made out of something that is. */
    private static boolean live(Class<?> c) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (String p : LIVE_PACKAGES) if (k.getName().startsWith(p)) return true;
        }
        return false;
    }

    /**
     * Whether it has something of its own on the graphics card. Other mods hang such things on the game's, and swap them for new
     * ones whenever they like. The old one is thrown away then, and drawing with it again would crash the game. The same goes for
     * everything else that can be closed, but only in other mods: the game itself has nothing like that where it matters.
     */
    private static boolean draws(Class<?> c) {
        boolean game = c.getName().startsWith("net.minecraft.") || c.getName().startsWith("com.mojang.");
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            Field[] fields = fields(k);
            // Made to work together with yet another mod, which isn't there. Nobody can look inside.
            if (fields == null) return true;
            for (Field f : fields) if (!Modifier.isStatic(f.getModifiers()) && (onGraphicsCard(f) || !game && open(f.getType()))) return true;
        }
        return false;
    }

    private static boolean onGraphicsCard(Field f) {
        Type type;
        try {
            type = f.getGenericType();
        } catch (RuntimeException | LinkageError e) {
            type = f.getType();
        }
        return onGraphicsCard(type);
    }

    private static boolean onGraphicsCard(Type type) {
        if (type instanceof ParameterizedType p) {
            for (Type of : p.getActualTypeArguments()) if (onGraphicsCard(of)) return true;
            return onGraphicsCard(p.getRawType());
        }
        if (type instanceof WildcardType w) return onGraphicsCard(w.getUpperBounds()[0]);
        if (type instanceof GenericArrayType a) return onGraphicsCard(a.getGenericComponentType());
        if (!(type instanceof Class<?> c)) return false;
        while (c.isArray()) c = c.getComponentType();
        for (Class<?> g : graphics) if (g.isAssignableFrom(c)) return true;
        return false;
    }

    private static boolean open(Class<?> c) {
        while (c.isArray()) c = c.getComponentType();
        for (Class<?> o : OPEN) if (o.isAssignableFrom(c)) return true;
        return c.getName().startsWith("org.lwjgl.") || c.getName().startsWith("java.lang.foreign.") || outside(c);
    }

    private static final ClassValue<Boolean> OUTSIDE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> c) {
            // Java's own and the game's are all looked after somewhere else.
            if (c.getClassLoader() == null || c.getName().startsWith("net.minecraft.") || c.getName().startsWith("com.mojang.")) return false;
            try {
                for (Method m : c.getDeclaredMethods()) if (Modifier.isNative(m.getModifiers())) return true;
            } catch (LinkageError e) {
                // Made to work together with yet another mod, which isn't there.
            }
            return c.getSuperclass() != null && outside(c.getSuperclass());
        }
    };

    /**
     * Whether it's done by a program outside of Java, which is where another mod's own graphics or physics come from. All Java
     * has of those is a number that says where they are in memory. An old number ends the whole game, without an error.
     */
    private static boolean outside(Class<?> c) {
        return OUTSIDE.get(c);
    }

    /** What a class has, or null if one of those things is from a mod that isn't there. */
    static Field @Nullable [] fields(Class<?> c) {
        try {
            return c.getDeclaredFields();
        } catch (LinkageError e) {
            return null;
        }
    }

    private static final Field[] NONE = {};

    private static final ClassValue<Field[]> LAMBDA_FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            List<Field> out = new ArrayList<>();
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                Kind kind = classify(f.getType());
                if (kind == Kind.VALUE || kind == Kind.BOUNDARY || kind == Kind.LIVE) continue;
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
                // How many messages a player has signed. The server counts along, and doesn't believe any after one that's off.
                || v instanceof SignedMessageChain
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
                || keptToo != null && keptToo.isAssignableFrom(t) || Connection.class.isAssignableFrom(t)
                || PlayerList.class.isAssignableFrom(t) || onGraphicsCard(f) || open(t) || KINDS.get(t) == Kind.LIVE;
    }

    private static final Set<Class<?>> WARNED = Collections.newSetFromMap(new ConcurrentHashMap<>());

    static void warnOnce(Class<?> c, Throwable t) {
        if (WARNED.add(c)) Retake.LOG.warn("Couldn't restore a {}: {}", c.getName(), t.toString());
    }

    private Rules() {
    }
}
