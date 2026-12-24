package com.studiobing.retake;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/** Choices that stay the same after closing the game, in config/retake.properties. */
public final class Settings {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("retake.properties");
    private static final String LIST_VIEW = "list_view";
    private static final String SLOW_TICK_RATE = "slow_tick_rate";
    private static final String CINEMATIC = "cinematic";
    private static final String REWIND_SECONDS = "rewind_seconds";
    private static final String QUICK_PLACE = "quick_place";
    /** How far the Rewind Seconds key can go back. */
    public static final int SHORTEST_REWIND = 1, LONGEST_REWIND = 30;
    private static final int USUAL_REWIND = 10;
    private static final Properties VALUES = read();
    private static int slowTickRate = readNumber(SLOW_TICK_RATE, SlowMotion.SLOWEST, SlowMotion.FASTEST, SlowMotion.FASTEST);
    private static int rewindSeconds = readNumber(REWIND_SECONDS, SHORTEST_REWIND, LONGEST_REWIND, USUAL_REWIND);
    private static Cinematic cinematic = readCinematic();
    private static boolean quickPlace = Boolean.parseBoolean(VALUES.getProperty(QUICK_PLACE));

    /** Whether the saves menu is a list instead of a grid. */
    public static boolean listView() {
        return Boolean.parseBoolean(VALUES.getProperty(LIST_VIEW));
    }

    public static void setListView(boolean list) {
        set(LIST_VIEW, String.valueOf(list));
    }

    /** How many ticks a second the game runs at in slow motion. */
    public static int slowTickRate() {
        return slowTickRate;
    }

    public static void setSlowTickRate(int rate) {
        if (rate == slowTickRate) return;
        slowTickRate = rate;
        set(SLOW_TICK_RATE, String.valueOf(rate));
    }

    /** How many seconds the Rewind Seconds key goes back. */
    public static int rewindSeconds() {
        return rewindSeconds;
    }

    public static void setRewindSeconds(int seconds) {
        if (seconds == rewindSeconds) return;
        rewindSeconds = seconds;
        set(REWIND_SECONDS, String.valueOf(seconds));
    }

    /** What glides after the mouse in slow motion. */
    public static Cinematic cinematic() {
        return cinematic;
    }

    public static void setCinematic(Cinematic what) {
        cinematic = what;
        set(CINEMATIC, what.name().toLowerCase(Locale.ROOT));
    }

    /** Whether every click places its block right away, see {@link QuickPlace}. */
    public static boolean quickPlace() {
        return quickPlace;
    }

    public static void setQuickPlace(boolean on) {
        quickPlace = on;
        set(QUICK_PLACE, String.valueOf(on));
    }

    private static Cinematic readCinematic() {
        for (Cinematic what : Cinematic.values()) {
            if (what.name().equalsIgnoreCase(VALUES.getProperty(CINEMATIC, "").trim())) return what;
        }
        return Cinematic.NONE;
    }

    private static int readNumber(String name, int least, int most, int usual) {
        try {
            return Math.clamp(Integer.parseInt(VALUES.getProperty(name, "").trim()), least, most);
        } catch (NumberFormatException e) {
            return usual;
        }
    }

    private static void set(String name, String value) {
        VALUES.setProperty(name, value);
        try (Writer out = Files.newBufferedWriter(FILE)) {
            VALUES.store(out, null);
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't write {}", FILE, e);
        }
    }

    private static Properties read() {
        Properties values = new Properties();
        if (Files.exists(FILE)) {
            try (Reader in = Files.newBufferedReader(FILE)) {
                values.load(in);
            } catch (IOException | IllegalArgumentException e) {
                Retake.LOG.warn("Couldn't read {}", FILE, e);
            }
        }
        return values;
    }

    private Settings() {
    }
}
