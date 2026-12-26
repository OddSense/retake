package com.studiobing.retake;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.studiobing.retake.state.Place;
import com.studiobing.retake.state.Stance;
import com.studiobing.retake.state.WorldAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

/**
 * Saves kept with the world, in its own folder: {@code retake/<number>/} holds a full copy of the world's files, the
 * picture and a few notes.
 *
 * <p>A seamless rewind needs the running game's own objects, which are gone once the game closes. So a stored save
 * works the plain way: close the world, put its files back, open it again. In a game {@link Curtain} hides that, and on a
 * server {@link Reopen} does it.
 */
public final class StoredSaves {
    private static final String FOLDER = "retake";
    private static final String WORLD = "world";
    private static final String NOTES = "save.json";
    private static final String PICTURE = "picture.png";
    /** Holds the number of the starred save. */
    private static final String STAR = "star.txt";
    /** A first copy of everything, until there's a save. The first one of a big world would take long otherwise. */
    private static final String FIRST = "first";
    /** The world as it was right before the last stored rewind. */
    private static final String BEFORE = "before-rewind";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Retake saves");
        t.setDaemon(true);
        return t;
    });

    /** Copies the big files, which can take as long as it wants to. */
    private static final ExecutorService COPIER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Retake copies");
        t.setDaemon(true);
        return t;
    });

    /** Set from when the first chunk of a save is handed over until {@link WorldFiles} looks after the files. The game leaves them alone until then. */
    private static volatile boolean copying;

    /** What's written next to each copy. */
    private static final class Notes {
        int number;
        String name;
        String madeAt;
        List<String> heldKeys = new ArrayList<>();
        OpenScreen screen;
        Long patternClock;
        Double clock;
        JsonElement sounds;
        Stance stance;
        /** Null for one from before there was this. */
        Map<String, float[]> sky;
        List<Place> places;
        boolean initial;
        String joined;
        /** Everyone who was in the world. */
        List<String> people;
        /** Only on a server. */
        Map<String, Theirs> theirs;
    }

    /** Copying is given up after this long, because nothing can be worth a world that never closes. */
    private static final long MAX_COPY_SECONDS = 180, MAX_PICTURE_MILLIS = 5000, MAX_LAST_PICTURE_MILLIS = 2000;
    /** The world is closing, so nothing more is coming that would be worth waiting for. */
    private static volatile boolean closing;
    /** The save whose files are being copied, and one that took too long. */
    private static volatile @Nullable Save underway, givenUp;
    /** The first copy of everything, while it's being made. */
    private static volatile WorldFiles.@Nullable Copying ahead;
    /** Every save that isn't all on the disk yet. */
    private static final Set<CompletableFuture<Void>> unfinished = ConcurrentHashMap.newKeySet();

    /** Done when the last copy of the world's files is. */
    private static volatile CompletableFuture<Void> copied = CompletableFuture.completedFuture(null);

    private record Waiting(MinecraftServer server, Save save) {
    }

    /** A save on its way to the disk, and the chunks that still have to be handed over. */
    private record Handover(MinecraftServer server, Save save, Set<LevelChunk> chunks) {
    }

    /** Ticks between a save and writing it, so the two don't land in the same tick. */
    private static final int WAIT_TICKS = 2;
    /** How long a later save waits for the one before it before pushing through. */
    private static final int MAX_WAIT_TICKS = 20;
    /** Time per tick spent handing chunks over. A tick has 50 ms and normally uses a small part of it. */
    private static final long SLICE_NANOS = 8_000_000L;

    // Server thread only
    private static final Deque<Waiting> waiting = new ArrayDeque<>();
    private static @Nullable Handover handover;
    private static int waited;
    /** Set while everything except chunks is saved; those are handed over bit by bit. */
    private static volatile boolean skipChunks;

    /** Whether the game has to leave the world's files alone. */
    public static boolean copying() {
        return copying;
    }

    public static boolean skipChunks() {
        return skipChunks;
    }

    /** Waits for a copy in progress. Server thread, before the game writes everything itself. */
    public static void finishCopy() {
        if (!copying) return;
        if (handover != null) handOver(Long.MAX_VALUE);
        if (done(copied)) return;
        givenUp = underway;
        copying = false;
        Retake.LOG.error("Copying the world took too long, so save {} won't be there next time", underway == null ? "" : underway.number);
    }

    private static boolean done(CompletableFuture<Void> what) {
        for (int waited = 0; waited < MAX_COPY_SECONDS; waited++) {
            try {
                what.get(1, TimeUnit.SECONDS);
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ExecutionException e) {
                return false;
            } catch (TimeoutException e) {
                Side.here.stillBusy();
            }
        }
        return false;
    }

    /**
     * The world is closing: everything still being written is finished first, so a save is never lost. Whatever goes wrong
     * with that, the world itself is always saved.
     */
    public static void finishAll(MinecraftServer server) {
        closing = true;
        try {
            while (!waiting.isEmpty()) {
                Waiting next = waiting.poll();
                if (next.server == server) begin(next);
                else next.save.writing.complete(null);
            }
            finishCopy();
            // Nobody asked for that one.
            WorldFiles.Copying first = ahead;
            if (first != null) first.drop();
            else if (!Side.here.hosted() && !unfinished.isEmpty()) writeAhead(server);
            CompletableFuture<Void> all = CompletableFuture.allOf(unfinished.toArray(CompletableFuture[]::new)).thenRunAsync(() -> { }, WRITER)
                    // What was still to be noted about them came in behind that.
                    .thenRunAsync(() -> { }, WRITER);
            if (!done(all)) Retake.LOG.error("The last saves took too long to write");
        } catch (RuntimeException e) {
            Retake.LOG.error("Couldn't finish writing the last saves", e);
        } finally {
            giveUp();
            closing = false;
        }
    }

    /**
     * The first save of a big world can take minutes, and whoever rents out servers just ends one that hasn't stopped by then. So
     * the world itself is written before anything is waited for, and not only after that.
     */
    private static void writeAhead(MinecraftServer server) {
        try {
            server.saveEverything(true, true, true);
        } catch (RuntimeException e) {
            Retake.LOG.error("Couldn't write the world before the last saves", e);
        }
    }

    /** Nothing may keep the game off its files anymore. */
    private static void giveUp() {
        Handover h = handover;
        handover = null;
        if (h != null) h.save.writing.complete(null);
        waiting.forEach(next -> next.save.writing.complete(null));
        waiting.clear();
        skipChunks = false;
        copying = false;
        copied.complete(null);
    }

    /** The world was just opened. */
    static void opened(MinecraftServer server) {
        Path dir = root(server).resolve(FOLDER), part = dir.resolve(FIRST + ".part"), first = dir.resolve(FIRST);
        if (!WorldFiles.needsFirst()) return;
        WRITER.execute(() -> {
            try {
                // Left over if the game ended in the middle of it.
                WorldFiles.clear(part);
                if (lastCopy(dir) != null) return;
                Files.createDirectories(part.resolve(WORLD));
                WorldFiles.Copying copying = WorldFiles.start(worldFiles(root(server)), part.resolve(WORLD), null);
                ahead = copying;
                last = part.resolve(WORLD);
                CompletableFuture<Void> all = new CompletableFuture<>();
                unfinished.add(all);
                COPIER.execute(() -> {
                    Exception problem = problem(copying);
                    WRITER.execute(() -> {
                        ahead = null;
                        try {
                            if (problem != null) throw problem;
                            finished(part, first);
                        } catch (Exception e) {
                            Retake.LOG.info("The world wasn't copied ahead of time, so the first save takes longer ({})", e.toString());
                            drop(part);
                        } finally {
                            unfinished.remove(all);
                            all.complete(null);
                        }
                    });
                });
            } catch (IOException | RuntimeException e) {
                Retake.LOG.warn("Couldn't copy the world ahead of time, so the first save takes longer", e);
                drop(part);
            }
        });
    }

    private static @Nullable Exception problem(WorldFiles.Copying copying) {
        try {
            copying.finish();
            return null;
        } catch (IOException | RuntimeException e) {
            return e;
        }
    }

    /** Only a finished copy gets its real name, so a crash halfway never leaves a broken one in the list. */
    private static void finished(Path part, Path finished) throws IOException {
        // Nothing in the list, or it would have a world in it.
        if (!Files.isRegularFile(world(finished).resolve(LEVEL))) WorldFiles.clear(finished);
        WorldFiles.rename(part, finished);
        WorldFiles.moved(part.resolve(WORLD), finished.resolve(WORLD));
        if (part.resolve(WORLD).equals(last)) last = finished.resolve(WORLD);
    }

    private static void drop(Path part) {
        if (part.resolve(WORLD).equals(last)) last = null;
        WorldFiles.deleteQuietly(part);
    }

    /** The newest copy there is, for the next one to share files with, or null. */
    private static @Nullable Path lastCopy(Path dir) throws IOException {
        if (last != null && last.startsWith(dir) && Files.isDirectory(last)) return last;
        Path newest = null;
        int number = -1;
        if (Files.isDirectory(dir)) {
            for (Path entry : WorldFiles.children(dir)) {
                String name = entry.getFileName().toString();
                if (!name.matches("\\d{1,9}") || Integer.parseInt(name) <= number || !Files.isRegularFile(entry.resolve(WORLD).resolve("level.dat"))) continue;
                number = Integer.parseInt(name);
                newest = entry.resolve(WORLD);
            }
        }
        Path first = dir.resolve(FIRST).resolve(WORLD);
        return newest != null ? newest : Files.isDirectory(first) ? first : null;
    }

    private static volatile @Nullable Path last;

    static Path root(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    // ================================================================ writing

    /*
     * Writing the whole world in one tick is what made a save stutter. Instead, two ticks after the save the small things
     * (players, entities, maps) are written in one go, and the chunks follow a few at a time over the next ticks. A chunk
     * that's about to change is written first, so together the files still show one single moment.
     */

    /** Server thread, right after a save was taken. */
    static void queue(MinecraftServer server, Save save) {
        save.writing = new CompletableFuture<>();
        if (waiting.isEmpty()) waited = -1;
        waiting.add(new Waiting(server, save));
    }

    /** Server thread, end of every tick. */
    public static void tick(MinecraftServer server) {
        if (handover != null) {
            handOver(SLICE_NANOS);
            return;
        }
        if (waiting.isEmpty() || ++waited < WAIT_TICKS) return;
        if (copying && waited < MAX_WAIT_TICKS) return;
        waited = 0;
        begin(waiting.poll());
    }

    /** Before a rewind changes the world: whatever isn't written yet is handed over now. */
    static void beforeRewind() {
        while (!waiting.isEmpty()) begin(waiting.poll());
        if (handover != null) handOver(Long.MAX_VALUE);
    }

    private static void begin(Waiting next) {
        Save save = next.save;
        MinecraftServer server = next.server;
        if (WorldAccess.savingOff(server)) {
            Retake.LOG.info("Save {} is only kept until the server stops, because saving is turned off (/save-on)", save.number);
            save.writing.complete(null);
            Side.here.run(() -> Saves.deleteOld(save));
            return;
        }
        finishCopy();
        long start = System.nanoTime();
        try {
            skipChunks = true;
            try {
                server.saveEverything(true, false, true);
            } finally {
                skipChunks = false;
            }
            Set<UUID> here = new HashSet<>();
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                here.add(player.getUUID());
                Theirs theirs = save.theirs.get(player.getUUID());
                if (theirs != null) theirs.screen = OpenScreen.recount(theirs.screen, player);
                else if (Party.isHost(player.connection)) save.openScreen = OpenScreen.recount(save.openScreen, player);
                else {
                    // A friend in your world. When it's opened again there's nobody but you.
                    OpenScreen open = OpenScreen.recount(null, player);
                    if (open != null) LooseItems.store(server, player.getUUID(), open.loose(server.registryAccess()));
                }
            }
            // Whoever left since then has dropped it.
            save.theirs.forEach((who, theirs) -> {
                if (theirs.screen != null && !here.contains(who)) theirs.screen.forgetLoose();
            });
            if (here.isEmpty() && save.openScreen != null) save.openScreen.forgetLoose();
            Set<LevelChunk> later = new LinkedHashSet<>();
            int now = 0;
            for (LevelChunk chunk : WorldAccess.unwrittenChunks(server)) {
                if (WorldAccess.changesByItself(chunk) || WorldAccess.timerGoesOff(chunk)) {
                    WorldAccess.writeChunk(chunk);
                    now++;
                } else {
                    later.add(chunk);
                }
            }
            copied = new CompletableFuture<>();
            underway = save;
            copying = true;
            handover = new Handover(server, save, later);
            Retake.LOG.info("Save {}: writing took {} ms, {} chunks now and {} over the next ticks", save.number,
                    (System.nanoTime() - start) / 1_000_000, now, later.size());
        } catch (RuntimeException e) {
            Retake.LOG.error("Couldn't write save {} to disk", save.number, e);
            save.writing.complete(null);
        }
    }

    /** A chunk is about to change. Its neighbors go too, because its light reaches into them. */
    public static void beforeChange(ServerLevel world, LevelChunk chunk) {
        Handover h = handover;
        if (h == null || h.chunks.isEmpty() || !world.getServer().isSameThread()) return;
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int z = cz - 1; z <= cz + 1; z++) {
                LevelChunk c = x == cx && z == cz ? chunk : world.getChunkSource().getChunkNow(x, z);
                if (c != null && h.chunks.remove(c)) WorldAccess.writeChunk(c);
            }
        }
    }

    private static void handOver(long nanos) {
        try {
            handOverSome(nanos);
        } catch (RuntimeException e) {
            Retake.LOG.error("Couldn't write save {} to disk", handover == null ? "" : handover.save.number, e);
            giveUp();
        }
    }

    private static void handOverSome(long nanos) {
        Handover h = handover;
        long start = System.nanoTime();
        // Chunks where something is about to happen can't wait for their turn.
        for (LevelChunk chunk : h.chunks.stream().filter(WorldAccess::timerGoesOff).toList()) {
            h.chunks.remove(chunk);
            WorldAccess.writeChunk(chunk);
        }
        Iterator<LevelChunk> it = h.chunks.iterator();
        while (it.hasNext() && System.nanoTime() - start < nanos) {
            LevelChunk chunk = it.next();
            it.remove();
            WorldAccess.writeChunk(chunk);
        }
        if (!h.chunks.isEmpty()) return;
        handover = null;
        copy(h.server, h.save);
    }

    /** Everything is handed over: wait for it to reach the files, then copy those, all off the server thread. */
    private static void copy(MinecraftServer server, Save save) {
        Path root = root(server);
        CompletableFuture<Void> onDisk;
        try {
            onDisk = WorldAccess.filesWritten(server);
        } catch (RuntimeException e) {
            onDisk = CompletableFuture.failedFuture(e);
        }
        CompletableFuture<Void> written = onDisk;
        CompletableFuture<Void> done = copied;
        unfinished.add(save.writing);
        save.writing.whenComplete((v, e) -> unfinished.remove(save.writing));
        Path dir = root.resolve(FOLDER), part = dir.resolve(save.number + ".part");
        WRITER.execute(() -> {
            try {
                WorldFiles.Copying copying;
                try {
                    written.get(60, TimeUnit.SECONDS);
                    WorldFiles.clear(part);
                    Files.createDirectories(part.resolve(WORLD));
                    copying = WorldFiles.start(worldFiles(root), part.resolve(WORLD), lastCopy(dir));
                } finally {
                    if (givenUp != save) StoredSaves.copying = false;
                    done.complete(null);
                }
                if (givenUp == save) copying.drop();
                else last = part.resolve(WORLD);
                COPIER.execute(() -> {
                    Exception problem = problem(copying);
                    if (problem == null) waitForPicture(save);
                    WRITER.execute(() -> finish(save, dir, part, problem));
                });
            } catch (Exception e) {
                finish(save, dir, part, e);
            }
        });
    }

    /** Its files are all there, or something went wrong with them. */
    private static void finish(Save save, Path dir, Path part, @Nullable Exception problem) {
        try {
            if (givenUp == save) throw new IOException("It took too long, and the world went on");
            if (problem != null) throw problem;
            writePicture(save, part);
            writeNotes(save, part);
            Path finished = dir.resolve(String.valueOf(save.number));
            finished(part, finished);
            save.stored = finished;
            WorldFiles.discard(dir.resolve(FIRST));
            Side.here.run(() -> Saves.deleteOld(save));
        } catch (Exception e) {
            Retake.LOG.error("Couldn't write save {} to disk", save.number, e);
            drop(part);
            Side.here.run(() -> Saves.deleteOld(save));
        } finally {
            save.writing.complete(null);
        }
    }

    private static void waitForPicture(Save save) {
        // A server gets it from someone else's game, whenever that's done with it.
        if (save.worldOnly) return;
        long start = System.nanoTime();
        while (!save.picture.isDone() && System.nanoTime() - start < (closing ? MAX_LAST_PICTURE_MILLIS : MAX_PICTURE_MILLIS) * 1_000_000) LockSupport.parkNanos(20_000_000);
    }

    private static void writePicture(Save save, Path dir) throws IOException {
        byte[] png = save.picture.getNow(null);
        if (png != null && png.length > 0) Files.write(dir.resolve(PICTURE), png);
        else if (!save.worldOnly) Retake.LOG.info("Save {} has no picture", save.number);
    }

    private static void writeNotes(Save save, Path dir) throws IOException {
        Notes notes = new Notes();
        notes.number = save.number;
        notes.name = save.name;
        notes.madeAt = save.madeAt.toString();
        notes.heldKeys.addAll(save.heldKeys);
        notes.screen = save.openScreen;
        notes.patternClock = save.patternClock;
        notes.clock = save.clock;
        notes.sounds = save.sounds == null ? null : save.sounds.get();
        notes.stance = save.stance;
        notes.sky = save.sky.isEmpty() ? null : save.sky;
        notes.places = save.places.isEmpty() ? null : save.places;
        notes.initial = save.initial;
        notes.joined = save.joined;
        Set<UUID> people = save.people;
        if (people != null) notes.people = people.stream().map(UUID::toString).sorted().toList();
        if (!save.theirs.isEmpty()) {
            notes.theirs = new TreeMap<>();
            save.theirs.forEach((who, theirs) -> notes.theirs.put(who.toString(), theirs));
        }
        writeWhole(dir.resolve(NOTES), GSON.toJson(notes).getBytes(StandardCharsets.UTF_8));
    }

    /** After a rename, or when a player's game has more to say. Waits its turn behind the save itself if that's still being written. */
    static void updateNotes(Save save) {
        save.writing.whenCompleteAsync((v, e) -> {
            Path dir = save.stored;
            if (dir == null || !Files.isDirectory(dir)) return;
            try {
                if (save.picture.isDone() && !Files.exists(dir.resolve(PICTURE))) writePicture(save, dir);
                writeNotes(save, dir);
            } catch (IOException | RuntimeException ex) {
                Retake.LOG.error("Couldn't write the notes of save {}", save.number, ex);
            }
        }, WRITER);
    }

    static void rememberStar(@Nullable MinecraftServer server, int number) {
        if (server == null) return;
        Path dir = root(server).resolve(FOLDER);
        WRITER.execute(() -> {
            try {
                Files.createDirectories(dir);
                Files.writeString(dir.resolve(STAR), String.valueOf(number));
            } catch (IOException e) {
                Retake.LOG.warn("Couldn't remember the starred save", e);
            }
        });
    }

    /** The number of the starred save, or -1. */
    static int star(MinecraftServer server) {
        Path file = root(server).resolve(FOLDER).resolve(STAR);
        if (!Files.isRegularFile(file)) return -1;
        try {
            return Integer.parseInt(Files.readString(file).strip());
        } catch (IOException | NumberFormatException e) {
            Retake.LOG.warn("Couldn't read {}", file, e);
            return -1;
        }
    }

    static void delete(Save save) {
        save.writing.whenCompleteAsync((v, e) -> {
            if (save.stored != null) WorldFiles.discard(save.stored);
        }, WRITER);
    }

    // ================================================================ reading

    /** Every save stored with this world, oldest first. */
    static List<Save> list(MinecraftServer server) {
        return list(root(server).resolve(FOLDER));
    }

    static List<Save> list(Path dir) {
        List<Save> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                String called = entry.getFileName().toString();
                if (called.matches("\\d+\\.part") || WorldFiles.isLeftover(called)) WorldFiles.deleteQuietly(entry); // never finished, or deleted already
                // Without a world in it nobody could go back to it.
                if (!called.matches("\\d{1,9}") || !Files.isRegularFile(world(entry).resolve(LEVEL))) continue;
                try {
                    Notes notes = notes(entry);
                    Save save = new Save(notes.number);
                    save.name = notes.name;
                    save.madeAt = LocalDateTime.parse(notes.madeAt);
                    save.heldKeys = notes.heldKeys;
                    save.openScreen = notes.screen;
                    save.patternClock = notes.patternClock;
                    save.clock = notes.clock;
                    JsonElement sounds = notes.sounds;
                    save.sounds = sounds == null ? null : () -> sounds;
                    save.stance = notes.stance;
                    if (notes.sky != null) save.sky = notes.sky;
                    if (notes.places != null) save.places = notes.places;
                    save.initial = notes.initial;
                    save.joined = notes.joined;
                    if (notes.people != null) save.people = notes.people.stream().map(UUID::fromString).collect(Collectors.toSet());
                    if (notes.theirs != null) notes.theirs.forEach((who, theirs) -> save.theirs.put(UUID.fromString(who), theirs));
                    save.stored = entry;
                    out.add(save);
                } catch (Exception e) {
                    Retake.LOG.warn("Couldn't read the save in {}", entry, e);
                }
            }
        } catch (IOException e) {
            Retake.LOG.error("Couldn't read the saves in {}", dir, e);
        }
        out.sort(Comparator.comparingInt(s -> s.number));
        return out;
    }

    private static Notes notes(Path entry) throws IOException {
        try {
            Notes notes = GSON.fromJson(Files.readString(entry.resolve(NOTES)), Notes.class);
            if (notes != null && notes.madeAt != null) return notes;
        } catch (IOException | JsonParseException e) {
            Retake.LOG.warn("Couldn't read the notes in {}", entry, e);
        }
        // The power may have gone out while they were written. The world next to them is still a whole one.
        Notes notes = new Notes();
        notes.number = Integer.parseInt(entry.getFileName().toString());
        notes.initial = notes.number == 0;
        notes.madeAt = LocalDateTime.ofInstant(Files.getLastModifiedTime(entry).toInstant(), ZoneId.systemDefault()).toString();
        return notes;
    }

    static void loadPicture(Save save) {
        Path file = save.stored.resolve(PICTURE);
        Util.backgroundExecutor().execute(() -> {
            try {
                if (!Files.exists(file)) return;
                byte[] png = Files.readAllBytes(file);
                // For a friend who's the moderator.
                save.picture.complete(png);
                Side.here.picture(save, png);
            } catch (IOException e) {
                Retake.LOG.warn("Couldn't read {}", file, e);
            }
        });
    }

    // ================================================================ rewinding

    /**
     * Swaps the world's files for a copy of the saved ones. The copy is made first and the swap itself is only renames,
     * so if anything fails the world goes back to exactly what it was. The replaced files are kept until next time.
     *
     * @param running whether the server goes on running. It still has the data packs open then, so those stay
     */
    static void swap(Path root, Path saved, boolean running) throws IOException {
        if (!Files.isRegularFile(saved.resolve("level.dat"))) throw new IOException("No level.dat in " + saved);
        WorldFiles.dropAll();
        repair(root);
        Path dir = root.resolve(FOLDER);
        Path in = dir.resolve(IN);
        Path out = dir.resolve(OUT);
        WorldFiles.clear(in);
        WorldFiles.clear(out);
        Files.createDirectories(in);
        Files.createDirectories(out);
        List<Path> then = worldFiles(saved), now = worldFiles(root);
        List<String> names = now.stream().map(p -> p.getFileName().toString()).toList();
        if (running) {
            then.removeIf(StoredSaves::isPacks);
            now.removeIf(StoredSaves::isPacks);
        }
        WorldFiles.Ready ready = WorldFiles.prepare(then, now, saved, root, in);

        Path sign = dir.resolve(SWAPPING);
        try {
            // The game only lists a world that has this one, so it's never gone. The new one takes its place at the very end.
            writeWhole(out.resolve(LEVEL), Files.readAllBytes(root.resolve(LEVEL)));
            writeWhole(sign, String.join("\n", names).getBytes(StandardCharsets.UTF_8));
            for (Path p : now) if (!isLevel(p)) move(p, out.resolve(p.getFileName()));
            List<Path> coming = WorldFiles.children(in);
            coming.sort(Comparator.comparing(StoredSaves::isLevel));
            for (Path p : coming) move(p, root.resolve(p.getFileName()));
            Files.delete(sign);
        } catch (IOException e) {
            try {
                repair(root);
            } catch (IOException again) {
                e.addSuppressed(again);
            }
            throw e;
        }
        // The swap is done; tidying up can't undo it.
        last = saved;
        try {
            WorldFiles.swapped(then, saved, root, out, ready);
            WorldFiles.clear(in);
            WorldFiles.clear(dir.resolve(BEFORE));
            WorldFiles.rename(out, dir.resolve(BEFORE));
        } catch (IOException e) {
            Retake.LOG.warn("The world from before the rewind is in {}", out, e);
        }
    }

    private static final String IN = "incoming.part", OUT = "outgoing.part", SWAPPING = "swapping.txt", LEVEL = "level.dat", HALF = ".half";
    /** The tests let the game end at one of these. */
    static int movesLeft = Integer.MAX_VALUE;

    private static void move(Path from, Path to) throws IOException {
        if (movesLeft-- == 0) throw new IllegalStateException("The game ended");
        WorldFiles.rename(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Either all of it is there afterwards or nothing, even if the power goes out. */
    private static void writeWhole(Path file, byte[] bytes) throws IOException {
        Path half = file.resolveSibling(file.getFileName() + HALF);
        Files.write(half, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        move(half, file);
    }

    private static boolean isLevel(Path p) {
        return p.getFileName().toString().equals(LEVEL);
    }

    /** Whether the files there are now are half of one world and half of another. */
    static boolean halfway(Path root) {
        return Files.exists(root.resolve(FOLDER).resolve(SWAPPING));
    }

    /**
     * If the game ended in the middle of a swap, or something went wrong in it, the world gets back exactly the files it had
     * before. While that's needed there's a list of what those are. Does nothing otherwise.
     */
    public static void repair(Path root) throws IOException {
        Path dir = root.resolve(FOLDER), sign = dir.resolve(SWAPPING), in = dir.resolve(IN), out = dir.resolve(OUT);
        if (!Files.isRegularFile(sign)) return;
        // Bytes that make no sense mustn't stop the world from opening, so no reading by lines here.
        Set<String> before = new String(Files.readAllBytes(sign), StandardCharsets.UTF_8).lines().collect(Collectors.toSet());
        if (!before.contains(LEVEL)) {
            // Every world has one, so this was never all written, and then nothing has been moved yet.
            Files.delete(sign);
            return;
        }
        // Something that looks after folders may have cleared away an empty one.
        Files.createDirectories(in);
        Files.createDirectories(out);
        for (Path p : worldFiles(root)) {
            // Whatever hadn't been moved yet is still the world's own.
            boolean own = before.contains(p.getFileName().toString()) && !Files.exists(out.resolve(p.getFileName()));
            if (!own && !isLevel(p)) move(p, in.resolve(p.getFileName()));
        }
        for (Path p : WorldFiles.children(out)) move(p, root.resolve(p.getFileName()));
        Files.delete(sign);
        Retake.LOG.warn("Going back to a save was interrupted, so the world is what it was before that");
    }

    // ================================================================ files

    /** Everything that makes up the world, without our own folder and the lock of the running game. */
    private static List<Path> worldFiles(Path root) throws IOException {
        List<Path> out = WorldFiles.children(root);
        out.removeIf(p -> {
            String name = p.getFileName().toString();
            return name.equals(FOLDER) || name.equals("session.lock");
        });
        return out;
    }

    private static boolean isPacks(Path p) {
        return p.getFileName().toString().equals("datapacks");
    }

    /** Whether a save's files can take the place of the world. If not, it stays open and nothing happens. */
    static boolean fits(MinecraftServer server, Save save) {
        try {
            Path saved = world(save.stored);
            return WorldFiles.fits(worldFiles(saved), saved, root(server));
        } catch (IOException | UncheckedIOException e) {
            Retake.LOG.error("Can't go back to save {}", save.number, e);
            return false;
        }
    }

    /** The files of the world in a save's folder. */
    static Path world(Path stored) {
        return stored.resolve(WORLD);
    }

    private StoredSaves() {
    }
}
