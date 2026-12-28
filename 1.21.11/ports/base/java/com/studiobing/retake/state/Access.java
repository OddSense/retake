package com.studiobing.retake.state;

import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import com.studiobing.retake.CinematicCursor;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.Options;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookSignScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.BiomeAmbientSoundsHandler;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Util;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.LidBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Small doors into private game fields, opened by the access widener ({@code retake.accesswidener}). Kept in one place
 * so the rest of the code reads like plain logic. What a server has too is in {@link WorldAccess}.
 */
public final class Access extends WorldAccess {
    /** The same for the world you see. */
    public static Set<Object> seenSkips(ClientLevel cw) {
        Set<Object> skip = worldSkips(cw);
        skip.add(cw.tickingEntities);
        skip.add(cw.entityStorage);
        skip.add(cw.players);
        skip.add(cw.dragonParts);
        skip.add(cw.tintCaches);
        skip.remove(null);
        return skip;
    }


    // ================================================================ server

    public static int serverTicks(MinecraftServer server) {
        return server.tickCount;
    }

    public static Set<Object> networkSkips(ClientPacketListener handler) {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }


    // ================================================================ your game

    public static void setPaused(Minecraft client, boolean paused) {
        client.pause = paused;
    }

    public static int itemUseCooldown(Minecraft c) {
        return c.rightClickDelay;
    }

    public static void setItemUseCooldown(Minecraft c, int v) {
        c.rightClickDelay = v;
    }

    public static int attackCooldown(Minecraft c) {
        return c.missTime;
    }

    public static void setAttackCooldown(Minecraft c, int v) {
        c.missTime = v;
    }

    public static int trackingTick(Minecraft c) {
        return c.fpsPieRenderTicks;
    }

    public static void setTrackingTick(Minecraft c, int v) {
        c.fpsPieRenderTicks = v;
    }

    public static long uptimeInTicks(Minecraft c) {
        return c.clientTickCount;
    }

    public static void setUptimeInTicks(Minecraft c, long v) {
        c.clientTickCount = v;
    }

    /** Whether the key is physically down, even while the game is held and every key reads as up. */
    public static boolean reallyPressed(KeyMapping key) {
        return key.isDown;
    }

    private static final Set<InputConstants.Key> BUTTONS = new HashSet<>();

    /** The game only says for some of the mouse's buttons whether they're down. */
    public static void button(InputConstants.Key button, boolean down) {
        if (down) BUTTONS.add(button);
        else BUTTONS.remove(button);
    }

    /** Keys pressed while a screen was open aren't counted as held. This catches one up with the keyboard and the mouse. */
    public static void catchUp(Minecraft client, KeyMapping key) {
        if (key.key.getType() == InputConstants.Type.KEYSYM) {
            key.isDown = InputConstants.isKeyDown(client.getWindow(), key.key.getValue());
        } else if (key.key.getType() == InputConstants.Type.MOUSE) {
            key.isDown = BUTTONS.contains(key.key);
        }
    }

    // ---- placing blocks

    public static boolean boundTo(KeyMapping key, InputConstants.Key button) {
        return key.key.equals(button);
    }

    /** How often a key was pressed since the last tick. */
    public static int presses(KeyMapping key) {
        return key.clickCount;
    }

    public static void forgetPresses(KeyMapping key) {
        key.clickCount = 0;
    }

    /** Looks up what's in the crosshair again, for the picture that's on screen. */
    public static void aim(Minecraft client) {
        client.gameRenderer.pick(client.getDeltaTracker().getGameTimeDeltaPartialTick(true));
    }

    /** What the game does for a right-click, for what's in the crosshair. */
    public static void use(Minecraft client) {
        client.startUseItem();
    }

    /**
     * Tells the world where you look, which it only hears once a tick otherwise. Stairs and the like go by that, and
     * would turn around after a moment.
     */
    public static void tellView(LocalPlayer player) {
        float yaw = player.getYRot(), pitch = player.getXRot();
        if (yaw == player.yRotLast && pitch == player.xRotLast) return;
        player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround(), player.horizontalCollision));
        player.yRotLast = yaw;
        player.xRotLast = pitch;
    }

    // ---- screens and the cursor

    public static CreativeModeTab openTab() {
        return CreativeModeInventoryScreen.selectedTab;
    }

    public static void setOpenTab(CreativeModeTab tab) {
        CreativeModeInventoryScreen.selectedTab = tab;
    }

    public static List<String> signLines(AbstractSignEditScreen sign) {
        return List.of(sign.messages);
    }

    public static int signRow(AbstractSignEditScreen sign) {
        return sign.line;
    }

    public static boolean signFront(AbstractSignEditScreen sign) {
        return sign.isFrontText;
    }

    public static void writeSign(AbstractSignEditScreen sign, List<String> lines, int row) {
        for (int i = 0; i < Math.min(lines.size(), sign.messages.length); i++) {
            sign.line = i;
            sign.setMessage(lines.get(i));
        }
        sign.line = row & 3;
        sign.signField.setCursorToEnd();
    }

    public static List<String> bookPages(BookEditScreen book) {
        return List.copyOf(book.pages);
    }

    public static List<String> bookPages(BookSignScreen book) {
        return List.copyOf(book.pages);
    }

    public static int openPage(BookEditScreen book) {
        return book.currentPage;
    }

    public static void writeBook(BookEditScreen book, List<String> pages, int page) {
        book.pages.clear();
        book.pages.addAll(pages);
        book.currentPage = Math.clamp(page, 0, pages.size() - 1);
        book.updatePageContent();
        book.updateButtonVisibility();
    }

    public static @Nullable String creativeTab() {
        return String.valueOf(BuiltInRegistries.CREATIVE_MODE_TAB.getKey(CreativeModeInventoryScreen.selectedTab));
    }

    public static void setCreativeTab(@Nullable Identifier id) {
        CreativeModeTab tab = id == null ? null : BuiltInRegistries.CREATIVE_MODE_TAB.getValue(id);
        if (tab != null) CreativeModeInventoryScreen.selectedTab = tab;
    }

    public static float creativeScroll(CreativeModeInventoryScreen screen) {
        return screen.scrollOffs;
    }

    public static String creativeSearch(CreativeModeInventoryScreen screen) {
        return screen.searchBox == null ? "" : screen.searchBox.getValue();
    }

    public static void setCreative(CreativeModeInventoryScreen screen, @Nullable String search, float scroll) {
        if (search != null && !search.isEmpty() && CreativeModeInventoryScreen.selectedTab.getType() == CreativeModeTab.Type.SEARCH) {
            screen.searchBox.setValue(search);
            screen.refreshSearchResults();
        }
        screen.scrollOffs = scroll;
        screen.getMenu().scrollTo(scroll);
    }

    public static int bookPage(BookViewScreen screen) {
        return screen.currentPage;
    }

    public static String chatText(ChatScreen screen) {
        return screen.input.getValue();
    }

    /** Opens a chest's lid all the way at once, and its other half's. */
    public static void raiseLid(ClientLevel world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        raise(world, pos);
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            raise(world, pos.relative(ChestBlock.getConnectedDirection(state)));
        }
    }

    private static void raise(ClientLevel world, BlockPos pos) {
        BlockEntity be = world.getBlockEntity(pos);
        if (be instanceof LidBlockEntity || be instanceof ShulkerBoxBlockEntity) raise(world, pos, be);
    }

    @SuppressWarnings("unchecked")
    private static <T extends BlockEntity> void raise(ClientLevel world, BlockPos pos, T be) {
        BlockState state = world.getBlockState(pos);
        BlockEntityTicker<T> ticker = state.getTicker(world, (BlockEntityType<T>) be.getType());
        if (ticker == null) return;
        be.triggerEvent(1, 1);
        for (int i = 0; i < 20; i++) ticker.tick(world, pos, state, be);
    }

    public static void setCursor(Minecraft client, double x, double y) {
        client.mouseHandler.xpos = x;
        client.mouseHandler.ypos = y;
    }

    /**
     * Leaves out how far the mouse moved in the last {@code millis}, while the picture stood still. Otherwise all of it
     * would arrive with the next frame, and your view would leap.
     */
    public static void leaveOutMouse(Minecraft client, long millis) {
        MouseHandler mouse = client.mouseHandler;
        double x = mouse.accumulatedDX, y = mouse.accumulatedDY;
        askForInput(client);
        mouse.accumulatedDX = x;
        mouse.accumulatedDY = y;
        mouse.lastHandleMovementTime += millis / 1000.0;
    }

    /** What the game does between two frames anyway: hands out every key press and mouse movement since the last time. */
    private static void askForInput(Minecraft client) {
        org.lwjgl.glfw.GLFW.glfwPollEvents();
    }

    public static double cursorX(MouseHandler mouse) {
        return mouse.xpos;
    }

    public static double cursorY(MouseHandler mouse) {
        return mouse.ypos;
    }

    public static void moveCursor(Minecraft client, double x, double y) {
        CinematicCursor.startOver(client);
        setCursor(client, x, y);
        client.mouseHandler.cursorEntered(); // or the jump would count as you moving the mouse
        InputConstants.grabOrReleaseMouse(client.getWindow(), GLFW.GLFW_CURSOR_NORMAL, x, y);
    }

    /** Hides or shows the cursor without the game knowing. */
    public static void showCursor(Minecraft client, boolean show) {
        GLFW.glfwSetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR, show ? GLFW.GLFW_CURSOR_NORMAL : GLFW.GLFW_CURSOR_DISABLED);
    }

    /** The game's own cursor goes to {@code x, y}, as if the mouse had moved it there. */
    public static void glideCursor(MouseHandler mouse, double x, double y) {
        mouse.accumulatedDX += x - mouse.xpos;
        mouse.accumulatedDY += y - mouse.ypos;
        mouse.xpos = x;
        mouse.ypos = y;
    }

    /** When the game last looked at how far the mouse went, in seconds. */
    public static double lastMouseTime(MouseHandler mouse) {
        return mouse.lastHandleMovementTime;
    }

    /** Hides the system's cursor, but the mouse still goes where that would be. */
    public static void hidePointer(Minecraft client) {
        GLFW.glfwSetInputMode(client.getWindow().handle(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_HIDDEN);
    }

    public static void showPointer(Minecraft client) {
        long window = client.getWindow().handle();
        if (GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_HIDDEN) {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        }
    }

    public static boolean pointerInWindow(Minecraft client) {
        return GLFW.glfwGetWindowAttrib(client.getWindow().handle(), GLFW.GLFW_HOVERED) == GLFW.GLFW_TRUE;
    }

    /** The name of the shape the cursor has, like "pointing_hand" over a button. */
    public static String pointerShape(Minecraft client) {
        return client.getWindow().currentCursor.toString();
    }

    /** How many pixels there are to one of what the mouse is measured in. On a Mac that's often two, elsewhere always one. */
    public static double pixelsPerPoint(Minecraft client) {
        Window window = client.getWindow();
        return window.getWidth() / (double) Math.max(1, window.getScreenWidth());
    }

    /** How much bigger the system draws its cursor than on a plain old screen. */
    public static double pointerScale(Minecraft client) {
        if (Util.getPlatform() == Util.OS.OSX) return pixelsPerPoint(client);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer x = stack.floats(1), y = stack.floats(1);
            GLFW.glfwGetWindowContentScale(client.getWindow().handle(), x, y);
            return x.get(0);
        }
    }

    public static float loadProgress(LevelLoadingScreen screen) {
        return screen.loadTracker.serverProgress();
    }

    /** Everything that makes the distance hazy. Only the one for the open air remembers something, which is how much it rains. */
    public static List<?> haze() {
        return FogRenderer.FOG_ENVIRONMENTS;
    }

    /** Counts a key or a mouse button as just pressed, except for the ones in {@code not}. */
    public static void press(InputConstants.Key button, KeyMapping[] not) {
        for (KeyMapping key : KeyMapping.ALL.values()) {
            if (key.key.equals(button) && !List.of(not).contains(key)) key.clickCount++;
        }
    }

    /** What else is on the same key wasn't pressed, except for the ones in {@code not}. */
    public static void forgetOthers(KeyMapping pressed, KeyMapping[] not) {
        for (KeyMapping key : KeyMapping.ALL.values()) {
            if (key.key.equals(pressed.key) && !List.of(not).contains(key)) key.clickCount = 0;
        }
    }

    public static void clearKeyPresses() {
        for (KeyMapping k : KeyMapping.ALL.values()) k.clickCount = 0;
    }

    // ---- the chunk map: a ring of chunk slots around the player

    public static Object chunkMap(ClientChunkCache manager) {
        return manager.storage;
    }

    public static LongSet chunksOnScreen(ClientLevel world) {
        LongSet out = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        AtomicReferenceArray<LevelChunk> chunks = world.getChunkSource().storage.chunks;
        for (int i = 0; i < chunks.length(); i++) {
            LevelChunk chunk = chunks.get(i);
            if (chunk != null) out.add(chunk.getPos().toLong());
        }
        return out;
    }

    private static ClientChunkCache.Storage map(Object m) {
        return (ClientChunkCache.Storage) m;
    }

    public static AtomicReferenceArray<LevelChunk> mapChunks(Object m) {
        return map(m).chunks;
    }

    public static int mapCenterX(Object m) {
        return map(m).viewCenterX;
    }

    public static int mapCenterZ(Object m) {
        return map(m).viewCenterZ;
    }

    public static boolean mapInRadius(Object m, int x, int z) {
        return map(m).inRange(x, z);
    }

    public static int mapIndex(Object m, int x, int z) {
        return map(m).getIndex(x, z);
    }

    public static void mapSet(Object m, int index, LevelChunk chunk) {
        map(m).replace(index, chunk);
    }

    public static void mapUnload(Object m, int index, LevelChunk chunk) {
        map(m).drop(index, chunk);
    }

    // ---- drawing

    public static Object overlay(GameRenderer renderer) {
        return renderer.screenEffectRenderer;
    }

    public static Object[] worldRendererDeep(LevelRenderer r) {
        return new Object[]{r.destroyingBlocks, r.destructionProgress, r.weatherEffectRenderer};
    }

    public static Object lightmapRandom(LightTexture lightmap) {
        return lightmap.randomSource;
    }

    public static Object[] mouseSmoothers(MouseHandler mouse) {
        return new Object[]{mouse.smoothTurnX, mouse.smoothTurnY};
    }

    public static List<Object> animators(TextureManager textures) {
        List<Object> out = new ArrayList<>();
        for (Object listener : textures.tickableTextures) {
            if (listener instanceof TextureAtlas atlas) out.addAll(atlas.animatedTexturesStates);
        }
        return out;
    }

    /** Which pictures it goes through, and for how long. All that go through the same ones do it together. */
    private static String rhythm(Object listener, SpriteContents.AnimationState a) {
        int all = 1;
        for (SpriteContents.FrameInfo frame : a.animationInfo.frames) all = 31 * (31 * all + frame.index()) + frame.time();
        return ((TextureAtlas) listener).location() + " " + a.animationInfo.frames.size() + " " + Integer.toHexString(all);
    }

    static void notePictures(TextureManager textures, Map<String, int[]> notes) {
        for (Object listener : textures.tickableTextures) {
            if (listener instanceof TextureAtlas atlas) for (SpriteContents.AnimationState a : atlas.animatedTexturesStates) notes.put(rhythm(atlas, a), new int[]{a.frame, a.subFrame});
        }
    }

    static void showPictures(TextureManager textures, Map<String, int[]> notes) {
        for (Object listener : textures.tickableTextures) {
            if (!(listener instanceof TextureAtlas atlas)) continue;
            for (SpriteContents.AnimationState a : atlas.animatedTexturesStates) {
                int[] then = notes.get(rhythm(atlas, a));
                if (then == null || then.length != 2 || then[0] < 0 || then[0] >= a.animationInfo.frames.size()) continue;
                a.frame = then[0];
                a.subFrame = then[1];
            }
        }
        reuploadAnimations(textures);
    }

    /** Sends every animated texture's current frame to the graphics card, so the frozen frame shows the saved ones. */
    public static void reuploadAnimations(TextureManager textures) {
        for (Object listener : textures.tickableTextures) {
            if (!(listener instanceof TextureAtlas atlas) || atlas.animatedTexturesStates.isEmpty()) continue;
            List<Boolean> before = new ArrayList<>();
            for (SpriteContents.AnimationState a : atlas.animatedTexturesStates) {
                before.add(a.isDirty);
                a.isDirty = true;
            }
            atlas.uploadAnimationFrames();
            for (int i = 0; i < atlas.animatedTexturesStates.size(); i++) atlas.animatedTexturesStates.get(i).isDirty = before.get(i);
        }
    }

    /** Every compass and clock needle state the game made (they wobble toward their target over time). */
    private static final Set<Object> NEEDLES = Collections.newSetFromMap(new WeakHashMap<>());

    public static synchronized void trackNeedle(Object needle) {
        NEEDLES.add(needle);
    }

    public static synchronized List<Object> needles() {
        return new ArrayList<>(NEEDLES);
    }

    public static List<SectionRenderDispatcher.RenderSection> builtChunks(LevelRenderer r) {
        if (r.viewArea == null || r.viewArea.sections == null) return List.of();
        return java.util.Arrays.asList(r.viewArea.sections);
    }

    public static long fadeStart(SectionRenderDispatcher.RenderSection built) {
        return built.uploadedTime;
    }

    public static void setFadeStart(SectionRenderDispatcher.RenderSection built, long t) {
        built.uploadedTime = t;
    }

    /** Which chunks are drawn only gets worked out again when the camera moved, and as far as the renderer knows it didn't. */
    public static void forgetCamera(LevelRenderer r) {
        r.lastCameraSectionX = r.lastCameraSectionY = r.lastCameraSectionZ = Integer.MIN_VALUE;
        r.prevCamX = r.prevCamY = r.prevCamZ = r.prevCamRotX = r.prevCamRotY = Double.MIN_VALUE;
        r.lastTranslucentSortBlockPos = null;
        r.sectionOcclusionGraph.invalidate();
    }

    /** Where the camera was when the renderer last looked. */
    static SectionPos cameraSection(LevelRenderer r) {
        return SectionPos.of(r.lastCameraSectionX, r.lastCameraSectionY, r.lastCameraSectionZ);
    }

    /** Shows another world, the way the game does it when you go through a portal. */
    public static void showWorld(Minecraft client, ClientLevel world) {
        client.getConnection().level = world;
        client.setLevel(world);
    }

    /** Sodium decides about all of that by itself. */
    private static final boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");

    public static boolean terrainReady(LevelRenderer r) {
        if (!r.hasRenderedAllSections()) return false;
        // Which chunks can be seen is worked out on another thread.
        SectionOcclusionGraph seen = r.sectionOcclusionGraph;
        return SODIUM || !seen.needsFullUpdate && (seen.fullUpdateTask == null || seen.fullUpdateTask.isDone()) && !seen.needsFrustumUpdate.get();
    }

    /** The light as it's drawn is only worked out once a tick, and there won't be one before the saved frame is shown. */
    static void lightAgain(LightTexture light) {
        light.updateLightTexture = true;
    }

    /** The search in the recipe book goes through a list of its own, and only finds what's the very same thing in both. */
    static void searchRecipesAgain(Minecraft client) {
        client.getConnection().searchTrees().updateRecipes(client.player.getRecipeBook(), client.level);
    }

    // ---- keys that are set to toggle

    private static final int ON = 1, ON_LATER = 2;

    private static KeyMapping[] mayToggle(Options options) {
        return new KeyMapping[]{options.keyShift, options.keySprint, options.keyUse, options.keyAttack};
    }

    /** Which of them are on, or come on again once the screen closes. Negative for one that has to be held. */
    static int[] toggles(Options options) {
        return Arrays.stream(mayToggle(options)).mapToInt(key -> key instanceof ToggleKeyMapping sticky && sticky.needsToggle.getAsBoolean()
                ? (sticky.isDown ? ON : 0) | (sticky.releasedByScreenWhenDown ? ON_LATER : 0) : -1).toArray();
    }

    /** Never touches a key that has to be held. */
    static void setToggles(Options options, int[] then) {
        KeyMapping[] keys = mayToggle(options);
        for (int i = 0; i < keys.length && i < then.length; i++) {
            if (then[i] < 0 || !(keys[i] instanceof ToggleKeyMapping sticky) || !sticky.needsToggle.getAsBoolean()) continue;
            sticky.isDown = (then[i] & ON) != 0;
            sticky.releasedByScreenWhenDown = (then[i] & ON_LATER) != 0;
        }
    }

    /**
     * Waits until the graphics card has drawn everything it was asked to. Frames that aren't shown are only handed to it
     * along with the next one that is, so without this it had to work through all of them right after the jump, and the
     * picture stood still a second time.
     */
    public static void finishDrawing() {
        if (drawsWithOpenGl()) org.lwjgl.opengl.GL11.glFinish();
    }

    /**
     * Some mods have the game draw with Vulkan, and those hand over every frame on their own, shown or not. Asking OpenGL for
     * anything then doesn't even give an error: the whole game is gone on the spot, without a crash report.
     */
    private static boolean drawsWithOpenGl() {
        if (org.lwjgl.glfw.GLFW.glfwGetCurrentContext() == 0) return false;
        try {
            org.lwjgl.opengl.GL.getCapabilities();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    // ---- sound

    public static SoundEngine soundSystem(SoundManager manager) {
        return manager.soundEngine;
    }

    public static boolean started(SoundEngine system) {
        return system.loaded;
    }

    public static Map<SoundInstance, ChannelHandle> sources(SoundEngine system) {
        return system.instanceToChannel;
    }

    public static net.minecraft.client.sounds.ChannelAccess channel(SoundEngine system) {
        return system.channelAccess;
    }

    public static SoundEngineExecutor soundExecutor(SoundEngine system) {
        return system.executor;
    }

    public static Channel source(ChannelHandle manager) {
        return manager.channel;
    }

    public static Object[] soundCollections(SoundEngine s) {
        return new Object[]{s.tickingSounds, s.queuedSounds, s.soundDeleteTime, s.queuedTickableSounds, s.instanceBySource, s.gainBySource};
    }

    /** What's faded out right now, by kind of sound. Everything else is at full volume. */
    public static Object2FloatMap<SoundSource> volumes(SoundEngine s) {
        return s.gainBySource;
    }

    public static Map<SoundInstance, Integer> soundEnds(SoundEngine s) {
        return s.soundDeleteTime;
    }

    /** Sounds that are still to come, and in which tick. */
    public static Map<SoundInstance, Integer> soundsLater(SoundEngine s) {
        return s.queuedSounds;
    }

    public static List<TickableSoundInstance> soundsNextTick(SoundEngine s) {
        return s.queuedTickableSounds;
    }

    public static int soundTicks(SoundEngine s) {
        return s.tickCount;
    }

    public static void setSound(AbstractSoundInstance instance, Sound sound) {
        instance.sound = sound;
    }

    public static @Nullable SoundInstance song(MusicManager music) {
        return music.currentMusic;
    }

    public static float musicVolume(MusicManager music) {
        return music.currentGain;
    }

    public static int nextSong(MusicManager music) {
        return music.nextSongDelay;
    }

    public static boolean songShown(MusicManager music) {
        return music.toastShown;
    }

    public static void setMusic(MusicManager music, @Nullable SoundInstance song, float volume, int nextSong, boolean shown) {
        music.currentMusic = song;
        music.currentGain = volume;
        // While a song plays there's no next one yet. If it couldn't be brought back, the game would wait forever.
        music.nextSongDelay = song == null && nextSong == Integer.MAX_VALUE ? 100 : nextSong;
        music.toastShown = shown;
    }

    public static Map<BlockPos, SoundInstance> jukeboxSongs(ClientLevel world) {
        return world.levelEventHandler.playingJukeboxSongs;
    }

    /** So taking the disc out stops it, and parrots nearby go on dancing. */
    public static void jukeboxPlays(ClientLevel world, BlockPos pos, SoundInstance song) {
        world.levelEventHandler.playingJukeboxSongs.put(pos, song);
        world.levelEventHandler.notifyNearbyEntities(world, pos, true);
    }

    public static void setUnderwater(LocalPlayer player, boolean underwater) {
        player.wasUnderwater = underwater;
    }

    public static @Nullable BiomeAmbientSoundsHandler biomeSounds(LocalPlayer player) {
        for (Object o : player.ambientSoundHandlers) if (o instanceof BiomeAmbientSoundsHandler b) return b;
        return null;
    }

    public static Map<Holder<SoundEvent>, BiomeAmbientSoundsHandler.LoopSoundInstance> biomeLoops(BiomeAmbientSoundsHandler b) {
        return b.loopSounds;
    }

    public static void setMood(BiomeAmbientSoundsHandler b, float mood) {
        b.moodiness = mood;
    }

    // ---- the frame timer

    public static float dynamicDeltaTicks(DeltaTracker.Timer d) {
        return d.deltaTicks;
    }

    public static void setDynamicDeltaTicks(DeltaTracker.Timer d, float v) {
        d.deltaTicks = v;
    }

    public static float tickProgress(DeltaTracker.Timer d) {
        return d.deltaTickResidual;
    }

    public static void setTickProgress(DeltaTracker.Timer d, float v) {
        d.deltaTickResidual = v;
    }

    public static float fixedDeltaTicks(DeltaTracker.Timer d) {
        return d.realtimeDeltaTicks;
    }

    public static void setFixedDeltaTicks(DeltaTracker.Timer d, float v) {
        d.realtimeDeltaTicks = v;
    }

    public static float tickProgressBeforePause(DeltaTracker.Timer d) {
        return d.pausedDeltaTickResidual;
    }

    public static void setTickProgressBeforePause(DeltaTracker.Timer d, float v) {
        d.pausedDeltaTickResidual = v;
    }

    public static long lastTimeMillis(DeltaTracker.Timer d) {
        return d.lastMs;
    }

    public static void setLastTimeMillis(DeltaTracker.Timer d, long v) {
        d.lastMs = v;
    }

    public static long timeMillis(DeltaTracker.Timer d) {
        return d.lastUiMs;
    }

    public static void setTimeMillis(DeltaTracker.Timer d, long v) {
        d.lastUiMs = v;
    }

    public static boolean counterPaused(DeltaTracker.Timer d) {
        return d.paused;
    }

    public static void setCounterPaused(DeltaTracker.Timer d, boolean v) {
        d.paused = v;
    }

    // ---- real-clock timers on screen

    /** How many ticks the game has been open for, which the hunger bar's shake is made from. */
    public static int hudTicks(Gui hud) {
        return hud.tickCount;
    }

    public static void setHudTicks(Gui hud, int ticks) {
        hud.tickCount = ticks;
    }

    public static void shiftHud(Gui hud, long ms) {
        hud.lastHealthTime += ms;
        hud.spectatorGui.lastSelectionTime += ms;
        for (LerpingBossEvent bar : hud.bossOverlay.events.values()) bar.setTime += ms;
        for (Object entry : hud.subtitleOverlay.subtitles) {
            List<net.minecraft.client.gui.components.SubtitleOverlay.SoundPlayedAt> sounds =
                    ((net.minecraft.client.gui.components.SubtitleOverlay.Subtitle) entry).playedAt;
            for (int i = 0; i < sounds.size(); i++) {
                var s = sounds.get(i);
                sounds.set(i, new net.minecraft.client.gui.components.SubtitleOverlay.SoundPlayedAt(s.location(), s.time() + ms));
            }
        }
    }

    public static void shiftChat(ChatListener chat, long ms) {
        if (chat.previousMessageTime != 0) chat.previousMessageTime += ms;
    }

    public static void shiftToasts(ToastManager toasts, long ms) {
        for (ToastManager.ToastInstance<?> e : toasts.visibleToasts) shift(e, ms);
        // The name of the song that's playing.
        if (toasts.nowPlayingToast != null) shift(toasts.nowPlayingToast, ms);
    }

    private static void shift(ToastManager.ToastInstance<?> e, long ms) {
        if (e.animationStartTime != -1L) e.animationStartTime += ms;
        if (e.becameFullyVisibleAt != -1L) e.becameFullyVisibleAt += ms;
    }

    /** The frame rate F3 shows, and what the next one is counted with. */
    static long[] counted(Minecraft c) {
        return new long[]{Minecraft.fps, c.frames, c.lastTime, c.lastNanoTime};
    }

    static void setCounted(Minecraft c, long[] then) {
        Minecraft.fps = (int) then[0];
        c.frames = (int) then[1];
        c.lastTime = then[2];
        c.lastNanoTime = then[3];
    }

    public static void shiftCounted(Minecraft c, long ms) {
        c.lastTime += ms;
        c.lastNanoTime += ms * 1_000_000;
    }

    static boolean[] charts(Minecraft c) {
        DebugScreenOverlay hud = c.getDebugOverlay();
        return new boolean[]{hud.renderProfilerChart, hud.renderFpsCharts, hud.renderNetworkCharts};
    }

    static void setCharts(Minecraft c, boolean[] then) {
        DebugScreenOverlay hud = c.getDebugOverlay();
        hud.renderProfilerChart = then[0];
        hud.renderFpsCharts = then[1];
        hud.renderNetworkCharts = then[2];
    }

    static List<Object> chartLogs(Minecraft c) {
        DebugScreenOverlay hud = c.getDebugOverlay();
        if (!hud.renderFpsCharts && !hud.renderNetworkCharts) return List.of();
        return List.of(hud.frameTimeLogger, hud.tickTimeLogger, hud.pingLogger, hud.bandwidthLogger);
    }

    private Access() {
    }
}
