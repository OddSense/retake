package com.studiobing.retake;

import com.studiobing.retake.state.Journals;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** Retake in a game, where there's a player with a screen, and maybe the world as well. */
final class InGame extends Side {
    /** The world only notices that you've left in a tick of its own. Waiting for a game that's gone, it would never close. */
    @Override
    public boolean beforeTick(MinecraftServer server) {
        if (frozen && left(server)) frozen = false;
        return !frozen;
    }

    /** The game lets go of its world first, and only then waits for it to close. */
    private static boolean left(MinecraftServer server) {
        return Minecraft.getInstance().getSingleplayerServer() != server;
    }

    @Override
    public void afterTick(MinecraftServer server) {
        if (!(server instanceof IntegratedServer own) || left(server)) return;
        Timeline.onServerTickEnd(own);
        Checker.onServerTick(own);
        StoredSaves.tick(own);
    }

    @Override
    public boolean holdsPlayers() {
        return Curtain.holdsPlayers();
    }

    @Override
    public void opened(MinecraftServer server) {
        frozen = false;
        Curtain.onServerStarted(server);
    }

    /** Whatever is left by now would keep all of the world in memory. */
    @Override
    public void closed(MinecraftServer server) {
        for (Save save : List.copyOf(Saves.active)) save.release();
        Saves.active.clear();
        Party.clear();
        Journals.started();
    }

    @Override
    public void handles(PacketListener from, Packet<?> packet) {
        Timeline.onServerApply(from, packet);
    }

    @Override
    public boolean stopsAt(Packet<?> packet) {
        return Timeline.holdAtMarker(packet) || Follower.stopsAt(packet);
    }

    @Override
    public boolean takes(Packet<?> packet) {
        return Follower.takes(packet);
    }

    @Override
    void hear(CustomPacketPayload fromHost) {
        Remote.hear(fromHost);
    }

    @Override
    boolean hosted() {
        return true;
    }

    @Override
    @Nullable MinecraftServer server() {
        return Minecraft.getInstance().getSingleplayerServer();
    }

    @Override
    @Nullable ServerPlayer you(MinecraftServer server) {
        return server.getPlayerList().getPlayer(Minecraft.getInstance().getUser().getProfileId());
    }

    @Override
    void run(Runnable what) {
        Minecraft.getInstance().execute(what);
    }

    @Override
    void check() {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> Checker.start(client));
    }

    @Override
    boolean swapping() {
        return Curtain.up();
    }

    @Override
    boolean order(Wire.Ask what, int number, String text) {
        if (!Remote.on()) return false;
        Remote.send(what, number, text);
        return true;
    }

    @Override
    double clock() {
        return GameClock.read(Minecraft.getInstance());
    }

    @Override
    void picture(Save save, byte[] png) {
        Thumbnails.receive(Minecraft.getInstance(), save, png);
    }

    @Override
    void dropPicture(Save save) {
        Thumbnails.drop(save);
    }

    /** Your game's own copies are let go of only when the host says so (see {@link Follower}). */
    @Override
    void unlisted(Save save) {
        if (!Follower.keeps(save)) Thumbnails.drop(save);
    }
}
