package com.studiobing.retake.state;

import net.minecraft.block.BedBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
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
        List<ServerPlayerEntity> players = new ArrayList<>(server.getPlayerManager().getPlayerList());
        players.sort(Comparator.comparingInt(Place::seat));
        List<Place> out = new ArrayList<>();
        for (ServerPlayerEntity player : players) {
            Place place = new Place();
            place.who = player.getUuidAsString();
            Entity ride = player.getVehicle();
            BlockPos bed = player.getSleepingPosition().orElse(null);
            if (ride != null && !player.getRootVehicle().hasPlayerRider()) place.ride = ride.getUuidAsString();
            else if (bed != null) {
                place.bed = new int[]{bed.getX(), bed.getY(), bed.getZ()};
                place.asleep = player.getSleepTimer();
            } else continue;
            out.add(place);
        }
        return out;
    }

    private static int seat(ServerPlayerEntity player) {
        Entity ride = player.getVehicle();
        return ride == null ? 0 : ride.getPassengerList().indexOf(player);
    }

    /** Server thread, in a world that was just read and still stands still. */
    void back(MinecraftServer server) {
        ServerPlayerEntity player = who == null ? null : server.getPlayerManager().getPlayer(UUID.fromString(who));
        if (player == null || player.hasVehicle() || player.isSleeping()) return;
        ServerWorld world = player.getEntityWorld();
        if (ride != null) {
            Entity there = world.getEntity(UUID.fromString(ride));
            if (there != null) player.startRiding(there, true, false);
        } else if (bed != null && bed.length == 3) {
            BlockPos pos = new BlockPos(bed[0], bed[1], bed[2]);
            BlockState state = world.getBlockState(pos);
            if (!(state.getBlock() instanceof BedBlock)) return;
            // Nothing next to it may notice, because back then it already was like this.
            world.setBlockState(pos, state.with(BedBlock.OCCUPIED, true), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
            player.setPose(EntityPose.SLEEPING);
            player.setPosition(pos.getX() + 0.5, pos.getY() + 0.6875, pos.getZ() + 0.5);
            player.setSleepingPosition(pos);
            player.setVelocity(Vec3d.ZERO);
            player.sleepTimer = asleep;
            // Or everyone would read how many are asleep.
            world.sleepManager.update(world.getPlayers());
        }
    }
}
