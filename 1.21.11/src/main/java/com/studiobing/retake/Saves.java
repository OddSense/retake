package com.studiobing.retake;

import net.minecraft.client.MinecraftClient;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Every save made in this world. The ones made since it was opened are also in memory, for seamless rewinds; the rest
 * come from the world's folder (see {@link StoredSaves}).
 *
 * <p>Every save stays valid after any rewind, including saves from a timeline you rewound out of: each one keeps
 * recording what changes after it, rewinds included.
 */
public final class Saves {
    /** Saves whose journals are recording (read by the block and entity hooks on both threads). */
    public static final List<Save> active = new CopyOnWriteArrayList<>();
    /** Saves in the order they were made, for the menu (render thread only). */
    static final List<Save> all = new ArrayList<>();
    private static int nextNumber = 1;
    /** The starred save, which the rewind key goes back to: the newest one, the one last rewound to, or one you picked. */
    private static @Nullable Save current;

    static Save create() {
        Save save = new Save(nextNumber++);
        all.add(save);
        return save;
    }

    /** The save that's made when a world is opened. It's number 0 and comes first, so your own ones still start at 1. */
    static Save createInitial() {
        Save save = new Save(0);
        save.initial = true;
        all.addFirst(save);
        return save;
    }

    static void finished(Save save) {
        // You didn't ask for that one, so the rewind key keeps going back to the save it went to before.
        Save before = save.initial ? current() : null;
        star(before != null ? before : save);
    }

    static void rewoundTo(Save save) {
        star(save);
    }

    /** Makes this the save the rewind key goes back to. */
    public static void star(Save save) {
        if (save == current) return;
        current = save;
        StoredSaves.rememberStar(MinecraftClient.getInstance(), save.number);
    }

    public static @Nullable Save current() {
        if (current != null && !all.contains(current)) current = null;
        if (current == null) {
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).canRewind()) return all.get(i);
            }
        }
        return current;
    }

    public static List<Save> list() {
        return List.copyOf(all);
    }

    /** Deletes a save for good, its files included. */
    public static void delete(Save save) {
        forget(save);
        StoredSaves.delete(save);
    }

    /** How many saves are kept, next to the starred one, Initial Join and the ones with a name. */
    static final int KEEP = 20;

    /**
     * Deletes the oldest saves once there are too many. Render thread, after {@code fresh} is safely in the world's
     * folder, so there's never a moment with fewer saves than before.
     */
    static void deleteOld(Save fresh) {
        // The world was left since, or its files are being swapped for one of these saves right now.
        if (!all.contains(fresh) || Curtain.up()) return;
        for (Save old : tooMany(all, current(), KEEP)) {
            Retake.LOG.info("Save {} is deleted, only the newest {} are kept", old.number, KEEP);
            delete(old);
        }
    }

    /** The saves that have to go, oldest first. The starred one, Initial Join and named ones always stay, and don't count. */
    static List<Save> tooMany(List<Save> saves, @Nullable Save starred, int keep) {
        List<Save> loose = new ArrayList<>();
        for (Save save : saves) if (save != starred && !save.initial && save.name == null) loose.add(save);
        loose.sort(Comparator.comparingInt(s -> s.number));
        return loose.subList(0, Math.max(0, loose.size() - keep));
    }

    /** Names a save. An empty name, or the one it has by default, turns it back into "Save 3" or "Initial Join". */
    public static void rename(Save save, String name) {
        String before = save.name;
        save.name = null;
        String clean = name.strip();
        if (!clean.isEmpty() && !clean.equals(save.title())) save.name = clean;
        if (!Objects.equals(before, save.name)) StoredSaves.updateNotes(save);
    }

    private static void forget(Save save) {
        all.remove(save);
        active.remove(save);
        if (current == save) current = null;
        MinecraftClient client = MinecraftClient.getInstance();
        if (save.thumbnailId != null) client.getTextureManager().destroyTexture(save.thumbnailId);
        save.thumbnail = null;
        save.release();
    }

    static void clear() {
        for (Save save : new ArrayList<>(all)) forget(save);
        nextNumber = 1;
        current = null;
    }

    /** The save the world is being reopened at, so the rewind key keeps going back to it. */
    private static int reopenAt = -1;

    static void goTo(int number) {
        reopenAt = number;
    }

    /** The world was just opened: list the saves kept with it. */
    static void load(MinecraftClient client) {
        if (client.getServer() == null) return;
        int starred = reopenAt >= 0 ? reopenAt : StoredSaves.star(client.getServer());
        for (Save save : StoredSaves.list(client.getServer())) {
            all.add(save);
            nextNumber = Math.max(nextNumber, save.number + 1);
            if (save.number == starred) star(save);
            StoredSaves.loadPicture(client, save);
        }
        reopenAt = -1;
    }

    private Saves() {
    }
}
