package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.Follower;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.RetakeClient;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.Timeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The start of every frame, the pause, and the freeze: no ticks, no input, and the frame timer held on the saved frame. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Shadow
    private volatile boolean paused;

    @Inject(method = "render", at = @At("HEAD"))
    private void retake$frameStart(boolean tick, CallbackInfo ci) {
        RetakeClient.onFrameStart((MinecraftClient) (Object) this);
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screen/Screen;ZZ)V", at = @At("HEAD"))
    private void retake$leaving(Screen next, boolean transferring, boolean stopSounds, CallbackInfo ci) {
        RetakeClient.onLeaving((MinecraftClient) (Object) this);
    }

    @Inject(method = "enterReconfiguration", at = @At("HEAD"))
    private void retake$leavingForAMoment(Screen next, CallbackInfo ci) {
        RetakeClient.onLeaving((MinecraftClient) (Object) this);
    }

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/RenderTickCounter$Dynamic;tick(Z)V"))
    private boolean retake$holdFrameTimer(boolean paused) {
        boolean held = MenuHold.still();
        if (Timeline.clientFrozen || held) this.paused = true;
        if (!Timeline.clientFrozen) MenuHold.onClock((MinecraftClient) (Object) this, paused || held);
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
    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/integrated/IntegratedServer;isRemote()Z"))
    private boolean retake$pauseForAll(boolean remote) {
        return Curtain.up() || remote && !MenuHold.on();
    }

    /**
     * Whoever clicks another window, to start a recording for example, would get the pause menu on top of the saved frame. Behind
     * the picture it would even keep the save from being opened.
     */
    @Inject(method = "openGameMenu", at = @At("HEAD"), cancellable = true)
    private void retake$notOnTheSavedFrame(boolean pauseOnly, CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.up()) ci.cancel();
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/MinecraftClient;fpsCounter:I", opcode = Opcodes.GETFIELD, ordinal = 1))
    private int retake$framesASecond(int counted) {
        return SlowMotion.framesASecond(counted);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$noTickWhileFrozen(CallbackInfo ci) {
        if (Follower.hostGone((MinecraftClient) (Object) this)) return;
        if (MenuHold.still() && !Timeline.clientFrozen) MenuHold.tickMenu((MinecraftClient) (Object) this);
        if (Timeline.clientFrozen || MenuHold.still() || Curtain.holdsClient()) ci.cancel();
    }
}
