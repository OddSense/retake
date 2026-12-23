package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Curtain;
import com.studiobing.retake.Retake;
import com.studiobing.retake.Timeline;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The start of every frame, and the freeze: no ticks, no input, and the frame timer held on the saved frame. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Shadow
    private volatile boolean paused;

    @Inject(method = "render", at = @At("HEAD"))
    private void retake$frameStart(boolean tick, CallbackInfo ci) {
        Retake.onFrameStart((MinecraftClient) (Object) this);
    }

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/RenderTickCounter$Dynamic;tick(Z)V"))
    private boolean retake$holdFrameTimer(boolean paused) {
        if (!Timeline.clientFrozen) return paused;
        this.paused = true;
        return true;
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$noTickWhileFrozen(CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.holdsClient()) ci.cancel();
    }
}
