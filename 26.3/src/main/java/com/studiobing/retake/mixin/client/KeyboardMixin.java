package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.MenuHold;
import com.studiobing.retake.RetakeClient;
import com.studiobing.retake.ScreenKeys;
import com.studiobing.retake.Timeline;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Holding a key makes the game count it as pressed over and over. For the rewind key that would rewind, resume and
 * rewind again, so for our keys only the first press counts. Typing in a screen isn't touched.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void retake$onePress(long window, int action, KeyEvent input, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        boolean escape = input.key() == InputConstants.KEY_ESCAPE;
        if (action == InputConstants.PRESS) Timeline.onPress(InputConstants.getKey(input));
        if ((Timeline.clientFrozen && (client.gui.screen() != null || escape) || MenuHold.handsOff(client) && !escape || Curtain.up()) && action != InputConstants.RELEASE) {
            ci.cancel();
            return;
        }
        if (action == InputConstants.PRESS) ScreenKeys.onPress(client, input);
        if (action == InputConstants.REPEAT && client.level != null && client.gui.screen() == null && RetakeClient.isOurKey(input)) {
            ci.cancel();
        }
    }

    /** What a key writes comes by itself, over and over while it's held, like the rewind key on a saved frame with the chat open. */
    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void retake$noTyping(long window, CharacterEvent input, CallbackInfo ci) {
        if (Timeline.clientFrozen || Curtain.up() || MenuHold.handsOff(Minecraft.getInstance())) ci.cancel();
    }

    @WrapOperation(method = "charTyped", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;charTyped(Lnet/minecraft/client/input/CharacterEvent;)Z"))
    private boolean retake$typed(Screen screen, CharacterEvent input, Operation<Boolean> original) {
        boolean taken = original.call(screen, input);
        if (taken) ScreenKeys.onTyped();
        return taken;
    }
}
