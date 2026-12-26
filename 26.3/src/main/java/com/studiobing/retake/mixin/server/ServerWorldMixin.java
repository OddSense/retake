package com.studiobing.retake.mixin.server;

import com.studiobing.retake.OpenScreen;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The chest that was open at a save is opened once more, and no sculk sensor may notice. */
@Mixin(ServerLevel.class)
public abstract class ServerWorldMixin {
    @Inject(method = "gameEvent(Lnet/minecraft/core/Holder;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/gameevent/GameEvent$Context;)V",
            at = @At("HEAD"), cancellable = true)
    private void retake$nothingToHear(Holder<GameEvent> event, Vec3 at, GameEvent.Context by, CallbackInfo ci) {
        if (OpenScreen.opening()) ci.cancel();
    }
}
