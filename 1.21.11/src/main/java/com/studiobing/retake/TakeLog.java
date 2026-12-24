package com.studiobing.retake;

import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * Notes the exact moment of every save and rewind in a small file, and when the saves menu was open, so the Retake
 * Cutter app can find the clean run in a recording afterward. One file per game launch, one line per moment, and nothing of it ever shows in the game.
 *
 * <p>Each line has two clocks. The wall clock tells which recording a moment belongs to. The steady one never jumps,
 * which is what makes the time between two moments exact to a single frame.
 *
 * <p>The file is written on a background thread: a save already holds the picture still for a moment, and waiting for
 * the disk would make that longer.
 */
final class TakeLog {
    private static final Path FILE = FabricLoader.getInstance().getGameDir().resolve(Retake.ID).resolve("takes")
            .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".jsonl");

    private static final Object WRITING = new Object();

    /** Loads everything a note needs while the game starts, so the first save doesn't have to wait for it. */
    static void prepare() {
        JsonObject line = new JsonObject();
        line.addProperty("wall", ChronoUnit.MICROS.between(Instant.EPOCH, Instant.now().minusNanos(1)));
        line.addProperty("save", LocalDateTime.now().toString());
        Retake.LOG.debug("Noting saves and rewinds in {} ({})", FILE, line);
    }

    /**
     * The picture on screen right now is the one this save goes back to.
     *
     * @param resumed when the game went on. It stood still in between, so the cutter can leave that out.
     */
    static void saved(Save save, long nanos, long resumed) {
        JsonObject line = line("save", save, nanos);
        line.addProperty("resumed", resumed);
        write(line);
    }

    /** The saves menu came up, or is gone again. Each is noted right away, as the game may never get to the second. */
    static void menu(boolean open) {
        JsonObject line = line("menu", Util.getMeasuringTimeNano());
        line.addProperty("open", open);
        write(line);
    }

    /**
     * @param pressed when the rewind began
     * @param shown   when the saved picture came up
     * @param resumed when the game carried on from it, later than {@code shown} if the key was held
     */
    static void rewound(Save save, long pressed, long shown, long resumed) {
        JsonObject line = line("rewind", save, resumed);
        line.addProperty("pressed", pressed);
        line.addProperty("shown", shown);
        write(line);
    }

    private static JsonObject line(String what, Save save, long nanos) {
        JsonObject line = line(what, nanos);
        // Numbers start over in every world, but no two saves were made at the same moment.
        line.addProperty("save", save.madeAt.toString());
        line.addProperty("number", save.number);
        return line;
    }

    private static JsonObject line(String what, long nanos) {
        JsonObject line = new JsonObject();
        line.addProperty("what", what);
        long ago = Util.getMeasuringTimeNano() - nanos;
        line.addProperty("wall", ChronoUnit.MICROS.between(Instant.EPOCH, Instant.now().minusNanos(ago)));
        line.addProperty("nanos", nanos);
        return line;
    }

    private static void write(JsonObject line) {
        Util.getIoWorkerExecutor().execute(() -> {
            synchronized (WRITING) {
                try {
                    Files.createDirectories(FILE.getParent());
                    Files.writeString(FILE, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException e) {
                    Retake.LOG.warn("Couldn't note a save or rewind for the cutter", e);
                }
            }
        });
    }

    private TakeLog() {
    }
}
