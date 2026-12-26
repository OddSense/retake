package com.studiobing.retake;

import com.studiobing.retake.state.FirstTicks;
import com.studiobing.retake.state.KeepLoaded;
import com.studiobing.retake.state.WorldAccess;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Prediction;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Going back to a save from before the server was started. The running world has no copy of its own of that, there's only the
 * folder with its files. In a game the world is closed and opened again for it (see {@link Curtain}). Here that would mean
 * starting the whole server again, with everyone thrown out. So it's done inside of the running one, and everyone's game waits
 * behind the save's picture.
 *
 * <p>The game has a way to send players back to where they were before they came in, meant for changing servers' settings. That's
 * where they are while there's no world. Once it's there again it stands still until everyone sees it, and then the running
 * world makes its own copy. From then on, going back to this save is seamless.
 *
 * <p>Server thread.
 */
public final class Reopen {
    private enum Stage {
        /** Not in use. */
        DOWN,
        /** There's no world right now. */
        CLOSED,
        /** The world stands still while everyone comes back in. */
        RETURNING,
        /** Whatever screens were open at the save are being opened again. */
        SETTLING,
        /** The world runs, but everyone still sees the picture (see {@link FirstTicks}). */
        WAKING
    }

    private static final long MAX_LEAVING_NANOS = 10_000_000_000L, MAX_RETURNING_NANOS = 60_000_000_000L, MAX_SETTLING_NANOS = 3_000_000_000L;
    private static final int MOST_NOTES = 250_000;

    private static volatile Stage stage = Stage.DOWN;
    private static int ticksLeft;
    private static long since;
    private static int number;
    private static @Nullable Save target;
    private static @Nullable UUID moderator;
    /** They had slow motion on. */
    private static boolean slow;
    /** Everyone who was in the world and is on their way back. */
    private static final Set<Connection> returning = new LinkedHashSet<>();
    /** Whoever wasn't back when the world went on. */
    private static final Set<Connection> late = new LinkedHashSet<>();
    private static final Map<Connection, UUID> names = new HashMap<>();
    /** Whose game knows that it's over. */
    private static final Set<Connection> told = new HashSet<>();
    /** What was in the open screens of those who aren't back yet. */
    private static final Map<UUID, OpenScreen> owed = new HashMap<>();
    /** Someone had turned saving off with a command, and it stays that way. */
    private static boolean savingOff;

    static boolean on() {
        return stage != Stage.DOWN;
    }

    /** Whether players' own ticks wait, too. */
    static boolean holds() {
        return on();
    }

    /** Whoever is being put into the world right now. */
    private static @Nullable Connection entering;

    public static void enters(@Nullable Connection connection) {
        entering = connection;
    }

    /** Whether nobody should hear that someone left or came in, because nobody really did. */
    public static boolean silent() {
        return stage == Stage.CLOSED || stage == Stage.RETURNING && returning.contains(entering);
    }

    /** Whoever was the moderator before, once they're back. */
    static Party.@Nullable Guest moderator(List<Party.Guest> here) {
        if (moderator == null) return null;
        for (Party.Guest friend : here) if (friend.person.id().equals(moderator)) return friend;
        return null;
    }

    static void start(MinecraftServer server, Save save, boolean stay) {
        long start = System.nanoTime();
        if (!StoredSaves.fits(server, save)) return;
        number = save.number;
        Path stored = save.stored;
        // Someone may have come in this very moment.
        Party.tick(server);
        Party.sendAway(save);
        Party.sendAwaySilent();
        // While everyone still has their screens open.
        StoredSaves.beforeRewind();
        UUID who = Moderator.id();
        boolean slowed = SlowMotion.on();
        stage = Stage.CLOSED;
        sendOut(server, save, stay);
        boolean swapped;
        try (SignsOfLife life = new SignsOfLife(server, List.copyOf(returning))) {
            swapped = swap(server, stored);
        } catch (IOException | RuntimeException e) {
            // Without a world there's nothing left to run. The files are fine, whichever ones they are.
            Retake.LOG.error("Couldn't open the world again, so the server stops. It can just be started again", e);
            stage = Stage.DOWN;
            server.halt(false);
            return;
        }
        moderator = who;
        slow = slowed;
        if (swapped) Saves.goTo(number);
        Side.here.opened(server);
        target = swapped ? Saves.numbered(number) : null;
        server.tickRateManager().setFrozen(true);
        stage = Stage.RETURNING;
        since = System.nanoTime();
        for (Connection connection : returning) {
            if (connection.isConnected() && connection.getPacketListener() instanceof ServerConfigurationPacketListenerImpl handler) handler.startConfiguration();
        }
        Retake.LOG.info("The world was opened again at save {} after {} ms", number, (since - start) / 1_000_000);
    }

    /** Closes the world and opens it again with the save's files. Returns whether they are, or it's the world as it was. */
    private static boolean swap(MinecraftServer server, Path stored) throws IOException {
        boolean closed = false, swapped = false;
        try {
            StoredSaves.finishAll(server);
            OnServer.clear();
            KeepLoaded.forget();
            closed = true;
            close(server);
            wait(server, CompletableFuture.runAsync(() -> {
                try {
                    StoredSaves.swap(StoredSaves.root(server), StoredSaves.world(stored), true);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, Util.ioPool()));
            swapped = true;
        } catch (IOException | RuntimeException e) {
            Retake.LOG.error("Couldn't go back to save {}, the world is left as it was", number, e);
        }
        if (closed) open(server, swapped);
        return swapped;
    }

    /**
     * All of this can take a while in a big world, and it's one single tick. A server ends itself if one takes a minute, and
     * a connection is given up after 30 silent seconds. So for that long, something else says that everything is fine.
     */
    private static final class SignsOfLife implements AutoCloseable {
        private static final int EVERY_MILLIS = 1000, BEATS = 5;
        private final Thread thread;

        SignsOfLife(MinecraftServer server, List<Connection> waiting) {
            thread = new Thread(() -> {
                for (int i = 0; !Thread.currentThread().isInterrupted(); i++) {
                    WorldAccess.setTickStartTimeNanos(server, Util.getNanos());
                    if (i % BEATS == 0) for (Connection connection : waiting) if (connection.isConnected() && isOut(connection)) connection.send(Signal.BEAT.ping(0));
                    try {
                        Thread.sleep(EVERY_MILLIS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "Retake signs of life");
            thread.setDaemon(true);
            thread.start();
        }

        @Override
        public void close() {
            thread.interrupt();
            boolean interrupted = false;
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    /** Everyone's game puts the picture up and leaves the world, but not the server. */
    private static void sendOut(MinecraftServer server, Save save, boolean stay) {
        returning.clear();
        late.clear();
        names.clear();
        told.clear();
        owed.clear();
        for (Connection connection : List.copyOf(server.getConnection().getConnections())) {
            // Whoever is halfway in would end up in a world that's gone.
            if (connection.getPacketListener() instanceof ServerConfigurationPacketListenerImpl handler) handler.disconnect(Party.beforeJoining());
        }
        byte[] picture = Pictures.small(save.picture.getNow(new byte[0]));
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            Theirs theirs = save.theirs.get(player.getUUID());
            String notes = theirs == null ? "" : theirs.tell();
            player.connection.send(new ClientboundCustomPayloadPacket(new Wire.Reopening(number, stay, notes.length() > MOST_NOTES ? "" : notes, picture)));
            returning.add(WorldAccess.connection(player.connection));
            names.put(WorldAccess.connection(player.connection), player.getUUID());
            player.connection.switchToConfig();
        }
        long until = System.nanoTime() + MAX_LEAVING_NANOS;
        while (System.nanoTime() < until && !returning.stream().allMatch(Reopen::isOut)) idle(server);
        for (Connection connection : List.copyOf(returning)) {
            if (connection.getPacketListener() instanceof ServerConfigurationPacketListenerImpl) continue;
            // They're gone, or as good as. The game would only notice once the other world is there, and write what they have now into it.
            connection.disconnect(Component.translatable("disconnect.timeout"));
            server.getConnection().getConnections().remove(connection);
            returning.remove(connection);
        }
    }

    private static boolean isOut(Connection connection) {
        return !connection.isConnected() || connection.getPacketListener() instanceof ServerConfigurationPacketListenerImpl;
    }

    /** Nothing else happens on this thread meanwhile, so what mustn't stop has to be done here. */
    private static void idle(MinecraftServer server) {
        // Or it looks like it crashed.
        WorldAccess.setTickStartTimeNanos(server, Util.getNanos());
        for (Connection connection : returning) {
            if (connection.isConnected() && connection.getPacketListener() instanceof ServerConfigurationPacketListenerImpl) connection.tick();
        }
        try {
            Thread.sleep(20);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void wait(MinecraftServer server, CompletableFuture<Void> what) {
        while (!what.isDone() && !Thread.currentThread().isInterrupted()) idle(server);
        what.join();
    }

    /** The same the game does when a server stops. */
    private static void close(MinecraftServer server) throws IOException {
        savingOff = WorldAccess.savingOff(server);
        for (ServerLevel world : server.getAllLevels()) world.noSave = false;
        while (WorldAccess.stillWriting(server)) WorldAccess.closeChunks(server);
        server.saveAllChunks(true, true, false);
        for (ServerLevel world : server.getAllLevels()) {
            ServerLevelEvents.UNLOAD.invoker().onLevelUnload(server, world);
            world.close();
        }
        WorldAccess.forgetWorlds(server);
    }

    /** And what it does when one starts. */
    private static void open(MinecraftServer server, boolean other) throws IOException {
        if (StoredSaves.halfway(StoredSaves.root(server))) throw new IOException("Not all of the world's files are back yet, which the next start tries again");
        if (other) WorldAccess.readProperties(server);
        WorldAccess.loadWorlds(server);
        if (savingOff) for (ServerLevel world : server.getAllLevels()) world.noSave = true;
    }

    /** End of every tick. */
    static void tick(MinecraftServer server) {
        tellLate();
        if (stage == Stage.WAKING && --ticksLeft <= 0) {
            FirstTicks.finish(server);
            server.tickRateManager().setFrozen(false);
            WorldAccess.startStopwatches(server);
            if (target != null && Saves.all.contains(target)) OnServer.copyAgain(target);
            if (slow && moderator != null && moderator.equals(Moderator.id())) SlowMotion.again();
            clear();
        }
        if (stage != Stage.RETURNING && stage != Stage.SETTLING) return;
        returning.removeIf(connection -> !connection.isConnected());
        List<Party.Guest> back = Party.met().stream().filter(friend -> returning.contains(connection(friend))).toList();
        boolean all = back.size() == returning.size() && back.stream().allMatch(friend -> friend.ready);
        long waited = System.nanoTime() - since;
        if (!all && waited < (stage == Stage.RETURNING ? MAX_RETURNING_NANOS : MAX_SETTLING_NANOS)) return;
        if (stage == Stage.RETURNING) {
            for (Party.Guest friend : back) {
                friend.ready = false;
                Theirs theirs = target == null ? null : target.theirs.get(friend.person.id());
                ServerPlayer player = ((ServerGamePacketListenerImpl) friend.listener).player;
                if (theirs != null && theirs.screen != null) theirs.screen.reopen(player);
                friend.send(new ClientboundCustomPayloadPacket(Wire.Reopening.OVER));
                told.add(connection(friend));
            }
            if (target != null) target.theirs.forEach((who, theirs) -> {
                if (theirs.screen == null || back.stream().anyMatch(friend -> friend.person.id().equals(who))) return;
                if (server.getPlayerList().getPlayer(who) == null && returning.stream().anyMatch(connection -> connection.isConnected() && who.equals(names.get(connection)))) owed.put(who, theirs.screen);
                else handOver(server, who, theirs.screen);
            });
            stage = Stage.SETTLING;
            since = System.nanoTime();
            return;
        }
        for (Party.Guest friend : back) {
            friend.ready = true;
            // Someone who only came back during the last seconds still has to hear it.
            if (told.contains(connection(friend))) returning.remove(connection(friend));
        }
        late.addAll(returning);
        stage = Stage.WAKING;
        ticksLeft = FirstTicks.COUNT;
        FirstTicks.begin(server, target == null ? null : target.sky, target == null ? List.of() : target.places);
    }

    /** They took so long that everyone else went on, and their game is still behind the picture. */
    private static void tellLate() {
        if (late.isEmpty()) return;
        late.removeIf(connection -> !connection.isConnected());
        for (Party.Guest friend : Party.met()) if (late.remove(connection(friend))) friend.send(new ClientboundCustomPayloadPacket(Wire.Reopening.OVER));
    }

    /** Whether they've been in the world all along. */
    static boolean returns(ServerPlayer player) {
        Connection connection = WorldAccess.connection(player.connection);
        return returning.contains(connection) || late.contains(connection);
    }

    /** Right when someone comes in, before it's noted what they have. */
    static void arrives(ServerPlayer player) {
        OpenScreen had = owed.remove(player.getUUID());
        if (had != null) handOver(player.level().getServer(), player.getUUID(), had);
    }

    /** The server stops, so nobody comes back for what was in their open screen anymore. */
    static void closing(MinecraftServer server) {
        if (stage == Stage.RETURNING && target != null) target.theirs.forEach((who, theirs) -> {
            if (theirs.screen != null) handOver(server, who, theirs.screen);
        });
        owed.forEach((who, had) -> handOver(server, who, had));
        owed.clear();
    }

    /** Into their inventory if they're in the world, and otherwise into their file. */
    private static void handOver(MinecraftServer server, UUID who, OpenScreen had) {
        List<ItemStack> items = had.loose(server.registryAccess());
        ServerPlayer player = server.getPlayerList().getPlayer(who);
        if (player == null) LooseItems.store(server, who, items);
        else for (ItemStack stack : items) player.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
    }

    private static Connection connection(Party.Guest friend) {
        return WorldAccess.connection((ServerGamePacketListenerImpl) friend.listener);
    }

    static void clear() {
        stage = Stage.DOWN;
        target = null;
        moderator = null;
        returning.clear();
    }

    private Reopen() {
    }
}
