package com.studiobing.retake;

import java.io.IOException;
import java.lang.reflect.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;

/**
 * A made up world on the disk that's written into all the time, by two threads like the game's own ones. Again and again it's
 * copied without holding those up for longer than it takes to say so, and sometimes the next copy is asked for while the last
 * one is still being made. Each copy has to be exactly what the world was when it was asked for, for good: no matter what's
 * written later, what's deleted, or how often the world goes back to one of them. Everything a disk can't do is tried too.
 */
public class FilesTest {
    static int wrong, checks;
    static synchronized void check(boolean good, String what) { checks++; if (!good && wrong++ < 12) System.out.println("WRONG " + what); }

    static Path root, dir;
    /** The game's side of it: files open for writing, and nobody else may write into them at the same time. */
    static final java.util.concurrent.locks.ReentrantReadWriteLock GAME = new java.util.concurrent.locks.ReentrantReadWriteLock(true);
    static volatile boolean stop, windows;
    static volatile Exception writers;
    /** Written into, and it only shows in their dates once they're closed. */
    static final Set<Path> open = ConcurrentHashMap.newKeySet();
    static void close() throws IOException { for (Path p : open) Files.setLastModifiedTime(p, FileTime.fromMillis(System.currentTimeMillis() + ++ticks * 10L)); open.clear(); }
    static long ticks;
    static int writes;

    static Map<String, Integer> now(Path world) throws IOException {
        Map<String, Integer> out = new TreeMap<>();
        try (Stream<Path> all = Files.walk(world)) {
            for (Path p : all.filter(Files::isRegularFile).toList()) {
                String name = world.relativize(p).toString(); if (name.startsWith("retake")) continue;
                out.put(name, Arrays.hashCode(Files.readAllBytes(p)));
            }
        }
        return out;
    }

    static void write(Random r) throws IOException {
        GAME.readLock().lock();
        try {
            if (r.nextInt(12) == 0) {
                // Statistics of someone who has played a lot. They're made anew too, and are often just as long as before.
                Path to = root.resolve("stats/" + r.nextInt(3) + ".json"), part = to.resolveSibling(to.getFileName() + "." + Thread.currentThread().threadId());
                byte[] b = new byte[70 * 1024]; r.nextBytes(b); Files.write(part, b); synchronized (("small" + to).intern()) { Files.move(part, to, StandardCopyOption.REPLACE_EXISTING); }
            } else if (r.nextInt(3) == 0) {
                // A small file is made anew and put in the place of the old one.
                Path to = root.resolve(r.nextInt(8) == 0 ? "level.dat" : "playerdata/" + r.nextInt(12) + ".dat"), part = to.resolveSibling(to.getFileName() + "." + Thread.currentThread().threadId());
                byte[] b = new byte[100 + r.nextInt(3000)]; r.nextBytes(b); Files.write(part, b); synchronized (("small" + to).intern()) { Files.move(part, to, StandardCopyOption.REPLACE_EXISTING); }
            } else {
                int one = r.nextInt(r.nextInt(4) == 0 ? 26 : 5); Path file = root.resolve((one % 3 == 0 ? "DIM-1/" : "") + "region/r." + one + ".mca");
                synchronized (("region" + one).intern()) {
                    boolean there = Files.exists(file); FileTime old = there ? Files.getLastModifiedTime(file) : null;
                    try (FileChannel c = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                        WorldFiles.beforeWrite(file);
                        byte[] b = new byte[4096]; r.nextBytes(b); int at = r.nextInt(there && r.nextInt(5) > 0 ? (int) Math.max(1, c.size() / 4096) : 120) * 4096;
                        c.write(ByteBuffer.wrap(b), at);
                        WorldFiles.written(file);
                        // There's a second place in every file, and the two always belong together.
                        c.write(ByteBuffer.wrap(b, 0, 16), 0);
                    }
                    if (windows && there) { Files.setLastModifiedTime(file, old); open.add(file); }
                }
            }
            synchronized (FilesTest.class) { writes++; }
        } finally {
            GAME.readLock().unlock();
        }
    }

    record Copy(Path place, Map<String, Integer> was, WorldFiles.Copying copying, long asked) { }

    static long longest, copied;
    static Copy copy(int number, Path before) throws IOException {
        Path part = dir.resolve(number + ".part"); Files.createDirectories(part.resolve("world"));
        long start = System.nanoTime();
        GAME.writeLock().lock();
        try {
            Map<String, Integer> was = now(root); long asked = System.nanoTime();
            WorldFiles.Copying c = WorldFiles.start(files(root), part.resolve("world"), before);
            longest = Math.max(longest, System.nanoTime() - asked);
            return new Copy(part, was, c, start);
        } finally {
            GAME.writeLock().unlock();
        }
    }
    static List<Path> files(Path world) throws IOException { List<Path> all = WorldFiles.children(world); all.removeIf(p -> p.endsWith("retake")); return all; }

    static void session(int seed, boolean canShare) throws Exception {
        Random r = new Random(seed); windows = r.nextBoolean(); String now = "session " + seed + (windows ? ", dates don't say so" : "") + (canShare ? "" : ", nothing shared") + ": ";
        open.clear(); root = Files.createTempDirectory("retake-files").toAbsolutePath().normalize(); dir = root.resolve("retake");
        for (String d : new String[]{"region", "DIM-1/region", "playerdata", "stats", "retake"}) Files.createDirectories(root.resolve(d));
        Files.write(root.resolve("level.dat"), new byte[]{1});
        for (int i = 0; i < 26; i++) { byte[] b = new byte[4096 * (4 + r.nextInt(100))]; r.nextBytes(b); Files.write(root.resolve((i % 3 == 0 ? "DIM-1/" : "") + "region/r." + i + ".mca"), b); }
        field("canShare").set(null, canShare);
        Map<Integer, Copy> kept = new TreeMap<>(); Path last = null; int number = 0;
        ExecutorService copier = Executors.newSingleThreadExecutor();
        for (int visit = 0; visit < 3; visit++) {
            // Someone looked at the world without this mod in between, or the game was closed and opened again.
            if (r.nextBoolean()) { close(); ((Map<?, ?>) field("WRITTEN").get(null)).clear(); ((Map<?, ?>) field("TAKEN").get(null)).clear(); if (r.nextBoolean()) last = kept.isEmpty() ? null : lastOf(kept).place.resolve("world"); }
            stop = false; writers = null;
            List<Thread> game = new ArrayList<>(); for (int k = 0; k < 2; k++) { Random own = new Random(seed * 31L + visit * 7L + k); Thread t = new Thread(() -> { try { while (!stop) { write(own); if (own.nextInt(3) == 0) Thread.sleep(own.nextInt(3)); } } catch (Exception e) { writers = e; } }); game.add(t); t.start(); }
            List<Copy> open = new ArrayList<>(); List<Future<?>> waiting = new ArrayList<>(); List<Integer> numbers = new ArrayList<>();
            for (int k = 0; k < 6; k++) {
                Copy c = copy(++number, last); last = c.place.resolve("world");
                boolean dropped = r.nextInt(6) == 0; if (dropped) c.copying.drop();
                open.add(c); numbers.add(dropped ? -number : number);
                waiting.add(copier.submit(() -> { try { if (r.nextInt(3) == 0) Thread.sleep(2); c.copying.finish(); return null; } catch (IOException e) { return e; } }));
                // Sometimes the next one comes before the last one is done.
                if (r.nextInt(3) == 0) continue;
                Thread.sleep(r.nextInt(12));
                last = settle(open, waiting, numbers, kept, now, last, r);
            }
            last = settle(open, waiting, numbers, kept, now, last, r);
            stop = true; for (Thread t : game) t.join(); close(); check(writers == null, now + "the game couldn't write: " + writers);
            check(((Map<?, ?>) field("LATE").get(null)).isEmpty(), now + "something is still to be copied");
            for (var e : kept.entrySet()) check(now(e.getValue().place.resolve("world")).equals(e.getValue().was), now + "copy " + e.getKey() + " isn't what it was" + differ(e.getValue()));
            // The world goes back to one of them, and is written into again after that.
            if (kept.isEmpty()) continue;
            Copy to = List.copyOf(kept.values()).get(r.nextInt(kept.size())); Map<String, Integer> before = now(root);
            // The game ends somewhere in the middle of going back. The next time the world is opened, it's what it was before.
            for (int k = 0; k < 3; k++) {
                StoredSaves.movesLeft = r.nextInt(12); boolean ended = false;
                try { StoredSaves.swap(root, to.place.resolve("world"), r.nextBoolean()); } catch (IllegalStateException e) { ended = true; }
                if (!ended) { StoredSaves.movesLeft = Integer.MAX_VALUE; before = now(root); break; }
                if (StoredSaves.halfway(root)) ends++; check(Files.exists(root.resolve("level.dat")), now + "the game wouldn't find the world anymore");
                // And then it ends again while that's being put right.
                StoredSaves.movesLeft = r.nextInt(12);
                try { StoredSaves.repair(root); } catch (IllegalStateException e) { again++; check(Files.exists(root.resolve("level.dat")), now + "the game wouldn't find the world anymore, the second time"); StoredSaves.movesLeft = Integer.MAX_VALUE; StoredSaves.repair(root); }
                StoredSaves.movesLeft = Integer.MAX_VALUE; check(!StoredSaves.halfway(root) && now(root).equals(before), now + "the world isn't what it was before the game ended");
            }
            // The list of the world's files is empty, cut off or nonsense, or it's all there but the folders next to it are gone.
            for (int k = 0; k < 4; k++) {
                Path sign = dir.resolve("swapping.txt"); byte[] junk = new byte[40]; r.nextBytes(junk);
                Files.write(sign, k == 0 ? new byte[0] : k == 1 ? junk : k == 2 ? "region\nplayerda".getBytes() : String.join("\n", names(root)).getBytes());
                WorldFiles.deleteTree(dir.resolve("incoming.part")); if (r.nextBoolean()) WorldFiles.deleteTree(dir.resolve("outgoing.part")); else { WorldFiles.deleteTree(dir.resolve("outgoing.part")); Files.createDirectories(dir.resolve("outgoing.part")); }
                StoredSaves.repair(root); torn++; check(!StoredSaves.halfway(root) && now(root).equals(before), now + "a broken list of files broke the world");
            }
            // A copy that takes too long isn't waited for. What's in the world after this isn't what it was a copy of.
            Copy half = r.nextBoolean() ? copy(++number, last) : null;
            StoredSaves.swap(root, to.place.resolve("world"), false); swaps++;
            if (half != null) { boolean there = true; try { half.copying.finish(); } catch (IOException e) { there = false; halves++; } check(!there || now(half.place.resolve("world")).equals(half.was), now + "a copy is of two worlds"); WorldFiles.deleteTree(half.place); }
            check(now(root).equals(to.was), now + "the world isn't what it was at the copy");
            check(now(dir.resolve("before-rewind")).equals(before), now + "the world from before isn't there");
            last = to.place.resolve("world");
            for (int k = 0; k < 40; k++) write(r);
            if (r.nextBoolean()) close();
            for (var e : kept.entrySet()) check(now(e.getValue().place.resolve("world")).equals(e.getValue().was), now + "copy " + e.getKey() + " changed with the world" + differ(e.getValue()));
        }
        copier.shutdown();
        try (Stream<Path> all = Files.walk(dir)) { for (Path p : all.filter(p -> p.toString().endsWith(".mca")).toList()) { copied++; if ((int) Files.getAttribute(p, "unix:nlink") > 1) shared++; } }
        WorldFiles.deleteTree(root);
    }
    static int swaps, dropped, halves, ends, again, torn;
    static java.util.List<String> names(Path root) throws IOException { try (Stream<Path> all = Files.list(root)) { return all.map(p -> p.getFileName().toString()).filter(n -> !n.equals("retake") && !n.equals("session.lock")).toList(); } }
    static long shared;
    static String differ(Copy c) throws IOException { Map<String, Integer> is = now(c.place.resolve("world")); List<String> l = new ArrayList<>(); for (String s : new TreeSet<>(c.was.keySet())) if (!Objects.equals(is.get(s), c.was.get(s))) l.add(s); return ": " + l; }
    static Copy lastOf(Map<Integer, Copy> kept) { Copy c = null; for (Copy x : kept.values()) c = x; return c; }

    /** The copies that were asked for are done, and get their real names. Some old ones go. */
    static Path settle(List<Copy> open, List<Future<?>> waiting, List<Integer> numbers, Map<Integer, Copy> kept, String now, Path last, Random r) throws Exception {
        for (int i = 0; i < open.size(); i++) {
            Copy c = open.get(i); int n = numbers.get(i); Object problem = waiting.get(i).get();
            check((problem != null) == n < 0, now + "copy " + n + ": " + problem);
            if (n < 0) { if (last.equals(c.place.resolve("world"))) last = null; WorldFiles.deleteTree(c.place); dropped++; continue; }
            Path to = dir.resolve(String.valueOf(n)); Files.move(c.place, to); WorldFiles.moved(c.place.resolve("world"), to.resolve("world"));
            if (last != null && last.equals(c.place.resolve("world"))) last = to.resolve("world");
            kept.put(n, new Copy(to, c.was, null, c.asked));
        }
        open.clear(); waiting.clear(); numbers.clear();
        while (kept.size() > 5) { int n = List.copyOf(kept.keySet()).get(r.nextInt(3)); Path p = kept.remove(n).place; if (last != null && last.startsWith(p)) last = null; WorldFiles.deleteTree(p); }
        return last;
    }
    /** Something in the world can't be deleted, notes are gone, and the game ended while a save was being deleted. */
    static void stuck() throws Exception {
        root = Files.createTempDirectory("stuck").toRealPath(); dir = root.resolve("retake"); Path locked = Path.of("datapacks/mine/.git/objects/ab/cdef");
        for (int n = 0; n <= 5; n++) {
            Path world = n == 0 ? root : dir.resolve(n + "/world");
            for (String file : List.of("level.dat", "region/r.0.0.mca", "playerdata/you.dat", locked.toString())) { Path p = world.resolve(file); Files.createDirectories(p.getParent()); Files.writeString(p, file + n); }
            if (n > 0) Files.writeString(dir.resolve(n + "/save.json"), n == 2 ? "" : n == 3 ? "\0\0\0\0" : "{\"number\":" + n + ",\"madeAt\":\"2026-12-25T10:00:00\"}");
            if (n == 0 || n == 5) lock(world.resolve(locked), true);
        }
        Files.delete(dir.resolve("4/world/level.dat"));
        check(numbers().equals(List.of(1, 2, 3, 5)), "the list is " + numbers());
        for (int i = 0; i < 6; i++) {
            Files.writeString(root.resolve("region/r.0.0.mca"), "now"); StoredSaves.swap(root, dir.resolve("5/world"), false);
            check(Files.readString(root.resolve("region/r.0.0.mca")).equals("region/r.0.0.mca5"), "the world didn't go back, time " + i);
            check(Files.readString(dir.resolve("before-rewind/region/r.0.0.mca")).equals("now"), "the world from before isn't there, time " + i);
            if (!Files.getFileAttributeView(root.resolve(locked), java.nio.file.attribute.BasicFileAttributeView.class).readAttributes().isRegularFile()) check(false, "it's gone"); lock(root.resolve(locked), true);
        }
        WorldFiles.discard(dir.resolve("5")); check(!Files.exists(dir.resolve("5")) && numbers().equals(List.of(1, 2, 3)), "a save that can't be deleted is still in the list: " + numbers());
        // Its number is taken by a folder with no world in it.
        Files.createDirectories(dir.resolve("4.part/world")); Files.writeString(dir.resolve("4.part/world/level.dat"), "new"); Files.writeString(dir.resolve("4.part/save.json"), "{\"number\":4,\"madeAt\":\"2026-12-25T10:00:00\"}");
        Method done = StoredSaves.class.getDeclaredMethod("finished", Path.class, Path.class); done.setAccessible(true); done.invoke(null, dir.resolve("4.part"), dir.resolve("4"));
        check(numbers().equals(List.of(1, 2, 3, 4)), "the new save isn't in the list: " + numbers());
        try (Stream<Path> all = Files.walk(root)) { for (Path p : all.filter(p -> p.endsWith(locked)).toList()) lock(p, false); }
        numbers(); try (Stream<Path> all = Files.list(dir)) { check(all.noneMatch(p -> p.getFileName().toString().startsWith("leftover")), "leftovers stay for good"); }
        WorldFiles.deleteTree(root);
    }
    /** Some mods keep files in the world that only exist for a moment. Everything else still has to be copied, and nothing may go wrong. */
    static void fleeting() throws Exception {
        Path world = Files.createTempDirectory("fleeting").toRealPath(), from = Files.createDirectories(world.resolve("data")); boolean was = field("clones").getBoolean(null); field("clones").setBoolean(null, false);
        for (int i = 0; i < 40; i++) Files.writeString(from.resolve("map_" + i + ".dat"), "x".repeat(i)); boolean[] over = {false}; int[] made = {0};
        Thread other = new Thread(() -> { while (!over[0]) for (int i = 0; i < 40; i++) try { Path p = from.resolve("mod" + i + "/db-journal"); Files.createDirectories(p.getParent()); Files.writeString(p, "y"); Files.delete(p); Files.delete(p.getParent()); made[0]++; } catch (IOException e) { throw new RuntimeException(e); } }); other.start();
        for (int i = 0; i < 1500; i++) {
            Path to = Files.createDirectories(world.resolve("copy" + i));
            try { WorldFiles.start(List.of(from), to, i == 0 ? null : world.resolve("copy" + (i - 1))).finish(); } catch (Exception e) { check(false, "something that's gone stopped the copy: " + e); }
            for (int k = 0; k < 40; k++) check(Files.exists(to.resolve("data/map_" + k + ".dat")), "a file is missing");
        }
        over[0] = true; other.join(); check(made[0] > 500, "too few came and went: " + made[0]); field("clones").setBoolean(null, was); WorldFiles.deleteTree(world);
    }
    /** A mod's big database isn't in a save, and stays what it is when the world goes back, together with what's next to it. Smaller ones and other big files are in it. */
    static void databases() throws Exception {
        boolean was = field("clones").getBoolean(null); byte[] sign = "SQLite format 3\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII); int back = 0, cut = 0;
        for (int round = 0; round < 12; round++) {
            boolean mac = round % 4 == 3; field("clones").setBoolean(null, false); field("canShare").setBoolean(null, round % 4 != 2);
            root = Files.createTempDirectory("databases").toRealPath(); dir = root.resolve("retake"); Path save = Files.createDirectories(dir.resolve("1/world"));
            Path big = root.resolve("data/far.sqlite"), beside = root.resolve("data/far.sqlite-wal"), small = root.resolve("data/small.sqlite"), other = root.resolve("data/other.bin"), top = root.resolve("who.db"), land = root.resolve("region/r.0.0.mca");
            for (Path p : List.of(big, small, other, land)) Files.createDirectories(p.getParent()); long huge = 70L << 20;
            for (Path p : List.of(big, small, top)) Files.write(p, sign); for (Path p : List.of(big, other, top)) try (FileChannel c = FileChannel.open(p, StandardOpenOption.WRITE, StandardOpenOption.CREATE)) { c.write(ByteBuffer.wrap(new byte[]{7}), huge); }
            Files.writeString(beside, "then"); Files.writeString(land, "then"); Files.writeString(root.resolve("level.dat"), "then"); Files.writeString(root.resolve("data/small.sqlite-wal"), "then");
            List<Path> all; try (Stream<Path> s = Files.list(root)) { all = s.filter(p -> !p.equals(dir)).toList(); } WorldFiles.start(all, save, null).finish();
            for (String name : List.of("data/far.sqlite", "data/far.sqlite-wal", "who.db")) check(!Files.exists(save.resolve(name)), name + " is in a save");
            for (String name : List.of("data/small.sqlite", "data/small.sqlite-wal", "data/other.bin", "region/r.0.0.mca", "level.dat")) check(Files.exists(save.resolve(name)), name + " isn't in a save");
            // The world goes on, and then back. Now and then the game ends in the middle of that.
            try (FileChannel c = FileChannel.open(big, StandardOpenOption.WRITE)) { c.write(ByteBuffer.wrap(new byte[]{9}), huge); } Files.writeString(beside, "now"); Files.writeString(land, "now"); Files.writeString(root.resolve("data/small.sqlite-wal"), "now"); Files.writeString(root.resolve("level.dat"), "now");
            field("clones").setBoolean(null, mac); boolean ended = false; if (round % 2 == 1 || round % 4 == 0) { StoredSaves.movesLeft = round; try { StoredSaves.swap(root, save, false); } catch (IllegalStateException e) { ended = true; cut++; } StoredSaves.movesLeft = Integer.MAX_VALUE; }
            if (ended) { StoredSaves.repair(root); check(Files.readString(land).equals(StoredSaves.halfway(root) ? "" : "now"), "the world isn't what it was"); check(Files.size(big) == huge + 1 && Files.readString(beside).equals("now"), "the database is gone after a swap that was cut short"); }
            for (int i = 0; i < 2; i++) {
                StoredSaves.swap(root, save, i == 1); back++; byte[] end = new byte[1]; try (FileChannel c = FileChannel.open(big)) { c.read(ByteBuffer.wrap(end), huge); }
                check(end[0] == 9 && Files.readString(beside).equals("now") && Files.exists(top), "the database isn't what it was"); check(Files.readString(land).equals("then") && Files.readString(root.resolve("data/small.sqlite-wal")).equals("then"), "the rest of the world didn't go back");
                check(!Files.exists(dir.resolve("before-rewind/data/far.sqlite")) && !Files.exists(dir.resolve("before-rewind/who.db")), "the world before still has the database, and it would be written into"); check(Files.exists(dir.resolve("before-rewind/data/other.bin")), "the world before misses something");
            }
            WorldFiles.deleteTree(root);
        }
        field("clones").setBoolean(null, was); field("canShare").setBoolean(null, true); System.out.println("DRYDATABASES " + back + " times back, " + cut + " cut short");
    }
    static List<Integer> numbers() { return StoredSaves.list(dir).stream().map(s -> s.number).toList(); }
    static void lock(Path p, boolean on) throws Exception { new ProcessBuilder("/usr/bin/chflags", on ? "uchg" : "nouchg", p.toString()).start().waitFor(); }
    static Field field(String name) throws Exception { Field f = WorldFiles.class.getDeclaredField(name); f.setAccessible(true); return f; }

    /** However busy the computer is with other things. */
    static boolean enough() { return shared > 100 && swaps > 20 && dropped > 10 && halves > 5 && ends > 20 && again > 5; }

    public static void main(String[] a) throws Exception {
        field("clones").set(null, false);
        stuck(); fleeting(); databases();
        long start = System.nanoTime(); int sessions = 0;
        for (; sessions < 60 && System.nanoTime() - start < (enough() ? 25_000_000_000L : 150_000_000_000L) && wrong < 50; sessions++) session(sessions, sessions % 7 != 6);
        check(enough(), "too few tried: " + shared + " shared, " + swaps + " swaps, " + dropped + " dropped, " + halves + " halves, " + ends + " ends, " + again + " again");
        System.out.printf(Locale.US, "DRYFILES %d wrong of %d checks in %d sessions: %d writes meanwhile, %d times back, %d copies given up, %d cut short, the game ended %d times in a swap and %d times right after, %d broken lists, %d of %d big files shared, the game waited %.0f ms at most%n", wrong, checks, sessions, writes, swaps, dropped, halves, ends, again, torn, shared, copied, longest / 1e6);
        System.exit(0);
    }
}
