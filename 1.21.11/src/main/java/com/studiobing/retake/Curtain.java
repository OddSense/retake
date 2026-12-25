package com.studiobing.retake;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.SoundState;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.server.network.ChunkFilter;
import net.minecraft.util.Identifier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.MessageScreen;
import net.minecraft.client.gui.screen.ProgressScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * Covers the reload that a save from an earlier session needs. The save's picture fills the screen, with a progress
 * bar along the top, while the world is closed and opened again behind it. It goes away once everything in view is there.
 *
 * <p>The reopened world is held still until then, so it's seen from the saved moment on. Before the picture goes away,
 * the running game makes its own copy of that moment. From then on, rewinding to this save is seamless.
 */
public final class Curtain {
    private enum Stage {
        /** Not in use. */
        DOWN,
        /** The world is being closed and opened again. */
        RELOADING,
        /** You're in the world, and it's held still while its chunks arrive and are drawn. */
        DRAWING,
        /** The screen that was open at the save is being opened again. */
        REOPENING,
        /** The world runs again, and the game is copying it for the next rewind. */
        REMEMBERING
    }

    /** Chunks fade in when they first show up, so everything has to be quiet for longer than that. */
    private static final long QUIET_MILLIS = 800;
    private static final long MAX_DRAWING_MILLIS = 10_000;
    private static final long MAX_REMEMBERING_MILLIS = 3000;
    private static final long MAX_REOPENING_MILLIS = 1500;

    private static Stage stage = Stage.DOWN;
    private static @Nullable Save target;
    private static int number;
    private static boolean stays;
    /** The files are being swapped right now, inside of a frame. */
    private static boolean working;
    private static long start;
    private static long startNanos;
    private static long stageStart;
    private static long lastChange;
    private static int chunks;
    private static int chunksExpected;

    private static volatile boolean up;
    private static volatile boolean serverReopened;
    /** The screen opened again for the save, or null. */
    private static @Nullable Screen reopened;
    /** The reopened world's server is held still by us. Read and written on its own thread, except to look. */
    private static volatile boolean serverHeld;

    /** True while the picture covers the screen. */
    public static boolean up() {
        return up;
    }

    /** Whether your game's ticks wait for the picture to go away. */
    public static boolean holdsClient() {
        return stage == Stage.DRAWING || stage == Stage.REOPENING || stage == Stage.REMEMBERING;
    }

    /** The world already runs again behind the picture, for the last moment before it goes away. */
    public static boolean running() {
        return stage == Stage.REMEMBERING;
    }

    /** Whether hunger, effects and the like wait too. The game's own way to hold a world still leaves players out. */
    public static boolean holdsPlayers() {
        return serverHeld;
    }

    /** @param stay whether the saved frame stays until something is pressed */
    static void rewind(Save save, boolean stay) {
        if (stage != Stage.DOWN) return;
        stays = stay;
        MinecraftClient client = MinecraftClient.getInstance();
        start = stageStart = shownAt = Util.getMeasuringTimeMs();
        startNanos = Util.getMeasuringTimeNano();
        stage = Stage.RELOADING;
        number = -1;
        shown = 0;
        takePicture(client, save);
        Access.showCursor(client, false);
        SoundState.quiet();
        up = true;
        working = true;
        client.execute(() -> {
            try {
                if (StoredSaves.rewind(client, save)) number = save.number;
            } finally {
                working = false;
                stageStart = Util.getMeasuringTimeMs();
            }
        });
    }

    // ================================================================ what you see

    private static final Identifier PICTURE = Identifier.of(Retake.ID, "curtain");
    private static final int BAR_HEIGHT = 3;
    /** How much of the bar is done once the old world is closed, the new one is open, and its chunks are here. */
    private static final float CLOSED = 0.3F, OPENED = 0.6F, ARRIVED = 0.9F;
    /** Closing can't be measured, so the bar slows down toward its end. Usually takes one to three seconds. */
    private static final float CLOSING_MILLIS = 1500;
    private static final float GLIDE_MILLIS = 150;

    private static int pictureWidth, pictureHeight;
    private static float shown;
    private static long shownAt;

    /** The save's own picture is thrown away with the old world, so this one is a copy. */
    private static void takePicture(MinecraftClient client, Save save) {
        pictureWidth = 0;
        NativeImage from = save.thumbnail == null ? null : save.thumbnail.getImage();
        if (from == null) return;
        NativeImage image = new NativeImage(from.getWidth(), from.getHeight(), false);
        image.copyFrom(from);
        NativeImageBackedTexture texture = new NativeImageBackedTexture(() -> "Retake curtain", image);
        // It's stretched a lot, and hard pixels would show.
        texture.sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        client.getTextureManager().registerTexture(PICTURE, texture);
        pictureWidth = image.getWidth();
        pictureHeight = image.getHeight();
    }

    /** Drawn over everything else in the frame. */
    public static void draw(DrawContext context) {
        if (!up) return;
        MinecraftClient client = MinecraftClient.getInstance();
        int w = context.getScaledWindowWidth(), h = context.getScaledWindowHeight();
        context.createNewRootLayer();
        context.fill(0, 0, w, h, 0xFF000000);
        if (pictureWidth > 0) {
            // Fills the window even if it had another shape at the save.
            int rw = Math.min(pictureWidth, Math.round((float) pictureHeight * w / h));
            int rh = Math.min(pictureHeight, Math.round((float) pictureWidth * h / w));
            context.drawTexture(RenderPipelines.GUI_TEXTURED, PICTURE, 0, 0, (pictureWidth - rw) / 2F, (pictureHeight - rh) / 2F,
                    w, h, rw, rh, pictureWidth, pictureHeight);
        }
        long now = Util.getMeasuringTimeMs();
        float glide = 1 - (float) Math.exp(-(now - shownAt) / GLIDE_MILLIS);
        shownAt = now;
        shown += Math.max(0, progress(client, now) - shown) * glide;
        context.createNewRootLayer();
        context.fill(0, 0, w, BAR_HEIGHT, 0x60000000);
        // In real pixels, so it moves smoothly.
        float scale = client.getWindow().getScaleFactor();
        context.getMatrices().pushMatrix();
        context.getMatrices().scale(1 / scale, 1 / scale);
        context.fill(0, 0, Math.round(shown * w * scale), Math.round(BAR_HEIGHT * scale), 0xFFFFFFFF);
        context.getMatrices().popMatrix();
    }

    private static float progress(MinecraftClient client, long now) {
        if (stage == Stage.REOPENING || stage == Stage.REMEMBERING) return 1;
        if (stage == Stage.DRAWING) {
            float arrived = Math.min(1, (float) chunks / Math.max(1, chunksExpected));
            float quiet = Math.min(1, (float) (now - lastChange) / QUIET_MILLIS);
            return OPENED + (ARRIVED - OPENED) * arrived + (1 - ARRIVED) * arrived * quiet;
        }
        if (client.currentScreen instanceof LevelLoadingScreen loading) {
            return CLOSED + (OPENED - CLOSED) * Math.clamp(Access.loadProgress(loading), 0, 1);
        }
        return CLOSED * (1 - (float) Math.exp(-(now - start) / CLOSING_MILLIS));
    }

    private static int countChunks(MinecraftClient client) {
        int[] count = {0};
        ChunkFilter.cylindrical(client.player.getChunkPos(), client.options.getClampedViewDistance()).forEach(pos -> count[0]++);
        return count[0];
    }

    // ================================================================ each frame

    /** Start of every frame, also while no world is open. */
    static void onFrame(MinecraftClient client) {
        if (stage == Stage.DOWN || working) return;
        long now = Util.getMeasuringTimeMs();
        switch (stage) {
            case RELOADING -> {
                Screen screen = client.currentScreen;
                if (screen == null && client.world != null && client.player != null) {
                    enter(Stage.DRAWING, now);
                    lastChange = now;
                    chunks = 0;
                    chunksExpected = countChunks(client);
                } else if (screen != null && !(screen instanceof LevelLoadingScreen || screen instanceof MessageScreen || screen instanceof ProgressScreen)) {
                    // Something went wrong and the game is asking about it.
                    lift(client);
                }
            }
            case DRAWING -> {
                if (client.world == null || client.currentScreen != null) {
                    lift(client);
                    return;
                }
                int loaded = client.world.getChunkManager().getLoadedChunkCount();
                if (loaded != chunks || !Access.terrainReady(client.worldRenderer)) {
                    chunks = loaded;
                    lastChange = now;
                }
                if (now - lastChange < QUIET_MILLIS && now - stageStart < MAX_DRAWING_MILLIS) return;
                Access.settle(client);
                target = number < 0 ? null : Saves.all.stream().filter(s -> s.number == number).findFirst().orElse(null);
                reopened = null;
                OpenScreen open = target == null ? null : target.openScreen;
                IntegratedServer server = client.getServer();
                if (open == null || server == null) {
                    remember(client, now);
                    return;
                }
                enter(Stage.REOPENING, now);
                serverReopened = false;
                UUID you = client.player.getUuid();
                server.execute(() -> {
                    try {
                        ServerPlayerEntity player = server.getPlayerManager().getPlayer(you);
                        if (player != null) open.reopen(player);
                    } finally {
                        serverReopened = true;
                    }
                });
                open.reopen(client);
            }
            case REOPENING -> {
                OpenScreen open = target.openScreen;
                boolean there = serverReopened && (!open.isContainer() || client.currentScreen != null);
                if (!there && now - stageStart < MAX_REOPENING_MILLIS && client.world != null) return;
                reopened = client.currentScreen;
                if (reopened != null) {
                    open.settle(client);
                    Access.setCursor(client, open.cursorX * client.getWindow().getWidth(), open.cursorY * client.getWindow().getHeight());
                } else {
                    Retake.LOG.warn("Save {}: couldn't open its screen again ({})", number, open.kind);
                }
                remember(client, now);
            }
            case REMEMBERING -> {
                Save save = target;
                boolean done = save == null || save.complete() && SoundState.ready() || now - stageStart > MAX_REMEMBERING_MILLIS;
                if (!done && client.world != null && client.currentScreen == reopened) return;
                Retake.LOG.info("Save {} reopened after {} ms, {} chunks", number, now - start, chunks);
                lift(client);
                if (save != null) {
                    // Your game's ticks waited for the picture to go away, so its clock starts from the save now.
                    if (save.clock != null) GameClock.set(client, save.clock);
                    long lifted = Util.getMeasuringTimeNano();
                    TakeLog.rewound(save, startNanos, lifted, lifted, lifted);
                }
                if (reopened != null) Access.catchUp(client, Retake.rewindKey);
                // Picked from the menu, or still holding the key: look at the saved frame, like with any other rewind.
                if (save != null && save.complete() && client.currentScreen == reopened && (stays || Access.reallyPressed(Retake.rewindKey))) {
                    Timeline.requestRewind(save, stays);
                }
            }
            default -> {
            }
        }
    }

    /** Lets the world go on, and has the game copy it right away. */
    private static void remember(MinecraftClient client, long now) {
        if (target != null && target.sounds != null) target.sounds.play(client);
        enter(Stage.REMEMBERING, now);
        IntegratedServer server = client.getServer();
        Save save = target;
        if (server == null) return;
        server.execute(() -> {
            release(server);
            if (save != null) Timeline.remember(save);
        });
    }

    private static void enter(Stage next, long now) {
        stage = next;
        stageStart = now;
    }

    private static void lift(MinecraftClient client) {
        OpenScreen open = target == null ? null : target.openScreen;
        stage = Stage.DOWN;
        up = false;
        target = null;
        if (pictureWidth > 0) client.getTextureManager().destroyTexture(PICTURE);
        pictureWidth = 0;
        IntegratedServer server = client.getServer();
        if (server != null) server.execute(() -> release(server));
        SoundState.uncover(client);
        if (client.currentScreen != null) {
            client.mouse.unlockCursor();
            Access.showCursor(client, true);
            if (open != null && client.currentScreen == reopened) {
                client.getToastManager().clear();
                Access.moveCursor(client, open.cursorX * client.getWindow().getWidth(), open.cursorY * client.getWindow().getHeight());
            }
            return;
        }
        client.mouse.lockCursor();
        client.getToastManager().clear();
        // Only keys that are really down count, and presses from before don't.
        KeyBinding.updatePressedStates();
        Access.clearKeyPresses();
    }

    /** Server thread, before its first tick. */
    static void onServerStarted(MinecraftServer server) {
        serverHeld = up;
        if (serverHeld) server.getTickManager().setFrozen(true);
    }

    private static void release(MinecraftServer server) {
        if (!serverHeld) return;
        serverHeld = false;
        server.getTickManager().setFrozen(false);
        Access.startStopwatches(server);
    }

    private Curtain() {
    }
}
