package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.Follower;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.RetakeClient;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.Timeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The start of every frame, the pause, and the freeze: no ticks, no input, and the frame timer held on the saved frame. */
@Mixin(Minecraft.class)
public abstract class MinecraftClientMixin {
    @Shadow
    private volatile boolean pause;

    @Inject(method = "runTick", at = @At("HEAD"))
    private void retake$frameStart(boolean tick, CallbackInfo ci) {
        RetakeClient.onFrameStart((Minecraft) (Object) this);
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"))
    private void retake$leaving(Screen next, boolean transferring, boolean stopSounds, CallbackInfo ci) {
        RetakeClient.onLeaving((Minecraft) (Object) this);
    }

    @Inject(method = "clearClientLevel", at = @At("HEAD"))
    private void retake$leavingForAMoment(Screen next, CallbackInfo ci) {
        RetakeClient.onLeaving((Minecraft) (Object) this);
    }

    @ModifyArg(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/DeltaTracker$Timer;updatePauseState(Z)V"))
    private boolean retake$holdFrameTimer(boolean paused) {
        boolean held = MenuHold.still();
        if (Timeline.clientFrozen || held) this.pause = true;
        if (!Timeline.clientFrozen) MenuHold.onClock((Minecraft) (Object) this, paused || held);
        return paused || held || Timeline.clientFrozen;
    }

    /** The world asks this every tick, also right when the game has just decided it anew and not heard of our menu yet. */
    @ModifyReturnValue(method = "isPaused", at = @At("RETURN"))
    private boolean retake$pausedByAFriend(boolean paused) {
        return paused || MenuHold.still();
    }

    /**
     * With friends in the world the game doesn't pause it for a menu. For ours it does. And never behind the picture, where the
     * first ticks of a world still have to happen, even if the screen that comes back is one that pauses.
     */
    @ModifyExpressionValue(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/server/IntegratedServer;isPublished()Z"))
    private boolean retake$pauseForAll(boolean remote) {
        return Curtain.up() || remote && !MenuHold.on();
    }

    /**
     * Whoever clicks another window, to start a recording for example, would get the pause menu on top of the saved frame. Behind
     * the picture it would even keep the save from being opened.
     */
    @Inject(method = "pauseGame", at = @At("HEAD"), cancellable = true)
    private void retake$notOnTheSavedFrame(boolean pauseOnly, CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.up()) ci.cancel();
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

    /** The list of friends has the same key as Rewind, and it opens before anyone else hears of the press. */
    @WrapOperation(method = "handleGlobalKeyPress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;toggleFriendsScreen()Z"))
    private boolean retake$notWithOurKeys(Minecraft client, Operation<Boolean> toggle, @Local(argsOnly = true) InputConstants.Key pressed) {
        return !RetakeClient.wants(client, pressed) && toggle.call(client);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$noTickWhileFrozen(CallbackInfo ci) {
        if (Follower.hostGone((Minecraft) (Object) this)) return;
        if (MenuHold.still() && !Timeline.clientFrozen) MenuHold.tickMenu((Minecraft) (Object) this);
        if (Timeline.clientFrozen || MenuHold.still() || Curtain.holdsClient()) ci.cancel();
    }
}
