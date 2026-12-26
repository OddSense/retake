package com.studiobing.retake;

import com.google.gson.JsonArray;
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
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Notes the exact moment of every save and rewind in a small file, when the saves menu was open and when the game was in
 * slow motion, so the Retake Cutter app can find the clean run in a recording afterward. One file per game launch, one
 * line per moment, and nothing of it ever shows in the game.
 *
 * <p>Each line has two clocks. The wall clock tells which recording a moment belongs to. The steady one never jumps,
 * which is what makes the time between two moments exact to a single frame. It's the real one, not the one the game goes
 * by in {@link SlowMotion}, because that's what a recording has. Lengths are in the game's time, which is what's missing
 * from a video if the cutter doesn't take them out.
 *
 * <p>The file is written on a background thread: a save already holds the picture still for a moment, and waiting for
 * the disk would make that longer.
 */
final class TakeLog {
    private static final Path FILE = FabricLoader.getInstance().getGameDir().resolve(Retake.ID).resolve("takes")
            .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".jsonl");

    private static final Object WRITING = new Object();
    private static final Queue<String> LINES = new ConcurrentLinkedQueue<>();

    /** Loads everything a note needs while the game starts, so the first save doesn't have to wait for it. */
    static void prepare() {
        JsonObject line = new JsonObject();
        line.addProperty("wall", ChronoUnit.MICROS.between(Instant.EPOCH, Instant.now().minusNanos(1)));
        line.addProperty("save", LocalDateTime.now().toString());
        Retake.LOG.debug("Noting saves and rewinds in {} ({})", FILE, line);
    }

    /**
     * The picture that was on screen when this save was made is the one it goes back to. Can be noted a while later.
     *
     * <p>Mostly the game catches up on the short pause a save makes by itself. If not, the cutter has to leave it out.
     */
    static void saved(Save save) {
        save.noted = true;
        JsonObject line = named(lineAt("save", save.realNanos), save);
        if (save.stood > 0) line.addProperty("resumed", save.resumedNanos);
        write(line);
    }

    /** The saves menu came up, or is gone again. Each is noted right away, as the game may never get to the second. */
    static void menu(boolean open) {
        JsonObject line = line("menu", Util.getMeasuringTimeNano());
        line.addProperty("open", open);
        write(line);
    }

    /** How long the game's clock really stood still for the last time the saves menu was open. */
    static void stoodStill(long millis) {
        JsonObject line = line("still", Util.getMeasuringTimeNano());
        line.addProperty("millis", millis);
        write(line);
    }

    /**
     * From {@code real} on the game runs at this tick rate. Can be a moment ahead, and then it only counts if no other
     * change is noted for before it.
     */
    static void speed(int rate, long real) {
        JsonObject line = lineAt("speed", real);
        line.addProperty("rate", rate);
        write(line);
    }

    /** Where the camera pointed in a row of frames: how long after {@code real}, yaw and pitch of each. */
    static void turned(long real, JsonArray turns) {
        JsonObject line = lineAt("turns", real);
        line.add("frames", turns);
        write(line);
    }

    /**
     * @param pressed when the rewind began
     * @param shown   when the saved picture came up
     * @param resumed when the game carried on from it, later than {@code shown} if the key was held
     * @param clock   when the game's clock said what it did at the save. From there on it runs like the real one again,
     *                so this is where the cutter has to put the save's own moment.
     */
    static void rewound(Save save, long pressed, long shown, long resumed, long clock) {
        if (!save.noted) saved(save);
        JsonObject line = named(line("rewind", resumed), save);
        line.addProperty("pressed", SlowMotion.real(pressed));
        line.addProperty("shown", SlowMotion.real(shown));
        line.addProperty("clock", SlowMotion.real(clock));
        write(line);
    }

    private static JsonObject named(JsonObject line, Save save) {
        // Numbers start over in every world, but no two saves were made at the same moment.
        line.addProperty("save", save.madeAt.toString());
        line.addProperty("number", save.number);
        return line;
    }

    private static JsonObject line(String what, long nanos) {
        return lineAt(what, SlowMotion.real(nanos));
    }

    private static JsonObject lineAt(String what, long nanos) {
        JsonObject line = new JsonObject();
        line.addProperty("what", what);
        long ago = SlowMotion.real(Util.getMeasuringTimeNano()) - nanos;
        line.addProperty("wall", ChronoUnit.MICROS.between(Instant.EPOCH, Instant.now().minusNanos(ago)));
        line.addProperty("nanos", nanos);
        return line;
    }

    private static void write(JsonObject line) {
        // There are many of those threads, so whichever one is first writes down all there is, in this order.
        LINES.add(line + "\n");
        Util.getIoWorkerExecutor().execute(() -> {
            synchronized (WRITING) {
                StringBuilder all = new StringBuilder();
                for (String next; (next = LINES.poll()) != null; ) all.append(next);
                if (all.isEmpty()) return;
                try {
                    Files.createDirectories(FILE.getParent());
                    Files.writeString(FILE, all, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException e) {
                    Retake.LOG.warn("Couldn't note a save or rewind for the cutter", e);
                }
            }
        });
    }

    private TakeLog() {
    }
}
