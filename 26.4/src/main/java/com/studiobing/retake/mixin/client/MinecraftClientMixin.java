package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.Retake;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.Timeline;
import net.minecraft.client.Minecraft;
import org.objectweb.asm.Opcodes;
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
        if (!Timeline.clientFrozen) {
            MenuHold.onClock((Minecraft) (Object) this, paused);
            return paused;
        }
        this.pause = true;
        return true;
    }

    /** Keeps the last picture up while a rewind redraws chunks, so the jump is one clean cut. */
    @WrapWithCondition(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V"))
    private boolean retake$show(GpuSurface window) {
        return !Timeline.hidingFrames();
    }

    @ModifyExpressionValue(method = "renderFrame", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/Minecraft;frames:I", opcode = Opcodes.GETFIELD, ordinal = 1))
    private int retake$framesASecond(int counted) {
        return SlowMotion.framesASecond(counted);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$noTickWhileFrozen(CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.holdsClient()) ci.cancel();
    }
}
