package com.studiobing.retake.mixin.server;

import com.studiobing.retake.OpenScreen;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.event.GameEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The chest that was open at a save is opened once more, and no sculk sensor may notice. */
@Mixin(ServerWorld.class)
public abstract class ServerWorldMixin {
    @Inject(method = "emitGameEvent(Lnet/minecraft/registry/entry/RegistryEntry;Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/world/event/GameEvent$Emitter;)V",
            at = @At("HEAD"), cancellable = true)
    private void retake$nothingToHear(RegistryEntry<GameEvent> event, Vec3d at, GameEvent.Emitter by, CallbackInfo ci) {
        if (OpenScreen.opening()) ci.cancel();
    }
}
