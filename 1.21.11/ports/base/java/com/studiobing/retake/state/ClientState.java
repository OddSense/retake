package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import com.studiobing.retake.Save;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.copy.Together;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SpellParticle;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The half of a save that lives in your game: the world as your game draws it, every entity and particle in it, and
 * everything on screen that moves on its own (the HUD, toasts, the held item, animated textures, sounds).
 *
 * <p>Taken at the very start of a frame, so it matches the frame just shown. That frame is what stays on screen while
 * a rewind is frozen.
 */
public final class ClientState {
    final ClientLevel world;
    /** Only used while saving: what to copy, all done together at the end. */
    private List<Function<Copier.Capture, Copier.Node>> copies = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private final List<Object> targets = new ArrayList<>();
    private long luck;
    private @Nullable Screen screen;
    private ScreenParts parts = ScreenParts.NONE;
    private DebugLines debug;
    /** Which charts of F3 are up, and how far it is with counting frames. */
    private boolean[] charts;
    private long[] frames;
    /** Sneaking and the like, if those are set to toggle. */
    private int[] toggles;
    /** The tab the creative inventory shows, or opens with. The game keeps it outside of the screen. */
    private CreativeModeTab creativeTab;
    private TutorialSteps tutorial;
    private double cursorX, cursorY;
    /** Every captured object, with a name for the checker's report. */
    final List<Root> roots = new ArrayList<>();
    final Map<Object, Set<Object>> skips = new IdentityHashMap<>();
    /** Everything that was copied, for as long as {@link #takeCopies} hasn't asked for it. */
    private List<Copier.Node> copied = new ArrayList<>();
    private SoundState sound;
    private LocalPlayer player;
    private Entity cameraEntity;
    private Object crosshairTarget;
    private Entity targetedEntity;
    private int itemUseCooldown, attackCooldown, trackingTick;
    private long uptimeInTicks;
    private CameraType perspective;
    private boolean hudHidden, smoothCamera;
    /** Chunk section → when the renderer started fading it in (real clock), for the chunk fade-in animation. */
    final Long2LongOpenHashMap fadeStart = new Long2LongOpenHashMap();
    /** Real clock at the save, for shifting real-time timers. */
    public long savedMillis;

    record Root(String name, Copier.Node node, Object target) {
    }

    private ClientState(ClientLevel world) {
        this.world = world;
    }

    /** When the game starts. */
    public static void prepare() {
        Blocks.screen = new Blocks.Screen() {
            @Override
            public void drawAgain(int x, int y, int z) {
                Minecraft.getInstance().levelRenderer.setSectionDirty(x, y, z);
            }

            @Override
            public void mixColorsAgain(ChunkPos pos) {
                Minecraft.getInstance().level.onChunkLoaded(pos);
            }
        };
    }

    public static ClientState capture(Minecraft client, Save save, SoundState sound) {
        ClientLevel world = client.level;
        ClientState s = new ClientState(world);
        TIMING.start();
        WorldJournal wj = new WorldJournal(world, true);
        save.journals.put(world, wj);
        Journals.started();

        // Which chunk objects your game has, and every block entity in them.
        Object map = Access.chunkMap(world.getChunkSource());
        AtomicReferenceArray<LevelChunk> chunks = Access.mapChunks(map);
        List<LevelChunk> loaded = new ArrayList<>();
        for (int i = 0; i < chunks.length(); i++) {
            LevelChunk chunk = chunks.get(i);
            if (chunk == null) continue;
            wj.chunksAtSave.put(chunk.getPos().toLong(), chunk);
            loaded.add(chunk);
        }
        TIMING.lap("chunks");
        s.copied.addAll(Journals.copyBlockEntities(wj, loaded));
        TIMING.lap("block entities");
        wj.centerX = Access.mapCenterX(map);
        wj.centerZ = Access.mapCenterZ(map);

        List<Entity> entities = new ArrayList<>();
        for (Entity e : world.entitiesForRendering()) entities.add(e);
        Copier.Node[] nodes = Together.capture(entities, false);
        s.copied.addAll(List.of(nodes));
        for (int i = 0; i < nodes.length; i++) {
            Entity e = entities.get(i);
            wj.clientEntities.add(new WorldJournal.EntityRecord(e, e.getUUID(), nodes[i], null));
        }
        TIMING.lap(entities.size() + " entities");

        s.add("world", world, Access.seenSkips(world));
        s.add("interaction", client.gameMode);
        s.add("hud", client.gui);
        s.add("particles", client.particleEngine);
        s.add("toasts", client.getToastManager());
        s.add("tutorial", client.getTutorial());
        s.add("chat", client.getChatListener());
        s.add("music", client.getMusicManager());
        s.add("network", client.getConnection(), Access.networkSkips(client.getConnection()));
        s.add("camera", client.gameRenderer.getMainCamera());
        s.add("heldItem", client.gameRenderer.itemInHandRenderer);
        // Rain makes the distance hazy, which comes and goes slowly.
        for (Object haze : Access.haze()) s.add("haze", haze);
        s.shallow("gameRenderer", client.gameRenderer, Access.overlay(client.gameRenderer));
        s.shallow("worldRenderer", client.levelRenderer, Access.worldRendererDeep(client.levelRenderer));
        s.shallow("lightmap", client.gameRenderer.lightTexture(),
                Access.lightmapRandom(client.gameRenderer.lightTexture()));
        for (Object smoother : Access.mouseSmoothers(client.mouseHandler)) s.add("mouse", smoother);
        for (Object animator : Access.animators(client.getTextureManager())) s.shallow("texture", animator);
        for (Object needle : Access.needles()) s.add("needle", needle);
        s.add("messages", Carried.in(save.toClient));
        // What the charts of F3 show, if any of them is up.
        for (Object log : Access.chartLogs(client)) s.add("charts", log);
        // Potion swirls and enchanting table pages each have dice of their own.
        s.add("swirls", SpellParticle.RANDOM);
        s.add("pages", EnchantingTableBlockEntity.RANDOM);
        // The screen you had open, like a chest. Only its own values are copied; what's in the chest belongs to you.
        s.screen = client.screen;
        if (s.screen != null) {
            s.shallow("screen", s.screen);
            s.parts = ScreenParts.of(s.screen);
            for (Object part : s.parts.all) s.shallow("part of the screen", part);
            s.cursorX = Access.cursorX(client.mouseHandler);
            s.cursorY = Access.cursorY(client.mouseHandler);
        }
        s.copyAll();
        for (Root r : s.roots) s.copied.add(r.node);
        TIMING.lap("everything else, slowest " + slowest);
        s.sound = sound;
        sound.copy(client, new Copier.Capture(1024));
        TIMING.lap("sound");
        s.luck = Luck.client();

        s.player = client.player;
        s.cameraEntity = client.getCameraEntity();
        s.crosshairTarget = client.hitResult;
        s.targetedEntity = client.crosshairPickEntity;
        s.itemUseCooldown = Access.itemUseCooldown(client);
        s.attackCooldown = Access.attackCooldown(client);
        s.trackingTick = Access.trackingTick(client);
        s.uptimeInTicks = Access.uptimeInTicks(client);
        s.creativeTab = Access.openTab();
        s.tutorial = client.options.tutorialStep;
        s.perspective = client.options.getCameraType();
        s.hudHidden = client.options.hideGui;
        s.smoothCamera = client.options.smoothCamera;
        s.debug = DebugLines.now(client);
        s.frames = Access.counted(client);
        s.charts = Access.charts(client);
        s.toggles = Access.toggles(client.options);

        s.fadeStart.ensureCapacity(Access.builtChunks(client.levelRenderer).size());
        for (SectionRenderDispatcher.RenderSection built : Access.builtChunks(client.levelRenderer)) {
            s.fadeStart.put(built.getSectionNode(), Access.fadeStart(built));
        }
        TIMING.lap("fading chunks");
        return s;
    }

    /** Hands out every copy in here, once. */
    public List<Copier.Node> takeCopies() {
        List<Copier.Node> all = copied;
        copied = List.of();
        return all;
    }

    /** What the last save or rewind spent its time on. */
    public static final Timing TIMING = new Timing();

    private static int counted;

    /** Counts what was copied, for the log. A copy never changes, so this can take its time on another thread. */
    public static void countLater(ClientState s) {
        if (counted++ >= 3) return;
        Util.ioPool().execute(() -> {
            List<Copier.Node> all = new ArrayList<>();
            for (Root r : s.roots) all.add(r.node);
            Retake.LOG.info("Copied from your game: {}", Copier.count(all));
        });
    }

    /** The big things a save copies, for practice runs. */
    public static List<Consumer<Copier.Capture>> everything(Minecraft client) {
        List<Consumer<Copier.Capture>> out = new ArrayList<>();
        ClientLevel world = client.level;
        for (Entity e : world.entitiesForRendering()) out.add(c -> c.root(e));
        Set<Object> skip = Access.seenSkips(world);
        out.add(c -> c.root(world, skip));
        for (Object o : new Object[]{client.gameMode, client.gui, client.particleEngine,
                client.getToastManager(), client.getConnection(), client.gameRenderer.getMainCamera(),
                client.gameRenderer.itemInHandRenderer}) {
            if (o != null) out.add(c -> c.root(o));
        }
        return out;
    }

    private void add(String name, Object o) {
        later(name, o, c -> c.root(o));
    }

    private void add(String name, Object o, Set<Object> skip) {
        if (o == null) return;
        skips.put(o, skip);
        later(name, o, c -> c.root(o, skip));
    }

    private void shallow(String name, Object o, Object... deep) {
        later(name, o, c -> c.shallow(o, deep));
    }

    private void later(String name, Object o, Function<Copier.Capture, Copier.Node> copy) {
        if (o == null) return;
        names.add(name);
        targets.add(o);
        copies.add(copy);
    }

    private static String slowest = "";

    private void copyAll() {
        long[] took = new long[copies.size()];
        List<Function<Copier.Capture, Copier.Node>> timed = new ArrayList<>();
        for (int i = 0; i < took.length; i++) {
            int at = i;
            timed.add(c -> {
                long start = System.nanoTime();
                Copier.Node node = copies.get(at).apply(c);
                took[at] = System.nanoTime() - start;
                return node;
            });
        }
        Copier.Node[] nodes = Together.each(timed);
        int worst = 0;
        for (int i = 0; i < nodes.length; i++) {
            roots.add(new Root(names.get(i), nodes[i], targets.get(i)));
            if (took[i] > took[worst]) worst = i;
        }
        if (took.length > 0) slowest = names.get(worst) + " " + took[worst] / 1_000_000 + " ms";
        copies = List.of();
        names.clear();
        targets.clear();
    }

    // ================================================================ restore

    public @Nullable Screen screen() {
        return screen;
    }

    /** Shows the same screen object again instead of opening it anew, which would scroll it up and empty its text. */
    private void restoreScreen(Minecraft client) {
        if (client.screen != screen) {
            if (screen == null) {
                client.setScreen(null);
                return;
            }
            client.screen = screen;
        }
        if (screen == null) return;
        parts.putBack();
        int w = client.getWindow().getGuiScaledWidth(), h = client.getWindow().getGuiScaledHeight();
        if (screen.width != w || screen.height != h) screen.resize(w, h);
        KeyMapping.releaseAll();
        client.mouseHandler.releaseMouse();
        Access.moveCursor(client, cursorX, cursorY);
    }

    /** Whether your game is showing the world this save was made in, and not another dimension. */
    public boolean sameWorld(Minecraft client) {
        return client.level == world;
    }

    /**
     * Puts everything back. Render thread, game frozen, server already restored. Returns whether any part of the world
     * has to be drawn again.
     */
    public boolean restore(Minecraft client, Save save) {
        TIMING.start();
        WorldJournal wj = save.journals.get(world);
        Blocks.redraw = false;
        Journals.restoring = save;
        boolean crossing = !sameWorld(client);
        Object recipes = client.player == null ? null : client.player.getRecipeBook().getCollections();
        try {
            if (crossing) {
                // The world you left is still remembered by the save, chunks and all. Only its drawing has to start over.
                Access.showWorld(client, world);
                Blocks.redraw = true;
            }
            TIMING.lap("other dimension");
            Copier.Restore restore = new Copier.Restore();
            restoreChunks(client, wj);
            TIMING.lap("chunks");
            for (var entry : wj.sections.long2ObjectEntrySet()) {
                LevelChunk chunk = wj.chunksAtSave.get(entry.getLongKey());
                if (chunk == null) continue;
                LevelChunkSection[] saved = entry.getValue();
                for (int i = 0; i < saved.length; i++) if (saved[i] != null) Blocks.writeSection(chunk, i, saved[i], true);
            }
            TIMING.lap(wj.sections.size() + " changed chunks");
            for (Map.Entry<BlockPos, Object> e : wj.blockEntities.entrySet()) {
                LevelChunk chunk = wj.chunksAtSave.get(ChunkPos.asLong(e.getKey().getX() >> 4, e.getKey().getZ() >> 4));
                if (chunk != null) Blocks.restoreBlockEntity(chunk, e.getKey(), e.getValue(), restore);
            }
            Blocks.finishClient(world);
            for (long pos : wj.sections.keySet()) MapChunks.lookAgain(world, ChunkPos.getX(pos), ChunkPos.getZ(pos));
            TIMING.lap("block entities and light");
            restoreEntities(client, wj, restore);
            TIMING.lap("entities");

            // Sounds first: starting them again adds subtitles, which the HUD restore then sets back.
            sound.restore(client, restore);
            TIMING.lap("sound");
            SectionPos drawn = Access.cameraSection(client.levelRenderer);
            parts.scrollBack();
            for (Root r : roots) restore.root(r.node);
            TIMING.lap("everything else");

            if (!drawn.equals(Access.cameraSection(client.levelRenderer))) Blocks.redraw = true;
            Access.forgetCamera(client.levelRenderer);
            Access.lightAgain(client.gameRenderer.lightTexture());
            Luck.setClient(luck);
            client.player = player;
            if (player.getRecipeBook().getCollections() != recipes) Access.searchRecipesAgain(client);
            client.setCameraEntity(cameraEntity);
            client.hitResult = (net.minecraft.world.phys.HitResult) crosshairTarget;
            client.crosshairPickEntity = targetedEntity;
            Access.setOpenTab(creativeTab);
            client.options.tutorialStep = tutorial;
            // Only now, because closing the death screen while still dead opens a new one.
            restoreScreen(client);
            Access.setItemUseCooldown(client, itemUseCooldown);
            Access.setAttackCooldown(client, attackCooldown);
            Access.setTrackingTick(client, trackingTick);
            Access.setUptimeInTicks(client, uptimeInTicks);
            client.options.setCameraType(perspective);
            client.options.hideGui = hudHidden;
            client.options.smoothCamera = smoothCamera;
            debug.back(client);
            Access.setToggles(client.options, toggles);

            Access.reuploadAnimations(client.getTextureManager());
            client.getMapTextureManager().resetData();
            TIMING.lap("screen and textures");
        } finally {
            Journals.restoring = null;
        }
        return Blocks.redraw;
    }

    /** Puts the same chunk objects back where they were, dropping any your game received after the save. */
    private void restoreChunks(Minecraft client, WorldJournal wj) {
        Object map = Access.chunkMap(world.getChunkSource());
        AtomicReferenceArray<LevelChunk> chunks = Access.mapChunks(map);
        LevelLightEngine light = world.getLightEngine();

        for (int i = 0; i < chunks.length(); i++) {
            LevelChunk chunk = chunks.get(i);
            if (chunk != null && wj.chunksAtSave.get(chunk.getPos().toLong()) != chunk) dropChunk(map, i, chunk, light);
        }
        world.getChunkSource().updateViewCenter(wj.centerX, wj.centerZ);
        for (var entry : wj.chunksAtSave.long2ObjectEntrySet()) {
            LevelChunk chunk = entry.getValue();
            ChunkPos pos = chunk.getPos();
            if (!Access.mapInRadius(map, pos.x, pos.z)) continue;
            int index = Access.mapIndex(map, pos.x, pos.z);
            LevelChunk there = chunks.get(index);
            if (there == chunk) continue;
            if (there != null) dropChunk(map, index, there, light);
            Access.mapSet(map, index, chunk);

            WorldJournal.Unloaded u = wj.unloaded.remove(chunk);
            if (u != null) {
                int bottom = light.getMinLightSection();
                for (int i = 0; i < u.blockLight().length; i++) {
                    SectionPos sp = SectionPos.of(pos, bottom + i);
                    light.queueSectionData(LightLayer.BLOCK, sp, copy(u.blockLight()[i]));
                    light.queueSectionData(LightLayer.SKY, sp, copy(u.skyLight()[i]));
                }
            }
            Blocks.redraw = true;
            light.setLightEnabled(pos, true);
            LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                light.updateSectionStatus(SectionPos.of(pos, chunk.getSectionYFromSectionIndex(i)), sections[i].hasOnlyAir());
            }
            world.onChunkLoaded(pos);
            world.setSectionRangeDirty(pos.x - 1, world.getMinSectionY(), pos.z - 1, pos.x + 1,
                    world.getMaxSectionY(), pos.z + 1);
            client.levelRenderer.onChunkReadyToRender(pos);
            SodiumChunks.chunkIsBack(world, pos.x, pos.z);
            MapChunks.lookAgain(world, pos.x, pos.z);
        }
    }

    private static DataLayer copy(DataLayer a) {
        return a == null ? null : a.copy();
    }

    private void dropChunk(Object map, int index, LevelChunk chunk, LevelLightEngine light) {
        Access.mapUnload(map, index, chunk);
        ChunkPos pos = chunk.getPos();
        light.setLightEnabled(pos, false);
        for (int y = light.getMinLightSection(); y < light.getMaxLightSection(); y++) {
            SectionPos sp = SectionPos.of(pos, y);
            light.queueSectionData(LightLayer.BLOCK, sp, null);
            light.queueSectionData(LightLayer.SKY, sp, null);
        }
        for (int y = world.getMinSectionY(); y <= world.getMaxSectionY(); y++) {
            light.updateSectionStatus(SectionPos.of(pos, y), true);
        }
    }

    private void restoreEntities(Minecraft client, WorldJournal wj, Copier.Restore restore) {
        Set<Entity> saved = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (WorldJournal.EntityRecord r : wj.clientEntities) saved.add(r.entity());
        List<Entity> present = new ArrayList<>();
        for (Entity e : world.entitiesForRendering()) present.add(e);
        Set<Entity> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity e : present) {
            if (saved.contains(e)) live.add(e);
            else world.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED);
        }
        for (WorldJournal.EntityRecord r : wj.clientEntities) restore.root(r.node());
        for (WorldJournal.EntityRecord r : wj.clientEntities) {
            Entity e = r.entity();
            if (live.contains(e)) Access.updateSection(e);
            else world.addEntity(e);
        }
    }

    // ================================================================ after the freeze

    /**
     * The parts of the screen that still move while frozen (toasts, the HUD and held back messages use the real clock,
     * and the haze of rain moves with every frame)
     * go back to their saved state, every frozen frame and once more right before the game carries on. The view keys
     * (third person, hidden HUD, smooth camera, F3) and those that are set to toggle go back too.
     */
    public void reapply(Minecraft client) {
        Copier.Restore restore = new Copier.Restore();
        for (Root r : roots) {
            if (r.name.equals("hud") || r.name.equals("toasts") || r.name.equals("chat") || r.name.equals("haze") || r.name.equals("charts")) {
                restore.root(r.node);
            }
        }
        client.options.setCameraType(perspective);
        client.options.hideGui = hudHidden;
        client.options.smoothCamera = smoothCamera;
        debug.back(client);
        Access.setCharts(client, charts);
        Access.setCounted(client, frames);
        Access.setToggles(client.options, toggles);
    }

    /** The chunk fade-in times, shifted so faded-in chunks stay faded in. */
    public void restoreFades(Minecraft client, long shift) {
        for (SectionRenderDispatcher.RenderSection built : Access.builtChunks(client.levelRenderer)) {
            long then = fadeStart.get(built.getSectionNode());
            if (then != 0) Access.setFadeStart(built, then + shift);
            // Wasn't drawn at the save, but is now, like what was behind you. Without this it would fade in, and again the next
            // time something in it changes.
            else if (Access.fadeStart(built) != 0) Access.setFadeStart(built, 1);
        }
    }

    // ================================================================ the checker

    /** Captures the same objects again and lists what differs from the save. */
    public Copier.Diff check(int max) {
        Copier.Diff diff = new Copier.Diff(max);
        Copier.Capture now = new Copier.Capture();
        for (Root r : roots) {
            Set<Object> skip = skips.get(r.target);
            Copier.Node n = r.node instanceof Copier.Obj && isShallow(r.name) ? shallowAgain(now, r)
                    : skip != null ? now.root(r.target, skip) : now.root(r.target);
            diff.compare(r.name, r.node, n);
        }
        return diff;
    }

    private static boolean isShallow(String name) {
        return name.equals("gameRenderer") || name.equals("worldRenderer") || name.equals("lightmap") || name.equals("texture");
    }

    private Copier.Node shallowAgain(Copier.Capture now, Root r) {
        Minecraft client = Minecraft.getInstance();
        return switch (r.name) {
            case "gameRenderer" -> now.shallow(r.target, Access.overlay(client.gameRenderer));
            case "worldRenderer" -> now.shallow(r.target, Access.worldRendererDeep(client.levelRenderer));
            case "lightmap" -> now.shallow(r.target, Access.lightmapRandom(client.gameRenderer.lightTexture()));
            default -> now.shallow(r.target);
        };
    }

    public Copier.Diff checkEntities(Save save, int max) {
        Copier.Diff diff = new Copier.Diff(max);
        WorldJournal wj = save.journals.get(world);
        Copier.Capture now = new Copier.Capture();
        for (WorldJournal.EntityRecord r : wj.clientEntities) {
            diff.compare("entity " + r.entity().getType().toShortString(), r.node(), now.root(r.entity()));
        }
        return diff;
    }
}
