package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.studiobing.retake.Checker;
import com.studiobing.retake.Cinematic;
import com.studiobing.retake.CinematicCursor;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.Timeline;
import com.studiobing.retake.state.Access;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While frozen (or checking) the mouse doesn't turn the camera or scroll the hotbar. In slow motion both it and the cursor can glide. */
@Mixin(Mouse.class)
public abstract class MouseMixin {
    @Inject(method = "updateMouse", at = @At("HEAD"), cancellable = true)
    private void retake$noLook(double timeDelta, CallbackInfo ci) {
        if (Timeline.clientFrozen || MenuHold.still() || Curtain.up() || Checker.holdInput()) ci.cancel();
    }

    /** A screen that was open at the save can be back already while the game is still held. */
    @Inject(method = "onMouseButton", at = @At("HEAD"), cancellable = true)
    private void retake$noClick(long window, MouseInput input, int action, CallbackInfo ci) {
        InputUtil.Key button = InputUtil.Type.MOUSE.createFromCode(input.button());
        Access.button(button, action == GLFW.GLFW_PRESS);
        if (action != GLFW.GLFW_PRESS) return;
        Timeline.onPress(button);
        MinecraftClient client = MinecraftClient.getInstance();
        if ((Timeline.clientFrozen || Curtain.up()) && client.currentScreen != null || MenuHold.handsOff(client)) ci.cancel();
    }

    /** The hidden loading screens would make the cursor pop up over the picture. */
    @Inject(method = {"lockCursor", "unlockCursor"}, at = @At("HEAD"), cancellable = true)
    private void retake$leaveCursor(CallbackInfo ci) {
        if (Curtain.up()) ci.cancel();
    }

    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void retake$noScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (Timeline.clientFrozen || Curtain.up() || MenuHold.still() && client.currentScreen == null || MenuHold.handsOff(client)) ci.cancel();
    }

    @ModifyExpressionValue(method = "updateMouse", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/option/GameOptions;smoothCameraEnabled:Z", opcode = Opcodes.GETFIELD))
    private boolean retake$smoothView(boolean smooth) {
        return smooth || Cinematic.smoothsView();
    }

    @Inject(method = "onCursorPos", at = @At("HEAD"), cancellable = true)
    private void retake$cursorStays(long window, double x, double y, CallbackInfo ci) {
        if (window == MinecraftClient.getInstance().getWindow().getHandle() && CinematicCursor.mouseMoved(x, y)) ci.cancel();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void retake$cursorGlides(CallbackInfo ci) {
        CinematicCursor.glide(MinecraftClient.getInstance());
    }

    /** Opening or closing a screen puts the cursor in the middle. */
    @Inject(method = {"lockCursor", "unlockCursor"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/util/InputUtil;setCursorParameters(Lnet/minecraft/client/util/Window;IDD)V"))
    private void retake$cursorJumps(CallbackInfo ci) {
        CinematicCursor.startOver(MinecraftClient.getInstance());
    }

    /** Two clicks a few seconds apart would be a double click in slow motion, and gather up a stack. */
    @ModifyExpressionValue(method = "onMouseButton", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Util;getMeasuringTimeMs()J"))
    private long retake$doubleClick(long millis) {
        return SlowMotion.realMillis();
    }
}
