package com.studiobing.retake;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Choices that stay the same after closing the game, in config/retake.properties. */
public final class Settings {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("retake.properties");
    private static final String LIST_VIEW = "list_view";
    private static final Properties VALUES = read();

    /** Whether the saves menu is a list instead of a grid. */
    public static boolean listView() {
        return Boolean.parseBoolean(VALUES.getProperty(LIST_VIEW));
    }

    public static void setListView(boolean list) {
        VALUES.setProperty(LIST_VIEW, String.valueOf(list));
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
