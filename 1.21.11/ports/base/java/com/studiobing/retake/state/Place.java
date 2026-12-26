package com.studiobing.retake.state;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Where someone was that the world's files forget. The game only writes down what you ride if no other player is on it, and
 * whoever was in bed is standing next to it when they come back. These fields are what's in the save's notes.
 */
public final class Place {
    private @Nullable String who, ride;
    private int @Nullable [] bed;
    private int asleep;

    /** Server thread, at a save. Those who share a ride are in the order they sit in. */
    public static List<Place> all(MinecraftServer server) {
        List<ServerPlayer> players = new ArrayList<>(server.getPlayerList().getPlayers());
        players.sort(Comparator.comparingInt(Place::seat));
        List<Place> out = new ArrayList<>();
        for (ServerPlayer player : players) {
            Place place = new Place();
            place.who = player.getStringUUID();
            Entity ride = player.getVehicle();
            BlockPos bed = player.getSleepingPos().orElse(null);
            if (ride != null && !player.getRootVehicle().hasExactlyOnePlayerPassenger()) place.ride = ride.getStringUUID();
            else if (bed != null) {
                place.bed = new int[]{bed.getX(), bed.getY(), bed.getZ()};
                place.asleep = player.getSleepTimer();
            } else continue;
            out.add(place);
        }
        return out;
    }

    private static int seat(ServerPlayer player) {
        Entity ride = player.getVehicle();
        return ride == null ? 0 : ride.getPassengers().indexOf(player);
    }

    /** Server thread, in a world that was just read and still stands still. */
    void back(MinecraftServer server) {
        ServerPlayer player = who == null ? null : server.getPlayerList().getPlayer(UUID.fromString(who));
        if (player == null || player.isPassenger() || player.isSleeping()) return;
        ServerLevel world = player.level();
        if (ride != null) {
            Entity there = world.getEntity(UUID.fromString(ride));
            if (there != null) player.startRiding(there, true, false);
        } else if (bed != null && bed.length == 3) {
            BlockPos pos = new BlockPos(bed[0], bed[1], bed[2]);
            BlockState state = world.getBlockState(pos);
            if (!(state.getBlock() instanceof BedBlock)) return;
            // Nothing next to it may notice, because back then it already was like this.
            world.setBlock(pos, state.setValue(BedBlock.OCCUPIED, true), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            player.setPose(Pose.SLEEPING);
            player.setPos(pos.getX() + 0.5, pos.getY() + 0.6875, pos.getZ() + 0.5);
            player.setSleepingPos(pos);
            player.setDeltaMovement(Vec3.ZERO);
            player.sleepCounter = asleep;
            // Or everyone would read how many are asleep.
            world.DEEPSLATE_BRICKS.update(world.players());
        }
    }
}
