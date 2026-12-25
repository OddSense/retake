package com.studiobing.retake.mixin.client;

import com.mojang.datafixers.util.Either;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.UUID;
import net.minecraft.client.waypoints.ClientWaypointManager;
import net.minecraft.world.waypoints.TrackedWaypoint;

/** The game closes the world if someone on the locator bar moves who it hasn't heard of yet. That's no reason to. */
@Mixin(ClientWaypointManager.class)
public abstract class ClientWaypointHandlerMixin {
    @Shadow
    @Final
    private Map<Either<UUID, String>, TrackedWaypoint> waypoints;

    @Inject(method = "updateWaypoint", at = @At("HEAD"), cancellable = true)
    private void retake$whoIsThat(TrackedWaypoint waypoint, CallbackInfo ci) {
        if (!waypoints.containsKey(waypoint.id())) ci.cancel();
    }
}
