package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.Retake;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.Timeline;
import net.minecraft.client.MinecraftClient;
import org.objectweb.asm.Opcodes;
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
        if (!Timeline.clientFrozen) {
            MenuHold.onClock((MinecraftClient) (Object) this, paused);
            return paused;
        }
        this.paused = true;
        return true;
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/MinecraftClient;fpsCounter:I", opcode = Opcodes.GETFIELD, ordinal = 1))
    private int retake$framesASecond(int counted) {
        return SlowMotion.framesASecond(counted);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$noTickWhileFrozen(CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.holdsClient()) ci.cancel();
    }
}
