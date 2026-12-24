package com.studiobing.retake;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.SoundNotes;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Saves kept with the world, in its own folder: {@code retake/<number>/} holds a full copy of the world's files, the
 * picture and a few notes.
 *
 * <p>A seamless rewind needs the running game's own objects, which are gone once the game closes. So a stored save
 * works the plain way: close the world, put its files back, open it again. {@link Curtain} hides that.
 */
public final class StoredSaves {
    private static final String FOLDER = "retake";
    private static final String WORLD = "world";
    private static final String NOTES = "save.json";
    private static final String PICTURE = "picture.png";
    /** Holds the number of the starred save. */
    private static final String STAR = "star.txt";
    /** The world as it was right before the last stored rewind. */
    private static final String BEFORE = "before-rewind";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Retake saves");
        t.setDaemon(true);
        return t;
    });

    /** Set while the world's files are being copied. The game leaves its files alone until then. */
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
        SoundNotes sounds;
        boolean initial;
    }

    /** Done when the last copy of the world's files is. */
    private static volatile CompletableFuture<Void> copied = CompletableFuture.completedFuture(null);

    private record Waiting(IntegratedServer server, Save save) {
    }

    /** A save on its way to the disk, and the chunks that still have to be handed over. */
    private record Handover(IntegratedServer server, Save save, Set<LevelChunk> chunks) {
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
    private static boolean skipChunks;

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
        copied.join();
    }

    /** Leaving the world: everything still being written is finished first, so a save is never lost. */
    public static void finishAll(MinecraftServer server) {
        while (!waiting.isEmpty()) {
            Waiting next = waiting.poll();
            if (next.server == server) begin(next);
            else next.save.writing.complete(null);
        }
        finishCopy();
        CompletableFuture.runAsync(() -> { }, WRITER).join();
    }

    static Path root(IntegratedServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    // ================================================================ writing

    /*
     * Writing the whole world in one tick is what made a save stutter. Instead, two ticks after the save the small things
     * (players, entities, maps) are written in one go, and the chunks follow a few at a time over the next ticks. A chunk
     * that's about to change is written first, so together the files still show one single moment.
     */

    /** Server thread, right after a save was taken. */
    static void queue(IntegratedServer server, Save save) {
        save.writing = new CompletableFuture<>();
        if (waiting.isEmpty()) waited = -1;
        waiting.add(new Waiting(server, save));
    }

    /** Server thread, end of every tick. */
    public static void tick(IntegratedServer server) {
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
        IntegratedServer server = next.server;
        finishCopy();
        long start = System.nanoTime();
        try {
            skipChunks = true;
            try {
                server.saveEverything(true, false, true);
            } finally {
                skipChunks = false;
            }
            Set<LevelChunk> later = new LinkedHashSet<>();
            int now = 0;
            for (LevelChunk chunk : Access.unwrittenChunks(server)) {
                if (Access.changesByItself(chunk) || Access.timerGoesOff(chunk)) {
                    Access.writeChunk(chunk);
                    now++;
                } else {
                    later.add(chunk);
                }
            }
            copied = new CompletableFuture<>();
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
                if (c != null && h.chunks.remove(c)) Access.writeChunk(c);
            }
        }
    }

    private static void handOver(long nanos) {
        Handover h = handover;
        long start = System.nanoTime();
        // Chunks where something is about to happen can't wait for their turn.
        for (LevelChunk chunk : h.chunks.stream().filter(Access::timerGoesOff).toList()) {
            h.chunks.remove(chunk);
            Access.writeChunk(chunk);
        }
        Iterator<LevelChunk> it = h.chunks.iterator();
        while (it.hasNext() && System.nanoTime() - start < nanos) {
            LevelChunk chunk = it.next();
            it.remove();
            Access.writeChunk(chunk);
        }
        if (!h.chunks.isEmpty()) return;
        handover = null;
        copy(h.server, h.save);
    }

    /** Everything is handed over: wait for it to reach the files, then copy those, all off the server thread. */
    private static void copy(IntegratedServer server, Save save) {
        Path root = root(server);
        CompletableFuture<Void> onDisk;
        try {
            onDisk = Access.filesWritten(server);
        } catch (RuntimeException e) {
            onDisk = CompletableFuture.failedFuture(e);
        }
        CompletableFuture<Void> written = onDisk;
        CompletableFuture<Void> done = copied;
        WRITER.execute(() -> {
            Path dir = root.resolve(FOLDER);
            Path part = dir.resolve(save.number + ".part");
            try {
                try {
                    written.get(60, TimeUnit.SECONDS);
                    deleteTree(part);
                    Files.createDirectories(part.resolve(WORLD));
                    copyInto(worldFiles(root), part.resolve(WORLD));
                } finally {
                    copying = false;
                    done.complete(null);
                }
                try {
                    Files.write(part.resolve(PICTURE), save.picture.get(3, TimeUnit.SECONDS));
                } catch (Exception e) {
                    Retake.LOG.warn("Save {} has no picture", save.number);
                }
                writeNotes(save, part);
                // Only a finished save gets its real name, so a crash halfway never leaves a broken one in the list.
                Path finished = dir.resolve(String.valueOf(save.number));
                Files.move(part, finished);
                save.stored = finished;
                Minecraft.getInstance().execute(() -> Saves.deleteOld(save));
            } catch (Exception e) {
                Retake.LOG.error("Couldn't write save {} to disk", save.number, e);
                deleteQuietly(part);
            } finally {
                save.writing.complete(null);
            }
        });
    }

    private static void writeNotes(Save save, Path dir) throws IOException {
        Notes notes = new Notes();
        notes.number = save.number;
        notes.name = save.name;
        notes.madeAt = save.madeAt.toString();
        for (KeyMapping key : save.heldKeys) notes.heldKeys.add(key.getName());
        notes.screen = save.openScreen;
        notes.patternClock = save.patternClock;
        notes.clock = save.clock;
        notes.sounds = save.sounds == null ? null : save.sounds.finished();
        notes.initial = save.initial;
        // Written next to the old notes and then swapped in, so the notes are never half written.
        Path fresh = dir.resolve(NOTES + ".part");
        Files.writeString(fresh, GSON.toJson(notes));
        Files.move(fresh, dir.resolve(NOTES), StandardCopyOption.REPLACE_EXISTING);
    }

    /** After a rename. Waits its turn behind the save itself if that's still being written. */
    static void updateNotes(Save save) {
        save.writing.whenCompleteAsync((v, e) -> {
            Path dir = save.stored;
            if (dir == null || !Files.isDirectory(dir)) return;
            try {
                writeNotes(save, dir);
            } catch (IOException ex) {
                Retake.LOG.error("Couldn't rename save {}", save.number, ex);
            }
        }, WRITER);
    }

    static void rememberStar(Minecraft client, int number) {
        IntegratedServer server = client.getSingleplayerServer();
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
    static int star(IntegratedServer server) {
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
            if (save.stored != null) deleteQuietly(save.stored);
        }, WRITER);
    }

    // ================================================================ reading

    /** Every save stored with this world, oldest first. */
    static List<Save> list(IntegratedServer server) {
        List<Save> out = new ArrayList<>();
        Path dir = root(server).resolve(FOLDER);
        if (!Files.isDirectory(dir)) return out;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                if (entry.getFileName().toString().matches("\\d+\\.part")) deleteQuietly(entry); // never finished
                if (!entry.getFileName().toString().matches("\\d+")) continue;
                try {
                    Notes notes = GSON.fromJson(Files.readString(entry.resolve(NOTES)), Notes.class);
                    Save save = new Save(notes.number);
                    save.name = notes.name;
                    save.madeAt = LocalDateTime.parse(notes.madeAt);
                    save.heldKeys = HeldKeys.byId(notes.heldKeys);
                    save.openScreen = notes.screen;
                    save.patternClock = notes.patternClock;
                    save.clock = notes.clock;
                    save.sounds = notes.sounds;
                    save.initial = notes.initial;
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

    static void loadPicture(Minecraft client, Save save) {
        Path file = save.stored.resolve(PICTURE);
        Util.backgroundExecutor().execute(() -> {
            try {
                if (Files.exists(file)) Thumbnails.show(client, save, Files.readAllBytes(file));
            } catch (IOException e) {
                Retake.LOG.warn("Couldn't read {}", file, e);
            }
        });
    }

    // ================================================================ rewinding

    /** Render thread. Closes the world, puts the saved files in place and opens it again. */
    static boolean rewind(Minecraft client, Save save) {
        IntegratedServer server = client.getSingleplayerServer();
        Path stored = save.stored;
        if (server == null || stored == null || client.level == null) return false;
        Path root = root(server);
        int number = save.number;
        client.level.disconnect(Component.translatable("retake.rewinding"));
        client.disconnect(new GenericMessageScreen(Component.translatable("retake.rewinding")), false);
        boolean swapped = false;
        try {
            swap(root, stored.resolve(WORLD));
            Saves.goTo(number);
            swapped = true;
        } catch (IOException | UncheckedIOException e) {
            Retake.LOG.error("Couldn't rewind to save {}, the world was left as it was", number, e);
        }
        client.createWorldOpenFlows().openWorld(root.getFileName().toString(), () -> client.gui.setScreen(new TitleScreen()));
        return swapped;
    }

    /**
     * Swaps the world's files for a copy of the saved ones. The copy is made first and the swap itself is only renames,
     * so if anything fails the world goes back to exactly what it was. The replaced files are kept until next time.
     */
    static void swap(Path root, Path saved) throws IOException {
        if (!Files.isRegularFile(saved.resolve("level.dat"))) throw new IOException("No level.dat in " + saved);
        Path dir = root.resolve(FOLDER);
        Path in = dir.resolve("incoming.part");
        Path out = dir.resolve("outgoing.part");
        deleteTree(in);
        deleteTree(out);
        Files.createDirectories(in);
        Files.createDirectories(out);
        copyInto(children(saved), in);

        List<Path> movedOut = new ArrayList<>();
        List<Path> movedIn = new ArrayList<>();
        try {
            for (Path p : worldFiles(root)) {
                Files.move(p, out.resolve(p.getFileName()));
                movedOut.add(p);
            }
            for (Path p : children(in)) {
                Path to = root.resolve(p.getFileName());
                Files.move(p, to);
                movedIn.add(to);
            }
        } catch (IOException e) {
            for (Path p : movedIn) Files.move(p, in.resolve(p.getFileName()));
            for (Path p : movedOut) Files.move(out.resolve(p.getFileName()), p);
            throw e;
        }
        // The swap is done; tidying up can't undo it.
        try {
            deleteTree(in);
            deleteTree(dir.resolve(BEFORE));
            Files.move(out, dir.resolve(BEFORE));
        } catch (IOException e) {
            Retake.LOG.warn("The world from before the rewind is in {}", out, e);
        }
    }

    // ================================================================ files

    /** Everything that makes up the world, without our own folder and the lock of the running game. */
    private static List<Path> worldFiles(Path root) throws IOException {
        List<Path> out = children(root);
        out.removeIf(p -> {
            String name = p.getFileName().toString();
            return name.equals(FOLDER) || name.equals("session.lock");
        });
        return out;
    }

    private static List<Path> children(Path dir) throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path p : entries) out.add(p);
        }
        return out;
    }

    /** On a Mac, copies share their space with the original until one of them changes, so they're instant and small. */
    private static void copyInto(List<Path> files, Path target) throws IOException {
        if (files.isEmpty()) return;
        if (Util.getPlatform() == Util.OS.OSX) {
            List<String> command = new ArrayList<>(List.of("/bin/cp", "-cRp"));
            for (Path p : files) command.add(p.toString());
            command.add(target.toString());
            try {
                Process process = new ProcessBuilder(command).redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                if (process.waitFor() == 0) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Copy interrupted", e);
            }
            for (Path p : children(target)) deleteTree(p);
        }
        for (Path p : files) {
            try (Stream<Path> walk = Files.walk(p)) {
                for (Path from : (Iterable<Path>) walk::iterator) {
                    Path to = target.resolve(p.getParent().relativize(from).toString());
                    if (Files.isDirectory(from)) Files.createDirectories(to);
                    else Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        List<Path> all;
        try (Stream<Path> walk = Files.walk(dir)) {
            all = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path p : all) Files.delete(p);
    }

    private static void deleteQuietly(Path dir) {
        try {
            deleteTree(dir);
        } catch (IOException | UncheckedIOException e) {
            Retake.LOG.warn("Couldn't delete {}", dir, e);
        }
    }

    private StoredSaves() {
    }
}
