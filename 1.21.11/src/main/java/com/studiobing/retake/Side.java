package com.studiobing.retake;

import com.studiobing.retake.state.ServerState;
import com.studiobing.retake.state.WorldAccess;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.network.PacketApplyBatcher;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * The program all of this happens in. Usually that's a game: there's a player with a screen, and maybe the world is in there
 * too (see {@link InGame}). A server has only the world, and none of the classes a screen needs (see {@link OnServer}).
 *
 * <p>So whatever both of them run asks here, and never a game's classes themselves: just looking at one of those would crash a
 * server.
 */
public abstract class Side {
    /** A server's, until a game says otherwise right when it starts. */
    public static Side here = new OnServer();

    /** Stops the world's ticks. Set and cleared by whoever is rewinding it, read on the server thread. */
    public static volatile boolean frozen;

    // ================================================================ around the world's ticks, on the server thread

    /** Before everything a tick does. Returns whether there is one, or everything waits for the next. */
    public abstract boolean beforeTick(MinecraftServer server);

    public abstract void afterTick(MinecraftServer server);

    /** Whether the world stands still for a menu. Its connections go on. */
    public boolean stands() {
        return false;
    }

    /** Whether hunger, effects and the like wait too. The game's own way to hold a world still leaves players out. */
    public boolean holdsPlayers() {
        return false;
    }

    /** Something a player did is about to be handled. */
    public abstract void handles(PacketListener from, Packet<?> packet);

    /** The world was just opened, and hasn't had a tick yet. */
    public void opened(MinecraftServer server) {
    }

    /** The world is about to write everything down and close, and once it has. */
    public void closing(MinecraftServer server) {
    }

    public void closed(MinecraftServer server) {
    }

    /**
     * Server thread: the world was put back to a save, and now it goes on from there.
     *
     * @param nanos    the moment that takes the place of the save's own one, on the game's clock
     * @param onScreen the chunks the host's game has
     */
    static void goOn(MinecraftServer server, Save save, long nanos, LongSet onScreen) {
        PacketApplyBatcher waiting = server.getPacketApplyBatcher();
        Party.clear(WorldAccess.entries(waiting));
        for (Save.Pending p : save.toServer) if (Party.isHost(p.listener())) WorldAccess.add(waiting, p.listener(), p.packet());
        WorldAccess.setTickStartTimeNanos(server, nanos + save.serverTickDelayNanos);
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) WorldAccess.freshKeepAlive(p.networkHandler, Party.isHost(p.networkHandler));
        stayAwake(server);
        WorldAccess.shiftStopwatches(server, (nanos - save.moment()) / 1_000_000);
        ServerState.restorePlaces(server, save);
        Party.goOn(save);
        save.server.tellDistances(server);
        save.server.sendMissingChunks(server, onScreen);
        save.server.introduce(server);
        save.tellOperators(server);
        ServerState.showUnseen();
        ServerState.restoreOrder(server, save);
        frozen = false;
        Party.chatGoesOn();
    }

    /** Nobody gets thrown out for doing nothing while nothing could be done, or for what a save remembers of when they last did. */
    static void stayAwake(MinecraftServer server) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) player.updateLastActionTime();
    }

    // ================================================================ messages to your game

    /** Whether the game has to stop here and leave the rest for the next frame. */
    public boolean stopsAt(Packet<?> packet) {
        return false;
    }

    /** Whether this message is dealt with here. */
    public boolean takes(Packet<?> packet) {
        return false;
    }

    /** Any thread: something the host's game wants yours to know. */
    void hear(CustomPayload fromHost) {
    }

    // ================================================================ whose world it is

    /** Whether the world, if there is one, belongs to a player in this very game. */
    abstract boolean hosted();

    abstract @Nullable MinecraftServer server();

    /** The player whose game this is. */
    abstract @Nullable ServerPlayerEntity you(MinecraftServer server);

    /** Any thread: a friend's game said something that could let the world go on. */
    void wake() {
    }

    /** The world's thread has been waiting for a while, and still is. */
    public void stillBusy() {
        // Or they'd think that the connection is gone.
        Party.onFrame(true);
    }

    /** Any thread: a part of something a friend's game was asked for. */
    void receive(PacketListener from, Wire.Parcel parcel) {
    }

    /** Server thread: this friend's game has copied itself for the save. */
    void copied(Party.Guest friend, Save save) {
    }

    // ================================================================ the list of saves

    /** Runs something on the thread the list belongs to. */
    abstract void run(Runnable what);

    /** {@code /retake check}. There's nothing to look at without a game. */
    void check() {
    }

    /** Whether the world's files are being swapped for one of the saves right now. */
    abstract boolean swapping();

    /** Passes something on if the world is someone else's. Returns whether it is. */
    boolean order(Wire.Ask what, int number, String text) {
        return false;
    }

    /** What the game's clock says, in ticks. A rewind sets it back. */
    abstract double clock();

    /** The picture of a save was just read. */
    void picture(Save save, byte[] png) {
    }

    /** Nobody looks at the picture of this save anymore. */
    void dropPicture(Save save) {
    }

    /** This save isn't in the list anymore, but your game may still need it. */
    void unlisted(Save save) {
    }
}
