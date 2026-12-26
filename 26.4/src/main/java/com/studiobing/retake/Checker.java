package com.studiobing.retake;

import com.mojang.blaze3d.platform.NativeImage;
import com.studiobing.retake.copy.Copier;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.ServerState;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

/**
 * {@code /retake check}: proves a rewind is perfect, or lists exactly what isn't.
 *
 * <ol>
 *   <li>Saves, lets the game run 100 ticks, and copies the whole world at that tick.</li>
 *   <li>Rewinds. Right away it compares every saved value with what's live now (anything the rewind failed to put
 *   back), and compares the frozen frame with the saved frame pixel by pixel.</li>
 *   <li>Resumes and runs the same 100 ticks again. If the world isn't identical at the same tick, something wasn't
 *   saved (a hidden timer, a random number generator), and the report names it.</li>
 * </ol>
 *
 * <p>Movement keys and mouse look are held still for the whole check so both runs get the same input.
 */
public final class Checker {
    private static final int TICKS = 100;
    private static final int MAX_LINES = 400;

    private enum Step { SAVING, RUN_A, FROZEN, RUN_B }

    private static @Nullable Step step;
    private static @Nullable Save save;
    private static int startTick;
    private static volatile @Nullable List<ServerState.Snapshot> runA;
    private static volatile @Nullable List<ServerState.Snapshot> runB;
    private static @Nullable NativeImage savedFrame;
    private static int frozenFrames;
    private static final List<String> report = new ArrayList<>();

    static boolean active() {
        return step != null;
    }

    /** The movement keys and mouse are held still while checking. */
    public static boolean holdInput() {
        return step != null;
    }

    static void start(Minecraft client) {
        Save now = Timeline.inProgress();
        if (step != null || client.getSingleplayerServer() == null || !Moderator.you() || now != null && !now.quiet) return;
        report.clear();
        runA = null;
        runB = null;
        step = Step.SAVING;
        Timeline.setChecking(true);
        Timeline.requestSave(client);
        save = Timeline.inProgress();
        if (save == null) {
            stop();
            return;
        }
        say(client, "retake.check.started");
    }

    static void savedFrame(Save s, NativeImage image) {
        if (s != save) {
            image.close();
            return;
        }
        if (savedFrame != null) savedFrame.close();
        savedFrame = image;
    }

    /** Render thread, every frame. */
    static void onFrame(Minecraft client) {
        if (step == null || save == null) return;
        IntegratedServer server = client.getSingleplayerServer();
        if (server == null) {
            stop();
            return;
        }
        switch (step) {
            case SAVING -> {
                // It couldn't be copied.
                if (!Saves.active.contains(save) && Timeline.inProgress() != save) {
                    stop();
                } else if (save.complete()) {
                    startTick = save.server.savedTicks();
                    step = Step.RUN_A;
                }
            }
            case RUN_A -> {
                if (runA != null) {
                    step = Step.FROZEN;
                    frozenFrames = 0;
                    if (!Timeline.rewind(client, save, true)) {
                        report.add("Rewind refused");
                        finish(client);
                        return;
                    }
                    List<String> lines = new ArrayList<>();
                    server.submit(() -> lines.addAll(save.server.check(MAX_LINES).lines)).join();
                    section("Server values not put back", lines);
                    section("Client values not put back", save.client.check(MAX_LINES).lines);
                    section("Client entities not put back", save.client.checkEntities(save, MAX_LINES).lines);
                }
            }
            case FROZEN -> {
                // Give the frozen frame time to redraw rebuilt chunks, then compare it with the saved frame.
                if (++frozenFrames == 30) {
                    Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), 1, image -> client.execute(() -> {
                        comparePixels(image);
                        image.close();
                        step = Step.RUN_B;
                        Timeline.resume(client);
                    }));
                }
            }
            case RUN_B -> {
                if (runB != null) {
                    compareRuns();
                    finish(client);
                }
            }
        }
    }

    static void afterResume(Minecraft client, Save s) {
        // Run B counts its ticks from the save again.
    }

    /** Server thread, end of every tick. */
    public static void onServerTick(IntegratedServer server) {
        Step s = step;
        if (s == null || save == null || Side.frozen) return;
        int ticks = Access.serverTicks(server) - startTick;
        if (ticks != TICKS) return;
        if (s == Step.RUN_A && runA == null) runA = ServerState.snapshot(server);
        else if (s == Step.RUN_B && runB == null) runB = ServerState.snapshot(server);
    }

    private static void comparePixels(NativeImage now) {
        NativeImage was = savedFrame;
        if (was == null) {
            report.add("No saved frame to compare");
            return;
        }
        if (was.getWidth() != now.getWidth() || was.getHeight() != now.getHeight()) {
            report.add("Window size changed, pixels not compared");
            return;
        }
        int differ = 0;
        int firstX = -1, firstY = -1;
        for (int y = 0; y < was.getHeight(); y++) {
            for (int x = 0; x < was.getWidth(); x++) {
                if (was.getPixel(x, y) != now.getPixel(x, y)) {
                    if (differ++ == 0) {
                        firstX = x;
                        firstY = y;
                    }
                }
            }
        }
        if (differ == 0) report.add("Frozen frame matches the saved frame exactly");
        else report.add("Frozen frame: " + differ + " pixels differ (first at " + firstX + ", " + firstY + ")");
    }

    private static void compareRuns() {
        List<ServerState.Snapshot> a = runA, b = runB;
        Copier.Diff diff = new Copier.Diff(MAX_LINES);
        for (ServerState.Snapshot sa : a) {
            for (ServerState.Snapshot sb : b) {
                if (sa.name().equals(sb.name())) {
                    diff.compare(sa.name(), sa.node(), sb.node());
                    break;
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (ServerState.Snapshot sa : a) {
            if (b.stream().noneMatch(sb -> sb.name().equals(sa.name()))) missing.add(sa.name() + ": only in the first run");
        }
        for (ServerState.Snapshot sb : b) {
            if (a.stream().noneMatch(sa -> sa.name().equals(sb.name()))) missing.add(sb.name() + ": only in the second run");
        }
        section("Different after replaying " + TICKS + " ticks", diff.lines);
        section("Things that exist in only one run", missing);
    }

    private static void section(String title, List<String> lines) {
        report.add("");
        report.add("== " + title + " (" + lines.size() + (lines.size() >= MAX_LINES ? "+" : "") + ")");
        report.addAll(lines);
    }

    private static void finish(Minecraft client) {
        int problems = 0;
        for (String line : report) if (!line.isEmpty() && !line.startsWith("==") && !line.startsWith("Frozen frame matches")) problems++;
        Path file = client.gameDirectory.toPath().resolve("retake-check.txt");
        try {
            Files.write(file, report);
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't write the check report", e);
        }
        Retake.LOG.info("Retake check report:\n{}", String.join("\n", report));
        if (problems == 0) say(client, "retake.check.passed");
        else client.gui.hud.getChat().addClientSystemMessage(Component.translatable("retake.check.failed", problems));
        stop();
    }

    /** Render thread. Also when you leave in the middle of it, or the next world would never hear your keys. */
    static void stop() {
        step = null;
        save = null;
        Timeline.setChecking(false);
        if (savedFrame != null) {
            savedFrame.close();
            savedFrame = null;
        }
    }

    private static void say(Minecraft client, String key) {
        client.gui.hud.getChat().addClientSystemMessage(Component.translatable(key));
    }

    private Checker() {
    }
}
