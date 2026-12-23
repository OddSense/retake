package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Checker;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.Timeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While frozen (or checking) the mouse doesn't turn the camera or scroll the hotbar. */
@Mixin(Mouse.class)
public abstract class MouseMixin {
    @Inject(method = "updateMouse", at = @At("HEAD"), cancellable = true)
    private void retake$noLook(double timeDelta, CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.up() || Checker.holdInput()) ci.cancel();
    }

    /** A screen that was open at the save can be back already while the game is still held. */
    @Inject(method = "onMouseButton", at = @At("HEAD"), cancellable = true)
    private void retake$noClick(long window, MouseInput input, int action, CallbackInfo ci) {
        if ((Timeline.clientFrozen || Curtain.up()) && action == GLFW.GLFW_PRESS && MinecraftClient.getInstance().currentScreen != null) ci.cancel();
    }

    /** The hidden loading screens would make the cursor pop up over the picture. */
    @Inject(method = {"lockCursor", "unlockCursor"}, at = @At("HEAD"), cancellable = true)
    private void retake$leaveCursor(CallbackInfo ci) {
        if (Curtain.up()) ci.cancel();
    }

    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void retake$noScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.up()) ci.cancel();
    }
}
