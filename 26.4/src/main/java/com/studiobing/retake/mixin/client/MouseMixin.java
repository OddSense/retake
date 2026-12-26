package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.Checker;
import com.studiobing.retake.Cinematic;
import com.studiobing.retake.CinematicCursor;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.Timeline;
import com.studiobing.retake.state.Access;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While frozen (or checking) the mouse doesn't turn the camera or scroll the hotbar. In slow motion both it and the cursor can glide. */
@Mixin(MouseHandler.class)
public abstract class MouseMixin {
    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void retake$noLook(double timeDelta, CallbackInfo ci) {
        if (Timeline.clientFrozen || MenuHold.still() || Curtain.up() || Checker.holdInput()) ci.cancel();
    }

    /** A screen that was open at the save can be back already while the game is still held. */
    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void retake$noClick(long window, MouseButtonInfo input, int action, CallbackInfo ci) {
        InputConstants.Key button = InputConstants.Type.MOUSE.getOrCreate(input.button());
        Access.button(button, action == InputConstants.PRESS);
        if (action != InputConstants.PRESS) return;
        Timeline.onPress(button);
        Minecraft client = Minecraft.getInstance();
        if ((Timeline.clientFrozen || Curtain.up()) && client.gui.screen() != null || MenuHold.handsOff(client)) ci.cancel();
    }

    /** The hidden loading screens would make the cursor pop up over the picture. */
    @Inject(method = {"grabMouse", "releaseMouse"}, at = @At("HEAD"), cancellable = true)
    private void retake$leaveCursor(CallbackInfo ci) {
        if (Curtain.up()) ci.cancel();
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void retake$noScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (Timeline.clientFrozen || Curtain.up() || MenuHold.still() && client.gui.screen() == null || MenuHold.handsOff(client)) ci.cancel();
    }

    @ModifyExpressionValue(method = "turnPlayer", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/Options;smoothCamera:Z", opcode = Opcodes.GETFIELD))
    private boolean retake$smoothView(boolean smooth) {
        return smooth || Cinematic.smoothsView();
    }

    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void retake$cursorStays(long window, double x, double y, double movedX, double movedY, CallbackInfo ci) {
        if (window == Minecraft.getInstance().getWindow().handle() && CinematicCursor.mouseMoved(x, y)) ci.cancel();
    }

    /** The game looks up where the mouse really is whenever one screen opens another. The cursor is still on its way there. */
    @Inject(method = "resyncMousePosition", at = @At("HEAD"), cancellable = true)
    private void retake$cursorGlidesOn(CallbackInfo ci) {
        if (CinematicCursor.glides()) ci.cancel();
    }

    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
    private void retake$cursorGlides(CallbackInfo ci) {
        CinematicCursor.glide(Minecraft.getInstance());
    }

    /** Opening or closing a screen puts the cursor in the middle. */
    @Inject(method = {"grabMouse", "releaseMouse"}, at = {
            @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/InputConstants;grabMouse(Lcom/mojang/blaze3d/platform/Window;DD)V"),
            @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/InputConstants;releaseMouse(Lcom/mojang/blaze3d/platform/Window;DD)V")})
    private void retake$cursorJumps(CallbackInfo ci) {
        CinematicCursor.startOver(Minecraft.getInstance());
    }

    /** Two clicks a few seconds apart would be a double click in slow motion, and gather up a stack. */
    @ModifyExpressionValue(method = "onButton", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Util;getMillis()J"))
    private long retake$doubleClick(long millis) {
        return SlowMotion.realMillis();
    }
}
