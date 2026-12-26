package com.studiobing.retake;

import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

/**
 * Copies of a world's files, for {@link StoredSaves}. A world can be many gigabytes, and between two saves next to nothing of
 * it changes. So a file that's still the same isn't copied again.
 *
 * <p>On a Mac the system does that by itself: a copy shares its space with the original until one of them changes. Elsewhere a
 * new copy shares its unchanged files with the copy before it. That's safe because nobody ever writes into a copy. It would
 * never be with the world's own files, which the game does write into.
 *
 * <p>What did change still has to be copied there, and that can take a while. The game doesn't wait for it: everything small is
 * copied right away, and the big files with the land in them follow one by one. If the game is about to write into one that
 * hasn't had its turn, that one is copied first. So all of a copy is from the same moment, no matter how long it takes.
 *
 * <p>Only the big databases of other mods aren't copied there. Every save would need as much room as they do, and the game would
 * have to wait for it. They stay what they are when the world goes back.
 */
public final class WorldFiles {
    /** The system shares what's the same by itself. The tests turn it off. */
    private static boolean clones = Util.getOperatingSystem() == Util.OperatingSystem.OSX;
    /** Smaller files aren't worth it, and are easier to get wrong: some change twice within what a clock can tell apart. */
    private static final long WORTH_IT = 64 * 1024;

    /** When the game last wrote into each of its files, because Windows only says so once they're closed. */
    private static final Map<Path, Long> WRITTEN = new ConcurrentHashMap<>();
    /** When each copy of this session was made. A copy from before may be missing anything written since the world was opened. */
    private static final Map<Path, Long> TAKEN = new ConcurrentHashMap<>();
    private static volatile boolean canShare = true;
    /** So much always stays free. A world that can't be written anymore because the disk is full would be worse than a missing save. */
    private static final long SPARE_BYTES = 1L << 30;

    /** Any thread, right before the game writes into one of the world's files. */
    public static void written(Path file) {
        WRITTEN.put(file.toAbsolutePath().normalize(), System.nanoTime());
    }

    /** Whether everything has to be copied once before copies can share anything. */
    static boolean needsFirst() {
        return !clones && canShare;
    }

    /**
     * Copies the world the way it is right now. The game may write into its files again once this returns, even though not
     * everything has been copied by then (see {@link Copying#finish}).
     *
     * @param files  everything that belongs to the world, in its folder
     * @param before an earlier copy, or null
     */
    static Copying start(List<Path> files, Path target, @Nullable Path before) throws IOException {
        long now = System.nanoTime();
        Copying copying = new Copying();
        if (clones) {
            checkRoom(target, needed(files, target));
            clone(files, target);
        } else {
            Map<Path, Path> changed = new LinkedHashMap<>();
            long[] bytes = new long[1];
            for (Path file : files) {
                each(file, from -> {
                    if (bigDatabase(from) != null) return;
                    Path name = file.getParent().relativize(from), there = target.resolve(name.toString());
                    Path same = before == null ? null : before.resolve(name.toString());
                    if (same != null && unchanged(from, same, before) && share(same, there)) return;
                    changed.put(from, there);
                    bytes[0] += Files.size(from);
                }, target);
            }
            checkRoom(target, bytes[0]);
            for (Map.Entry<Path, Path> file : changed.entrySet()) {
                if (isLand(file.getKey())) copying.later(file.getKey(), file.getValue());
                else unlessGone(file.getKey(), from -> copyOne(from, file.getValue()));
            }
        }
        TAKEN.put(target, now);
        return copying;
    }

    /** The only files the game writes into. All others it writes anew and puts in the place of the old ones. */
    private static boolean isLand(Path file) {
        return file.getFileName().toString().endsWith(".mca");
    }

    /** Land seen from afar, or a list of who did what. Those can be many gigabytes, and a little of it changes all the time. */
    private static final long MOST_COPIED = 64L << 20;
    private static final byte[] DATABASE = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    /** What's in these only makes sense together with the database next to them. */
    private static final List<String> BESIDE = List.of("-wal", "-shm", "-journal");

    /** The big database this file is or belongs to, or null. */
    private static @Nullable Path bigDatabase(Path file) throws IOException {
        Path base = file;
        String name = file.getFileName().toString();
        for (String end : BESIDE) if (name.endsWith(end)) base = file.resolveSibling(name.substring(0, name.length() - end.length()));
        if (isLand(base) || !Files.isRegularFile(base) || Files.size(base) < MOST_COPIED) return null;
        try (InputStream in = Files.newInputStream(base)) {
            return Arrays.equals(in.readNBytes(DATABASE.length), DATABASE) ? base : null;
        }
    }

    private static void checkRoom(Path target, long bytes) throws IOException {
        long free = Files.getFileStore(target).getUsableSpace();
        if (free - bytes < SPARE_BYTES) throw new IOException("The disk is nearly full, with " + (free >> 20) + " MB free and " + (bytes >> 20) + " MB to copy");
    }

    /** How much room copies of these files take on a Mac. Its own disks need none for it, but others may be plugged in. */
    private static long needed(List<Path> files, Path target) throws IOException {
        long[] bytes = new long[1];
        if (!Files.getFileStore(target).type().equals("apfs")) for (Path file : files) each(file, from -> bytes[0] += Files.size(from), null);
        return bytes[0];
    }

    /**
     * Whether there's enough room for a saved world to take the place of the one that's there. It's asked before that one is
     * closed, because everything the game has in memory of it is gone then.
     */
    static boolean fits(List<Path> files, Path saved, Path root) throws IOException {
        long[] bytes = new long[1];
        if (clones) {
            bytes[0] = needed(files, root);
            if (bytes[0] == 0) return true;
        } else for (Path file : files) {
            each(file, from -> {
                Path live = root.resolve(saved.relativize(from).toString());
                if (!Files.isRegularFile(live) || !unchanged(live, from, saved)) bytes[0] += Files.size(from);
            }, null);
        }
        checkRoom(root, bytes[0]);
        return true;
    }

    /** What still has to be copied, by the file it is, and for whom. */
    private static final Map<Path, Late> LATE = new ConcurrentHashMap<>();

    private record Place(Copying copying, Path to) {
    }

    /** One file. Whoever has this can see to it alone. */
    private static final class Late {
        final List<Place> places = new ArrayList<>();
        boolean done;
    }

    /** A copy that isn't finished yet. */
    static final class Copying {
        private final List<Path> late = new ArrayList<>();
        private volatile @Nullable Exception problem;
        private volatile boolean unwanted;

        private void later(Path from, Path to) {
            late.add(from);
            while (true) {
                Late file = LATE.computeIfAbsent(from, f -> new Late());
                synchronized (file) {
                    // It was somebody else's turn just now, and they've seen to it already.
                    if (file.done) continue;
                    file.places.add(new Place(this, to));
                    return;
                }
            }
        }

        /** Copies the rest. Takes as long as it takes, on whatever thread has the time. */
        void finish() throws IOException {
            for (Path file : late) copyNow(file);
            if (unwanted) throw new IOException("Nobody needs it anymore");
            if (problem != null) throw new IOException(problem);
        }

        /** The rest isn't worth the wait. */
        void drop() {
            unwanted = true;
        }
    }

    private static void copyNow(Path from) {
        Late file = LATE.get(from);
        if (file == null) return;
        synchronized (file) {
            if (file.done) return;
            Path made = null;
            for (Place place : file.places) {
                if (place.copying.unwanted) continue;
                try {
                    if (made == null || !share(made, place.to)) copyOne(from, place.to);
                    made = place.to;
                } catch (IOException | RuntimeException e) {
                    place.copying.problem = e;
                }
            }
            file.done = true;
            LATE.remove(from, file);
        }
    }

    /** Any thread, right before the game writes into one of the files with land in them. */
    public static void beforeWrite(Path file) {
        if (!LATE.isEmpty()) copyNow(file.toAbsolutePath().normalize());
    }

    /** The world's files are about to be other ones. Whatever is still being copied from them would be of two worlds at once. */
    static void dropAll() {
        for (Late file : LATE.values()) {
            synchronized (file) {
                for (Place place : file.places) place.copying.drop();
            }
        }
    }

    /** A copy got its real name. */
    static void moved(Path from, Path to) {
        Long taken = TAKEN.remove(from);
        if (taken != null) TAKEN.put(to, taken);
    }

    /**
     * What's in two places for now, and the world would write into both.
     *
     * @param shared files that didn't have to be copied, because the world still has them just like the save
     * @param kept   files that aren't in the save, and stay what they are
     */
    record Ready(List<String> shared, List<String> kept) {
    }

    /**
     * Gets a saved world ready to take the place of the one that's there, next to it.
     *
     * @param now the files of the one that's there
     */
    static Ready prepare(List<Path> files, List<Path> now, Path saved, Path root, Path in) throws IOException {
        List<String> shared = new ArrayList<>(), kept = new ArrayList<>();
        if (clones) {
            long bytes = needed(files, in);
            if (bytes > 0) checkRoom(in, bytes);
            clone(files, in);
            keepDatabases(now, saved, root, in, kept);
            return new Ready(shared, kept);
        }
        Map<Path, Path> changed = new LinkedHashMap<>();
        long[] bytes = new long[1];
        for (Path file : files) {
            each(file, from -> {
                String name = saved.relativize(from).toString();
                Path live = root.resolve(name), to = in.resolve(name);
                if (Files.isRegularFile(live) && unchanged(live, from, saved) && share(live, to)) {
                    shared.add(name);
                } else {
                    changed.put(from, to);
                    bytes[0] += Files.size(from);
                }
            }, in);
        }
        checkRoom(in, bytes[0]);
        for (Map.Entry<Path, Path> file : changed.entrySet()) Files.copy(file.getKey(), file.getValue(), StandardCopyOption.COPY_ATTRIBUTES);
        keepDatabases(now, saved, root, in, kept);
        return new Ready(shared, kept);
    }

    /** A save has none of the big ones, unless it was made on a Mac. */
    private static void keepDatabases(List<Path> now, Path saved, Path root, Path in, List<String> kept) throws IOException {
        for (Path file : now) {
            each(file, from -> {
                Path base = bigDatabase(from);
                if (base == null || Files.exists(saved.resolve(root.relativize(base).toString()))) return;
                String name = root.relativize(from).toString();
                Path to = in.resolve(name);
                Files.createDirectories(to.getParent());
                if (!share(from, to)) {
                    checkRoom(in, Files.size(from));
                    Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES);
                }
                kept.add(name);
            }, null);
        }
    }

    /** The saved world is in place now, and the one from before is in {@code out}. */
    static void swapped(List<Path> files, Path saved, Path root, Path out, Ready ready) throws IOException {
        for (String name : ready.kept) Files.deleteIfExists(out.resolve(name));
        for (String name : ready.shared) {
            Path old = out.resolve(name);
            Files.delete(old);
            if (!share(saved.resolve(name), old)) Files.copy(saved.resolve(name), old, StandardCopyOption.COPY_ATTRIBUTES);
        }
        // Nothing was written into these files, but they're other ones than before. Only this copy has the same ones. All the
        // small ones go by their date, as always: the game makes those anew, and doesn't say so.
        for (Path file : List.copyOf(WRITTEN.keySet())) if (file.startsWith(root)) written(file);
        for (Path copy : List.copyOf(TAKEN.keySet())) if (!copy.equals(saved)) TAKEN.remove(copy);
        for (Path file : files) {
            each(file, from -> {
                if (isLand(from)) written(root.resolve(saved.relativize(from).toString()));
            }, null);
        }
        TAKEN.put(saved, System.nanoTime());
    }

    private static boolean unchanged(Path live, Path copy, Path of) throws IOException {
        if (!canShare || !Files.isRegularFile(copy)) return false;
        BasicFileAttributes now = Files.readAttributes(live, BasicFileAttributes.class), then = Files.readAttributes(copy, BasicFileAttributes.class);
        if (now.size() < WORTH_IT || now.size() != then.size()) return false;
        Long written = WRITTEN.get(live), taken = TAKEN.get(of);
        // If the game wrote into it, that's what counts. If not, the last one to do so was done with it long ago, and the date is right.
        return written == null ? now.lastModifiedTime().equals(then.lastModifiedTime()) : taken != null && written < taken;
    }

    /**
     * A file the game has open can still have an old date, and so would two very different copies of it. Once the server or the
     * game was started again, they'd look like the same one. So a copy of one of those gets a date of its own.
     */
    private static void copyOne(Path from, Path to) throws IOException {
        Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES);
        if (WRITTEN.containsKey(from)) Files.setLastModifiedTime(to, FileTime.from(Instant.now().plusNanos(ThreadLocalRandom.current().nextInt(10_000) * 100L)));
    }

    /** Two names for one file. Not every disk can do that. */
    private static boolean share(Path file, Path to) {
        if (!canShare) return false;
        try {
            Files.createLink(to, file);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            canShare = false;
            Retake.LOG.info("Saves can't share files on this disk, so each one is a full copy ({})", e.toString());
            return false;
        }
    }

    private static void clone(List<Path> files, Path target) throws IOException {
        if (files.isEmpty()) return;
        List<String> command = new ArrayList<>(List.of("/bin/cp", "-cRp"));
        for (Path p : files) command.add(p.toString());
        command.add(target.toString());
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (process.waitFor() == 0) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Copy interrupted", e);
        }
        for (Path p : children(target)) deleteTree(p);
        for (Path file : files) {
            each(file, from -> Files.copy(from, target.resolve(file.getParent().relativize(from).toString()), StandardCopyOption.COPY_ATTRIBUTES), target);
        }
    }

    private interface Step {
        void take(Path file) throws IOException;
    }

    /** Goes through every file in here, and makes the same folders in {@code target}. */
    private static void each(Path top, Step step, @Nullable Path target) throws IOException {
        List<Path> folders = new ArrayList<>(), all = new ArrayList<>();
        Files.walkFileTree(top, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes about) {
                folders.add(dir);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes about) {
                // Somebody may have put a link to a folder there, which isn't followed.
                (Files.isDirectory(file) ? folders : all).add(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, @Nullable IOException e) throws IOException {
                return e == null ? FileVisitResult.CONTINUE : visitFileFailed(dir, e);
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                if (e instanceof NoSuchFileException) return FileVisitResult.CONTINUE;
                throw e;
            }
        });
        if (target != null) for (Path folder : folders) Files.createDirectories(target.resolve(top.getParent().relativize(folder).toString()));
        for (Path file : all) unlessGone(file, step);
    }

    /** Other mods have files of their own in the world's folder, and some of those only exist for a moment. */
    private static void unlessGone(Path file, Step step) throws IOException {
        for (int tries = 1; ; tries++) {
            try {
                step.take(file);
                return;
            } catch (NoSuchFileException e) {
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return;
                // It's back by now. If it never works, it's something else that's missing.
                if (tries == 5) throw e;
            }
        }
    }

    static List<Path> children(Path dir) throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path p : entries) out.add(p);
        }
        return out;
    }

    /** What can't be deleted, because another program has it open for example, doesn't save the rest. */
    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        TAKEN.keySet().removeIf(copy -> copy.startsWith(dir));
        List<Path> all;
        try (Stream<Path> walk = Files.walk(dir)) {
            all = walk.sorted(Comparator.reverseOrder()).toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        IOException problem = null;
        for (Path p : all) {
            try {
                delete(p);
            } catch (IOException e) {
                if (problem == null) problem = e;
            }
        }
        if (problem != null) throw problem;
    }

    private static void delete(Path p) throws IOException {
        try {
            Files.delete(p);
        } catch (AccessDeniedException e) {
            // Windows doesn't delete what's marked as read-only, and git marks everything it keeps.
            if (!p.toFile().setWritable(true)) throw e;
            Files.delete(p);
        }
    }

    private static final boolean WINDOWS = Util.getOperatingSystem() == Util.OperatingSystem.WINDOWS;
    private static final int RENAME_TRIES = 20;

    /** Windows doesn't rename what a virus scanner or its own search has open, and they look at everything that's new. */
    static void rename(Path from, Path to, CopyOption... how) throws IOException {
        for (int tries = 1; ; tries++) {
            try {
                Files.move(from, to, how);
                return;
            } catch (NoSuchFileException | FileAlreadyExistsException | DirectoryNotEmptyException e) {
                throw e;
            } catch (FileSystemException e) {
                if (!WINDOWS || tries == RENAME_TRIES) throw e;
                LockSupport.parkNanos(50_000_000);
            }
        }
    }

    private static final String ASIDE = "leftover-";

    /** Whatever is left of something that should be gone. It's tried again when the world opens. */
    static boolean isLeftover(String name) {
        return name.matches(ASIDE + "\\d+\\.part");
    }

    private static Path putAside(Path dir) throws IOException {
        Path to;
        int i = 0;
        do to = dir.resolveSibling(ASIDE + i++ + ".part"); while (Files.exists(to));
        rename(dir, to);
        TAKEN.keySet().removeIf(copy -> copy.startsWith(dir));
        return to;
    }

    /** Makes room for something new in the same place, even if not all of the old one can be deleted. */
    static void clear(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try {
            deleteTree(dir);
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't delete all of {}, the rest is in {} now", dir, putAside(dir), e);
        }
    }

    /** Deletes something whole. It gets another name first, so if the game ends halfway nobody takes what's left for all of it. */
    static void discard(Path dir) {
        if (!Files.exists(dir)) return;
        Path now = dir;
        try {
            now = putAside(dir);
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't put {} aside", dir, e);
        }
        deleteQuietly(now);
    }

    static void deleteQuietly(Path dir) {
        try {
            deleteTree(dir);
        } catch (IOException | UncheckedIOException e) {
            Retake.LOG.warn("Couldn't delete {}", dir, e);
        }
    }

    private WorldFiles() {
    }
}
