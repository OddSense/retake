package com.studiobing.retake;

import net.minecraft.server.MinecraftServer;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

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
    /** Saves in the order they were made, for the menu. Only on the render thread, or the one thread of a server. */
    static final List<Save> all = new ArrayList<>();
    private static int nextNumber = 1;
    /** The starred save, which the rewind key goes back to: the newest one, the one last rewound to, or one you picked. */
    private static @Nullable Save current;
    /** Where the star was before it moved to a save from when someone came in, all by itself. */
    private static @Nullable Save starBefore;

    static Save create() {
        Save save = new Save(free());
        all.add(save);
        return save;
    }

    /** The quiet ones have the numbers from {@link Trail#QUIET} on. A server that made that many starts over with the ones that are free. */
    private static int free() {
        if (nextNumber < Trail.QUIET) return nextNumber++;
        int number = 1;
        while (numbered(number) != null) number++;
        return number;
    }

    /** The save that's made when a world is opened. It's number 0 and comes first, so your own ones still start at 1. */
    static Save createInitial() {
        Save save = new Save(0);
        save.initial = true;
        all.addFirst(save);
        return save;
    }

    /** The save that's made when a player comes in. */
    static Save createJoined(String name) {
        Save save = create();
        save.joined = name;
        return save;
    }

    static void finished(Save save) {
        // You didn't ask for that one, so the rewind key keeps going back to the save it went to before. After someone came in
        // that only works if they're in that one too. Otherwise it would take them out of the world again.
        Save before = current(), earlier = starBefore;
        boolean known = before != null && (before.complete() || before.movedOut()) && before.people != null;
        boolean stays = before != null && (save.initial || save.joined != null && known && Party.allThere(before));
        star(stays ? before : save);
        if (save.joined != null) starBefore = earlier != null || stays || !known ? earlier : before;
    }

    static void rewoundTo(Save save) {
        star(save);
    }

    /** Makes this the save the rewind key goes back to. */
    public static void star(Save save) {
        starBefore = null;
        if (save == current) return;
        current = save;
        if (!Side.here.order(Wire.Ask.STAR, save.number, "")) StoredSaves.rememberStar(Side.here.server(), save.number);
    }

    public static @Nullable Save current() {
        if (current != null && !all.contains(current)) current = null;
        // Whoever came in is gone again.
        Save earlier = starBefore;
        if (earlier != null && all.contains(earlier) && earlier.canRewind() && Party.allThere(earlier)) star(earlier);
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

    static @Nullable Save numbered(int number) {
        for (Save save : all) if (save.number == number) return save;
        return null;
    }

    /** Deletes a save for good, its files included. */
    public static void delete(Save save) {
        if (Side.here.order(Wire.Ask.DELETE, save.number, "")) {
            Side.here.unlisted(save);
            all.remove(save);
            return;
        }
        forget(save);
        StoredSaves.delete(save);
    }

    /** How many saves are kept, next to the starred one, the ones made when someone came in and the ones with a name. */
    static final int KEEP = 20;

    /**
     * Deletes the oldest saves once there are too many. Only after {@code fresh} is safely in the world's folder, so
     * there's never a moment with fewer saves than before. If it couldn't be written, only others like it have to go, because
     * the ones on the disk are all that's left once the world is closed.
     */
    static void deleteOld(Save fresh) {
        // The world was left since, or it's going back to one of these saves right now. The next one sees to it then.
        if (!all.contains(fresh) || Side.frozen || Side.here.swapping()) return;
        List<Save> alike = fresh.stored != null ? all.stream().filter(save -> save.stored != null).toList() : unwritten();
        for (Save old : tooMany(alike, current(), KEEP, Party::here)) {
            Retake.LOG.info("Save {} is deleted, only the newest {} are kept", old.number, KEEP);
            delete(old);
        }
    }

    /** The ones that couldn't be written, because the disk is full or saving is turned off. */
    private static List<Save> unwritten() {
        return all.stream().filter(save -> save.stored == null && save.writing.isDone()).toList();
    }

    /**
     * The saves that have to go, the oldest ones from when a player came in first. The starred one, Initial Join and named ones always stay, and don't count.
     * Neither does the last one from when a player came in, for as long as they're here. All others like it go before any you
     * made yourself, or on a server with a few friends there'd soon be nothing else left.
     */
    static List<Save> tooMany(List<Save> saves, @Nullable Save starred, int keep, Predicate<String> here) {
        Map<String, Save> lastJoin = new HashMap<>();
        for (Save save : saves) {
            if (save.joined != null && here.test(save.joined)) lastJoin.merge(save.joined, save, (one, two) -> one.number > two.number ? one : two);
        }
        List<Save> loose = new ArrayList<>();
        for (Save save : saves) {
            boolean stays = save == starred || save.initial || save.name != null || save.joined != null && lastJoin.get(save.joined) == save;
            if (!stays) loose.add(save);
        }
        loose.sort(Comparator.comparing((Save s) -> s.joined == null).thenComparingInt(s -> s.number));
        return loose.subList(0, Math.max(0, loose.size() - keep));
    }

    /** Names a save. An empty name, or the one it has by default, turns it back into "Save 3" or "Initial Join". */
    public static void rename(Save save, String name) {
        String before = save.name;
        save.name = null;
        String clean = name.strip();
        if (!clean.isEmpty() && !clean.equals(save.title())) save.name = clean;
        if (Objects.equals(before, save.name)) return;
        if (!Side.here.order(Wire.Ask.RENAME, save.number, save.name == null ? "" : save.name)) StoredSaves.updateNotes(save);
    }

    /** You're the moderator of someone else's world, whose list this is now. Or not anymore, and it's empty. */
    static void replace(List<Save> theirs, int star) {
        for (Save save : all) if (!theirs.contains(save)) Side.here.unlisted(save);
        all.clear();
        all.addAll(theirs);
        starBefore = null;
        current = numbered(star);
    }

    /** It couldn't be made. */
    static void failed(Save save) {
        if (!save.reopened) all.remove(save);
        save.release();
    }

    private static void forget(Save save) {
        all.remove(save);
        active.remove(save);
        if (current == save) current = null;
        if (starBefore == save) starBefore = null;
        Side.here.dropPicture(save);
        save.release();
    }

    /**
     * There are hardly any quiet saves left and the memory is still full. The oldest real one is only on the disk from now on,
     * like one from an earlier session.
     */
    static void moveOut() {
        for (Save save : all) {
            if (!save.complete() || save.stored == null || save == current() || save == all.getLast()) continue;
            Retake.LOG.info("The memory is {}% full, so save {} is only kept on the disk", Math.round(Memory.full() * 100), save.number);
            active.remove(save);
            save.release();
            return;
        }
        for (Save save : tooMany(unwritten(), current(), 1, Party::here)) {
            if (!save.complete()) continue;
            Retake.LOG.warn("The memory is {}% full, and save {} couldn't be written to the disk, so it's deleted", Math.round(Memory.full() * 100), save.number);
            delete(save);
            return;
        }
    }

    /** From so many chunks on, bringing all of them back at once would take a server longer than opening its world again, and too much memory. */
    private static final int MOST_LAND = 10_000;
    /** Your own game only has you to wait for it, but it runs out of memory a lot sooner. So few are never a problem, though. */
    private static final int LEAST_LAND = 2000, MOST_LAND_ALONE = 2 * MOST_LAND;
    /** What a chunk takes, light and all. */
    private static final double CHUNK_BYTES = 100_000;

    /** After flying around for minutes, or on a server where people have walked around for days, the old saves are only on the disk. */
    static void moveOutFar() {
        boolean hosted = Side.here.hosted();
        for (Save save : all) {
            if (!save.complete() || save.stored == null) continue;
            int land = save.landSince();
            if (land < (hosted ? LEAST_LAND : MOST_LAND) || hosted && land < MOST_LAND_ALONE && land * CHUNK_BYTES < Memory.room()) continue;
            Retake.LOG.info("{} chunks were loaded since save {}, so it's only kept on the disk", land, save.number);
            active.remove(save);
            save.release();
        }
    }

    static void clear() {
        for (Save save : new ArrayList<>(all)) forget(save);
        nextNumber = 1;
        starBefore = null;
        current = null;
    }

    /** The save the world is being reopened at, so the rewind key keeps going back to it. */
    private static int reopenAt = -1;

    static void goTo(int number) {
        reopenAt = number;
    }

    /** The world was just opened: list the saves kept with it. */
    static void load(@Nullable MinecraftServer server) {
        if (server == null) return;
        int starred = reopenAt >= 0 ? reopenAt : StoredSaves.star(server);
        for (Save save : StoredSaves.list(server)) {
            all.add(save);
            nextNumber = Math.max(nextNumber, save.number + 1);
            if (save.number == starred) star(save);
            StoredSaves.loadPicture(save);
        }
        reopenAt = -1;
    }

    private Saves() {
    }
}
