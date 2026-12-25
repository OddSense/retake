package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.studiobing.retake.Curtain;
import com.studiobing.retake.Follower;
import com.studiobing.retake.Retake;
import com.studiobing.retake.ScreenKeys;
import com.studiobing.retake.Timeline;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.Keyboard;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Holding a key makes the game count it as pressed over and over. For the rewind key that would rewind, resume and
 * rewind again, so for our keys only the first press counts. Typing in a screen isn't touched.
 */
@Mixin(Keyboard.class)
public abstract class KeyboardMixin {
    @Inject(method = "onKey", at = @At("HEAD"), cancellable = true)
    private void retake$onePress(long window, int action, KeyInput input, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        boolean escape = input.key() == GLFW.GLFW_KEY_ESCAPE;
        if (action == GLFW.GLFW_PRESS) Timeline.onPress(InputUtil.fromKeyCode(input));
        if ((Timeline.clientFrozen && (client.currentScreen != null || escape) || Follower.handsOff(client) && !escape || Curtain.up()) && action != GLFW.GLFW_RELEASE) {
            ci.cancel();
            return;
        }
        if (action == GLFW.GLFW_PRESS) ScreenKeys.onPress(client, input);
        if (action == GLFW.GLFW_REPEAT && client.world != null && client.currentScreen == null && Retake.isOurKey(input)) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "onChar", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screen/Screen;charTyped(Lnet/minecraft/client/input/CharInput;)Z"))
    private boolean retake$typed(Screen screen, CharInput input, Operation<Boolean> original) {
        boolean taken = original.call(screen, input);
        if (taken) ScreenKeys.onTyped();
        return taken;
    }
}
