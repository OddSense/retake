package com.studiobing.retake.state;

import com.studiobing.retake.CinematicCursor;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.block.entity.LidOpenable;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.client.gui.hud.DebugHud;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import net.minecraft.client.gui.screen.ingame.BookEditScreen;
import net.minecraft.client.gui.screen.ingame.BookScreen;
import net.minecraft.client.gui.screen.ingame.BookSigningScreen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.message.MessageHandler;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.option.StickyKeyBinding;
import net.minecraft.client.render.ChunkRenderingDataPreparer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.chunk.ChunkBuilder;
import net.minecraft.client.render.fog.FogRenderer;
import net.minecraft.client.sound.AbstractSoundInstance;
import net.minecraft.client.sound.BiomeEffectSoundPlayer;
import net.minecraft.client.sound.Channel.SourceManager;
import net.minecraft.client.sound.MusicTracker;
import net.minecraft.client.sound.Sound;
import net.minecraft.client.sound.SoundExecutor;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.client.sound.Source;
import net.minecraft.client.sound.TickableSoundInstance;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.client.texture.SpriteContents;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.Window;
import net.minecraft.client.world.ClientChunkManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.ItemGroup;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.chunk.WorldChunk;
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
    public static Set<Object> seenSkips(ClientWorld cw) {
        Set<Object> skip = worldSkips(cw);
        skip.add(cw.entityList);
        skip.add(cw.entityManager);
        skip.add(cw.players);
        skip.add(cw.enderDragonParts);
        skip.add(cw.colorCache);
        skip.remove(null);
        return skip;
    }


    // ================================================================ server

    public static int serverTicks(MinecraftServer server) {
        return server.ticks;
    }

    public static Set<Object> networkSkips(ClientPlayNetworkHandler handler) {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }


    // ================================================================ your game

    public static void setPaused(MinecraftClient client, boolean paused) {
        client.paused = paused;
    }

    public static int itemUseCooldown(MinecraftClient c) {
        return c.itemUseCooldown;
    }

    public static void setItemUseCooldown(MinecraftClient c, int v) {
        c.itemUseCooldown = v;
    }

    public static int attackCooldown(MinecraftClient c) {
        return c.attackCooldown;
    }

    public static void setAttackCooldown(MinecraftClient c, int v) {
        c.attackCooldown = v;
    }

    public static int trackingTick(MinecraftClient c) {
        return c.trackingTick;
    }

    public static void setTrackingTick(MinecraftClient c, int v) {
        c.trackingTick = v;
    }

    public static long uptimeInTicks(MinecraftClient c) {
        return c.uptimeInTicks;
    }

    public static void setUptimeInTicks(MinecraftClient c, long v) {
        c.uptimeInTicks = v;
    }

    /** Whether the key is physically down, even while the game is held and every key reads as up. */
    public static boolean reallyPressed(KeyBinding key) {
        return key.pressed;
    }

    private static final Set<InputUtil.Key> BUTTONS = new HashSet<>();

    /** The game only says for some of the mouse's buttons whether they're down. */
    public static void button(InputUtil.Key button, boolean down) {
        if (down) BUTTONS.add(button);
        else BUTTONS.remove(button);
    }

    /** Keys pressed while a screen was open aren't counted as held. This catches one up with the keyboard and the mouse. */
    public static void catchUp(MinecraftClient client, KeyBinding key) {
        if (key.boundKey.getCategory() == InputUtil.Type.KEYSYM) {
            key.pressed = InputUtil.isKeyPressed(client.getWindow(), key.boundKey.getCode());
        } else if (key.boundKey.getCategory() == InputUtil.Type.MOUSE) {
            key.pressed = BUTTONS.contains(key.boundKey);
        }
    }

    // ---- placing blocks

    public static boolean boundTo(KeyBinding key, InputUtil.Key button) {
        return key.boundKey.equals(button);
    }

    /** How often a key was pressed since the last tick. */
    public static int presses(KeyBinding key) {
        return key.timesPressed;
    }

    public static void forgetPresses(KeyBinding key) {
        key.timesPressed = 0;
    }

    /** Looks up what's in the crosshair again, for the picture that's on screen. */
    public static void aim(MinecraftClient client) {
        client.gameRenderer.updateCrosshairTarget(client.getRenderTickCounter().getTickProgress(true));
    }

    /** What the game does for a right-click, for what's in the crosshair. */
    public static void use(MinecraftClient client) {
        client.doItemUse();
    }

    /**
     * Tells the world where you look, which it only hears once a tick otherwise. Stairs and the like go by that, and
     * would turn around after a moment.
     */
    public static void tellView(ClientPlayerEntity player) {
        float yaw = player.getYaw(), pitch = player.getPitch();
        if (yaw == player.lastYawClient && pitch == player.lastPitchClient) return;
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(yaw, pitch, player.isOnGround(), player.horizontalCollision));
        player.lastYawClient = yaw;
        player.lastPitchClient = pitch;
    }

    // ---- screens and the cursor

    public static ItemGroup openTab() {
        return CreativeInventoryScreen.selectedTab;
    }

    public static void setOpenTab(ItemGroup tab) {
        CreativeInventoryScreen.selectedTab = tab;
    }

    public static List<String> signLines(AbstractSignEditScreen sign) {
        return List.of(sign.messages);
    }

    public static int signRow(AbstractSignEditScreen sign) {
        return sign.currentRow;
    }

    public static boolean signFront(AbstractSignEditScreen sign) {
        return sign.front;
    }

    public static void writeSign(AbstractSignEditScreen sign, List<String> lines, int row) {
        for (int i = 0; i < Math.min(lines.size(), sign.messages.length); i++) {
            sign.currentRow = i;
            sign.setCurrentRowMessage(lines.get(i));
        }
        sign.currentRow = row & 3;
        sign.selectionManager.putCursorAtEnd();
    }

    public static List<String> bookPages(BookEditScreen book) {
        return List.copyOf(book.pages);
    }

    public static List<String> bookPages(BookSigningScreen book) {
        return List.copyOf(book.pages);
    }

    public static int openPage(BookEditScreen book) {
        return book.currentPage;
    }

    public static void writeBook(BookEditScreen book, List<String> pages, int page) {
        book.pages.clear();
        book.pages.addAll(pages);
        book.currentPage = Math.clamp(page, 0, pages.size() - 1);
        book.updatePage();
        book.updatePreviousPageButtonVisibility();
    }

    public static @Nullable String creativeTab() {
        return String.valueOf(Registries.ITEM_GROUP.getId(CreativeInventoryScreen.selectedTab));
    }

    public static void setCreativeTab(@Nullable Identifier id) {
        ItemGroup tab = id == null ? null : Registries.ITEM_GROUP.get(id);
        if (tab != null) CreativeInventoryScreen.selectedTab = tab;
    }

    public static float creativeScroll(CreativeInventoryScreen screen) {
        return screen.scrollPosition;
    }

    public static String creativeSearch(CreativeInventoryScreen screen) {
        return screen.searchBox == null ? "" : screen.searchBox.getText();
    }

    public static void setCreative(CreativeInventoryScreen screen, @Nullable String search, float scroll) {
        if (search != null && !search.isEmpty() && CreativeInventoryScreen.selectedTab.getType() == ItemGroup.Type.SEARCH) {
            screen.searchBox.setText(search);
            screen.search();
        }
        screen.scrollPosition = scroll;
        screen.getScreenHandler().scrollItems(scroll);
    }

    public static int bookPage(BookScreen screen) {
        return screen.pageIndex;
    }

    public static String chatText(ChatScreen screen) {
        return screen.chatField.getText();
    }

    /** Opens a chest's lid all the way at once, and its other half's. */
    public static void raiseLid(ClientWorld world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        raise(world, pos);
        if (state.getBlock() instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            raise(world, pos.offset(ChestBlock.getFacing(state)));
        }
    }

    private static void raise(ClientWorld world, BlockPos pos) {
        BlockEntity be = world.getBlockEntity(pos);
        if (be instanceof LidOpenable || be instanceof ShulkerBoxBlockEntity) raise(world, pos, be);
    }

    @SuppressWarnings("unchecked")
    private static <T extends BlockEntity> void raise(ClientWorld world, BlockPos pos, T be) {
        BlockState state = world.getBlockState(pos);
        BlockEntityTicker<T> ticker = state.getBlockEntityTicker(world, (BlockEntityType<T>) be.getType());
        if (ticker == null) return;
        be.onSyncedBlockEvent(1, 1);
        for (int i = 0; i < 20; i++) ticker.tick(world, pos, state, be);
    }

    public static void setCursor(MinecraftClient client, double x, double y) {
        client.mouse.x = x;
        client.mouse.y = y;
    }

    /**
     * Leaves out how far the mouse moved in the last {@code millis}, while the picture stood still. Otherwise all of it
     * would arrive with the next frame, and your view would leap.
     */
    public static void leaveOutMouse(MinecraftClient client, long millis) {
        Mouse mouse = client.mouse;
        double x = mouse.cursorDeltaX, y = mouse.cursorDeltaY;
        askForInput(client);
        mouse.cursorDeltaX = x;
        mouse.cursorDeltaY = y;
        mouse.lastTickTime += millis / 1000.0;
    }

    /** What the game does between two frames anyway: hands out every key press and mouse movement since the last time. */
    private static void askForInput(MinecraftClient client) {
        org.lwjgl.glfw.GLFW.glfwPollEvents();
    }

    public static double cursorX(Mouse mouse) {
        return mouse.x;
    }

    public static double cursorY(Mouse mouse) {
        return mouse.y;
    }

    public static void moveCursor(MinecraftClient client, double x, double y) {
        CinematicCursor.startOver(client);
        setCursor(client, x, y);
        client.mouse.setResolutionChanged(); // or the jump would count as you moving the mouse
        InputUtil.setCursorParameters(client.getWindow(), GLFW.GLFW_CURSOR_NORMAL, x, y);
    }

    /** Hides or shows the cursor without the game knowing. */
    public static void showCursor(MinecraftClient client, boolean show) {
        GLFW.glfwSetInputMode(client.getWindow().getHandle(), GLFW.GLFW_CURSOR, show ? GLFW.GLFW_CURSOR_NORMAL : GLFW.GLFW_CURSOR_DISABLED);
    }

    /** The game's own cursor goes to {@code x, y}, as if the mouse had moved it there. */
    public static void glideCursor(Mouse mouse, double x, double y) {
        mouse.cursorDeltaX += x - mouse.x;
        mouse.cursorDeltaY += y - mouse.y;
        mouse.x = x;
        mouse.y = y;
    }

    /** When the game last looked at how far the mouse went, in seconds. */
    public static double lastMouseTime(Mouse mouse) {
        return mouse.lastTickTime;
    }

    /** Hides the system's cursor, but the mouse still goes where that would be. */
    public static void hidePointer(MinecraftClient client) {
        GLFW.glfwSetInputMode(client.getWindow().getHandle(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_HIDDEN);
    }

    public static void showPointer(MinecraftClient client) {
        long window = client.getWindow().getHandle();
        if (GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_HIDDEN) {
            GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        }
    }

    public static boolean pointerInWindow(MinecraftClient client) {
        return GLFW.glfwGetWindowAttrib(client.getWindow().getHandle(), GLFW.GLFW_HOVERED) == GLFW.GLFW_TRUE;
    }

    /** The name of the shape the cursor has, like "pointing_hand" over a button. */
    public static String pointerShape(MinecraftClient client) {
        return client.getWindow().cursor.toString();
    }

    /** How many pixels there are to one of what the mouse is measured in. On a Mac that's often two, elsewhere always one. */
    public static double pixelsPerPoint(MinecraftClient client) {
        Window window = client.getWindow();
        return window.getFramebufferWidth() / (double) Math.max(1, window.getWidth());
    }

    /** How much bigger the system draws its cursor than on a plain old screen. */
    public static double pointerScale(MinecraftClient client) {
        if (Util.getOperatingSystem() == Util.OperatingSystem.OSX) return pixelsPerPoint(client);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer x = stack.floats(1), y = stack.floats(1);
            GLFW.glfwGetWindowContentScale(client.getWindow().getHandle(), x, y);
            return x.get(0);
        }
    }

    public static float loadProgress(LevelLoadingScreen screen) {
        return screen.chunkLoadProgress.getLoadProgress();
    }

    /** Everything that makes the distance hazy. Only the one for the open air remembers something, which is how much it rains. */
    public static List<?> haze() {
        return FogRenderer.FOG_MODIFIERS;
    }

    /** Counts a key or a mouse button as just pressed, except for the ones in {@code not}. */
    public static void press(InputUtil.Key button, KeyBinding[] not) {
        for (KeyBinding key : KeyBinding.KEYS_BY_ID.values()) {
            if (key.boundKey.equals(button) && !List.of(not).contains(key)) key.timesPressed++;
        }
    }

    /** What else is on the same key wasn't pressed, except for the ones in {@code not}. */
    public static void forgetOthers(KeyBinding pressed, KeyBinding[] not) {
        for (KeyBinding key : KeyBinding.KEYS_BY_ID.values()) {
            if (key.boundKey.equals(pressed.boundKey) && !List.of(not).contains(key)) key.timesPressed = 0;
        }
    }

    public static void clearKeyPresses() {
        for (KeyBinding k : KeyBinding.KEYS_BY_ID.values()) k.timesPressed = 0;
    }

    // ---- the chunk map: a ring of chunk slots around the player

    public static Object chunkMap(ClientChunkManager manager) {
        return manager.chunks;
    }

    public static LongSet chunksOnScreen(ClientWorld world) {
        LongSet out = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        AtomicReferenceArray<WorldChunk> chunks = world.getChunkManager().chunks.chunks;
        for (int i = 0; i < chunks.length(); i++) {
            WorldChunk chunk = chunks.get(i);
            if (chunk != null) out.add(chunk.getPos().toLong());
        }
        return out;
    }

    private static ClientChunkManager.ClientChunkMap map(Object m) {
        return (ClientChunkManager.ClientChunkMap) m;
    }

    public static AtomicReferenceArray<WorldChunk> mapChunks(Object m) {
        return map(m).chunks;
    }

    public static int mapCenterX(Object m) {
        return map(m).centerChunkX;
    }

    public static int mapCenterZ(Object m) {
        return map(m).centerChunkZ;
    }

    public static boolean mapInRadius(Object m, int x, int z) {
        return map(m).isInRadius(x, z);
    }

    public static int mapIndex(Object m, int x, int z) {
        return map(m).getIndex(x, z);
    }

    public static void mapSet(Object m, int index, WorldChunk chunk) {
        map(m).set(index, chunk);
    }

    public static void mapUnload(Object m, int index, WorldChunk chunk) {
        map(m).unloadChunk(index, chunk);
    }

    // ---- drawing

    public static Object overlay(GameRenderer renderer) {
        return renderer.overlayRenderer;
    }

    public static Object[] worldRendererDeep(WorldRenderer r) {
        return new Object[]{r.blockBreakingInfos, r.blockBreakingProgressions, r.weatherRendering};
    }

    public static Object lightmapRandom(LightmapTextureManager lightmap) {
        return lightmap.field_64675;
    }

    public static Object[] mouseSmoothers(Mouse mouse) {
        return new Object[]{mouse.cursorXSmoother, mouse.cursorYSmoother};
    }

    public static List<Object> animators(TextureManager textures) {
        List<Object> out = new ArrayList<>();
        for (Object listener : textures.tickListeners) {
            if (listener instanceof SpriteAtlasTexture atlas) out.addAll(atlas.animators);
        }
        return out;
    }

    /** Which pictures it goes through, and for how long. All that go through the same ones do it together. */
    private static String rhythm(Object listener, SpriteContents.Animator a) {
        int all = 1;
        for (SpriteContents.AnimationFrame frame : a.animation.frames) all = 31 * (31 * all + frame.index()) + frame.time();
        return ((SpriteAtlasTexture) listener).getId() + " " + a.animation.frames.size() + " " + Integer.toHexString(all);
    }

    static void notePictures(TextureManager textures, Map<String, int[]> notes) {
        for (Object listener : textures.tickListeners) {
            if (listener instanceof SpriteAtlasTexture atlas) for (SpriteContents.Animator a : atlas.animators) notes.put(rhythm(atlas, a), new int[]{a.frame, a.elapsedTimeInFrame});
        }
    }

    static void showPictures(TextureManager textures, Map<String, int[]> notes) {
        for (Object listener : textures.tickListeners) {
            if (!(listener instanceof SpriteAtlasTexture atlas)) continue;
            for (SpriteContents.Animator a : atlas.animators) {
                int[] then = notes.get(rhythm(atlas, a));
                if (then == null || then.length != 2 || then[0] < 0 || then[0] >= a.animation.frames.size()) continue;
                a.frame = then[0];
                a.elapsedTimeInFrame = then[1];
            }
        }
        reuploadAnimations(textures);
    }

    /** Sends every animated texture's current frame to the graphics card, so the frozen frame shows the saved ones. */
    public static void reuploadAnimations(TextureManager textures) {
        for (Object listener : textures.tickListeners) {
            if (!(listener instanceof SpriteAtlasTexture atlas) || atlas.animators.isEmpty()) continue;
            List<Boolean> before = new ArrayList<>();
            for (SpriteContents.Animator a : atlas.animators) {
                before.add(a.changedFrame);
                a.changedFrame = true;
            }
            atlas.uploadAnimations();
            for (int i = 0; i < atlas.animators.size(); i++) atlas.animators.get(i).changedFrame = before.get(i);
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

    public static List<ChunkBuilder.BuiltChunk> builtChunks(WorldRenderer r) {
        if (r.chunks == null || r.chunks.chunks == null) return List.of();
        return java.util.Arrays.asList(r.chunks.chunks);
    }

    public static long fadeStart(ChunkBuilder.BuiltChunk built) {
        return built.field_64231;
    }

    public static void setFadeStart(ChunkBuilder.BuiltChunk built, long t) {
        built.field_64231 = t;
    }

    /** Which chunks are drawn only gets worked out again when the camera moved, and as far as the renderer knows it didn't. */
    public static void forgetCamera(WorldRenderer r) {
        r.cameraChunkX = r.cameraChunkY = r.cameraChunkZ = Integer.MIN_VALUE;
        r.lastCameraX = r.lastCameraY = r.lastCameraZ = r.lastCameraPitch = r.lastCameraYaw = Double.MIN_VALUE;
        r.lastTranslucencySortCameraPos = null;
        r.chunkRenderingDataPreparer.scheduleTerrainUpdate();
    }

    /** Where the camera was when the renderer last looked. */
    static ChunkSectionPos cameraSection(WorldRenderer r) {
        return ChunkSectionPos.from(r.cameraChunkX, r.cameraChunkY, r.cameraChunkZ);
    }

    /** Shows another world, the way the game does it when you go through a portal. */
    public static void showWorld(MinecraftClient client, ClientWorld world) {
        client.getNetworkHandler().world = world;
        client.joinWorld(world);
    }

    /** Sodium decides about all of that by itself. */
    private static final boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");

    public static boolean terrainReady(WorldRenderer r) {
        if (!r.isTerrainRenderComplete()) return false;
        // Which chunks can be seen is worked out on another thread.
        ChunkRenderingDataPreparer seen = r.chunkRenderingDataPreparer;
        return SODIUM || !seen.terrainUpdateScheduled && (seen.terrainUpdateFuture == null || seen.terrainUpdateFuture.isDone()) && !seen.needsUpdate.get();
    }

    /** The light as it's drawn is only worked out once a tick, and there won't be one before the saved frame is shown. */
    static void lightAgain(LightmapTextureManager light) {
        light.dirty = true;
    }

    /** The search in the recipe book goes through a list of its own, and only finds what's the very same thing in both. */
    static void searchRecipesAgain(MinecraftClient client) {
        client.getNetworkHandler().getSearchManager().addRecipeOutputReloader(client.player.getRecipeBook(), client.world);
    }

    // ---- keys that are set to toggle

    private static final int ON = 1, ON_LATER = 2;

    private static KeyBinding[] mayToggle(GameOptions options) {
        return new KeyBinding[]{options.sneakKey, options.sprintKey, options.useKey, options.attackKey};
    }

    /** Which of them are on, or come on again once the screen closes. Negative for one that has to be held. */
    static int[] toggles(GameOptions options) {
        return Arrays.stream(mayToggle(options)).mapToInt(key -> key instanceof StickyKeyBinding sticky && sticky.toggleGetter.getAsBoolean()
                ? (sticky.pressed ? ON : 0) | (sticky.resetOnScreenClose ? ON_LATER : 0) : -1).toArray();
    }

    /** Never touches a key that has to be held. */
    static void setToggles(GameOptions options, int[] then) {
        KeyBinding[] keys = mayToggle(options);
        for (int i = 0; i < keys.length && i < then.length; i++) {
            if (then[i] < 0 || !(keys[i] instanceof StickyKeyBinding sticky) || !sticky.toggleGetter.getAsBoolean()) continue;
            sticky.pressed = (then[i] & ON) != 0;
            sticky.resetOnScreenClose = (then[i] & ON_LATER) != 0;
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

    public static SoundSystem soundSystem(SoundManager manager) {
        return manager.soundSystem;
    }

    public static boolean started(SoundSystem system) {
        return system.started;
    }

    public static Map<SoundInstance, SourceManager> sources(SoundSystem system) {
        return system.sources;
    }

    public static net.minecraft.client.sound.Channel channel(SoundSystem system) {
        return system.channel;
    }

    public static SoundExecutor soundExecutor(SoundSystem system) {
        return system.taskQueue;
    }

    public static Source source(SourceManager manager) {
        return manager.source;
    }

    public static Object[] soundCollections(SoundSystem s) {
        return new Object[]{s.tickingSounds, s.soundStartTicks, s.soundEndTicks, s.soundsToPlayNextTick, s.sounds, s.volumes};
    }

    /** What's faded out right now, by kind of sound. Everything else is at full volume. */
    public static Object2FloatMap<SoundCategory> volumes(SoundSystem s) {
        return s.volumes;
    }

    public static Map<SoundInstance, Integer> soundEnds(SoundSystem s) {
        return s.soundEndTicks;
    }

    /** Sounds that are still to come, and in which tick. */
    public static Map<SoundInstance, Integer> soundsLater(SoundSystem s) {
        return s.soundStartTicks;
    }

    public static List<TickableSoundInstance> soundsNextTick(SoundSystem s) {
        return s.soundsToPlayNextTick;
    }

    public static int soundTicks(SoundSystem s) {
        return s.ticks;
    }

    public static void setSound(AbstractSoundInstance instance, Sound sound) {
        instance.sound = sound;
    }

    public static @Nullable SoundInstance song(MusicTracker music) {
        return music.current;
    }

    public static float musicVolume(MusicTracker music) {
        return music.volume;
    }

    public static int nextSong(MusicTracker music) {
        return music.timeUntilNextSong;
    }

    public static boolean songShown(MusicTracker music) {
        return music.shownToast;
    }

    public static void setMusic(MusicTracker music, @Nullable SoundInstance song, float volume, int nextSong, boolean shown) {
        music.current = song;
        music.volume = volume;
        // While a song plays there's no next one yet. If it couldn't be brought back, the game would wait forever.
        music.timeUntilNextSong = song == null && nextSong == Integer.MAX_VALUE ? 100 : nextSong;
        music.shownToast = shown;
    }

    public static Map<BlockPos, SoundInstance> jukeboxSongs(ClientWorld world) {
        return world.worldEventHandler.playingSongs;
    }

    /** So taking the disc out stops it, and parrots nearby go on dancing. */
    public static void jukeboxPlays(ClientWorld world, BlockPos pos, SoundInstance song) {
        world.worldEventHandler.playingSongs.put(pos, song);
        world.worldEventHandler.updateEntitiesForSong(world, pos, true);
    }

    public static void setUnderwater(ClientPlayerEntity player, boolean underwater) {
        player.isSubmergedInWater = underwater;
    }

    public static @Nullable BiomeEffectSoundPlayer biomeSounds(ClientPlayerEntity player) {
        for (Object o : player.tickables) if (o instanceof BiomeEffectSoundPlayer b) return b;
        return null;
    }

    public static Map<RegistryEntry<SoundEvent>, BiomeEffectSoundPlayer.MusicLoop> biomeLoops(BiomeEffectSoundPlayer b) {
        return b.soundLoops;
    }

    public static void setMood(BiomeEffectSoundPlayer b, float mood) {
        b.moodPercentage = mood;
    }

    // ---- the frame timer

    public static float dynamicDeltaTicks(RenderTickCounter.Dynamic d) {
        return d.dynamicDeltaTicks;
    }

    public static void setDynamicDeltaTicks(RenderTickCounter.Dynamic d, float v) {
        d.dynamicDeltaTicks = v;
    }

    public static float tickProgress(RenderTickCounter.Dynamic d) {
        return d.tickProgress;
    }

    public static void setTickProgress(RenderTickCounter.Dynamic d, float v) {
        d.tickProgress = v;
    }

    public static float fixedDeltaTicks(RenderTickCounter.Dynamic d) {
        return d.fixedDeltaTicks;
    }

    public static void setFixedDeltaTicks(RenderTickCounter.Dynamic d, float v) {
        d.fixedDeltaTicks = v;
    }

    public static float tickProgressBeforePause(RenderTickCounter.Dynamic d) {
        return d.tickProgressBeforePause;
    }

    public static void setTickProgressBeforePause(RenderTickCounter.Dynamic d, float v) {
        d.tickProgressBeforePause = v;
    }

    public static long lastTimeMillis(RenderTickCounter.Dynamic d) {
        return d.lastTimeMillis;
    }

    public static void setLastTimeMillis(RenderTickCounter.Dynamic d, long v) {
        d.lastTimeMillis = v;
    }

    public static long timeMillis(RenderTickCounter.Dynamic d) {
        return d.timeMillis;
    }

    public static void setTimeMillis(RenderTickCounter.Dynamic d, long v) {
        d.timeMillis = v;
    }

    public static boolean counterPaused(RenderTickCounter.Dynamic d) {
        return d.paused;
    }

    public static void setCounterPaused(RenderTickCounter.Dynamic d, boolean v) {
        d.paused = v;
    }

    // ---- real-clock timers on screen

    /** How many ticks the game has been open for, which the hunger bar's shake is made from. */
    public static int hudTicks(InGameHud hud) {
        return hud.ticks;
    }

    public static void setHudTicks(InGameHud hud, int ticks) {
        hud.ticks = ticks;
    }

    public static void shiftHud(InGameHud hud, long ms) {
        hud.lastHealthCheckTime += ms;
        hud.spectatorHud.lastInteractionTime += ms;
        for (ClientBossBar bar : hud.bossBarHud.bossBars.values()) bar.timeHealthSet += ms;
        for (Object entry : hud.subtitlesHud.entries) {
            List<net.minecraft.client.gui.hud.SubtitlesHud.SoundEntry> sounds =
                    ((net.minecraft.client.gui.hud.SubtitlesHud.SubtitleEntry) entry).sounds;
            for (int i = 0; i < sounds.size(); i++) {
                var s = sounds.get(i);
                sounds.set(i, new net.minecraft.client.gui.hud.SubtitlesHud.SoundEntry(s.location(), s.time() + ms));
            }
        }
    }

    public static void shiftChat(MessageHandler chat, long ms) {
        if (chat.lastProcessTime != 0) chat.lastProcessTime += ms;
    }

    public static void shiftToasts(ToastManager toasts, long ms) {
        for (ToastManager.Entry<?> e : toasts.visibleEntries) shift(e, ms);
        // The name of the song that's playing.
        if (toasts.nowPlayingToast != null) shift(toasts.nowPlayingToast, ms);
    }

    private static void shift(ToastManager.Entry<?> e, long ms) {
        if (e.startTime != -1L) e.startTime += ms;
        if (e.fullyVisibleTime != -1L) e.fullyVisibleTime += ms;
    }

    /** The frame rate F3 shows, and what the next one is counted with. */
    static long[] counted(MinecraftClient c) {
        return new long[]{MinecraftClient.currentFps, c.fpsCounter, c.nextDebugInfoUpdateTime, c.lastMetricsSampleTime};
    }

    static void setCounted(MinecraftClient c, long[] then) {
        MinecraftClient.currentFps = (int) then[0];
        c.fpsCounter = (int) then[1];
        c.nextDebugInfoUpdateTime = then[2];
        c.lastMetricsSampleTime = then[3];
    }

    public static void shiftCounted(MinecraftClient c, long ms) {
        c.nextDebugInfoUpdateTime += ms;
        c.lastMetricsSampleTime += ms * 1_000_000;
    }

    static boolean[] charts(MinecraftClient c) {
        DebugHud hud = c.getDebugHud();
        return new boolean[]{hud.renderingChartVisible, hud.renderingAndTickChartsVisible, hud.packetSizeAndPingChartsVisible};
    }

    static void setCharts(MinecraftClient c, boolean[] then) {
        DebugHud hud = c.getDebugHud();
        hud.renderingChartVisible = then[0];
        hud.renderingAndTickChartsVisible = then[1];
        hud.packetSizeAndPingChartsVisible = then[2];
    }

    static List<Object> chartLogs(MinecraftClient c) {
        DebugHud hud = c.getDebugHud();
        if (!hud.renderingAndTickChartsVisible && !hud.packetSizeAndPingChartsVisible) return List.of();
        return List.of(hud.frameNanosLog, hud.tickNanosLog, hud.pingLog, hud.packetSizeLog);
    }

    private Access() {
    }
}
