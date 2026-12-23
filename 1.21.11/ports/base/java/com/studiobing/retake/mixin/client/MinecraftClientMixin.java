package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Curtain;
import com.studiobing.retake.Retake;
import com.studiobing.retake.Timeline;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The start of every frame, and the freeze: no ticks, no input, and the frame timer held on the saved frame. */
@Mixin(Minecraft.class)
public abstract class MinecraftClientMixin {
    @Shadow
    private volatile boolean pause;

    @Inject(method = "runTick", at = @At("HEAD"))
    private void retake$frameStart(boolean tick, CallbackInfo ci) {
        Retake.onFrameStart((Minecraft) (Object) this);
    }

    @ModifyArg(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/DeltaTracker$Timer;updatePauseState(Z)V"))
    private boolean retake$holdFrameTimer(boolean paused) {
        if (!Timeline.clientFrozen) return paused;
        this.pause = true;
        return true;
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$noTickWhileFrozen(CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.holdsClient()) ci.cancel();
    }
}
