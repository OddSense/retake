package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Checker;
import com.studiobing.retake.QuickPlace;
import com.studiobing.retake.Timeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every key reads as up while the game is held mid-rewind, and movement keys while the checker runs. Quick Place hears of clicks here. */
@Mixin(KeyBinding.class)
public abstract class KeyBindingMixin {
    @Inject(method = "isPressed", at = @At("HEAD"), cancellable = true)
    private void retake$noKeysWhileHeld(CallbackInfoReturnable<Boolean> cir) {
        KeyBinding self = (KeyBinding) (Object) this;
        if (Checker.holdInput() && isMovement(self)) {
            cir.setReturnValue(false);
            return;
        }
        if (Timeline.clientFrozen) cir.setReturnValue(false);
    }

    @Inject(method = "onKeyPressed", at = @At("TAIL"))
    private static void retake$quickPlace(InputUtil.Key key, CallbackInfo ci) {
        QuickPlace.onPress(key);
    }

    private static boolean isMovement(KeyBinding k) {
        var o = MinecraftClient.getInstance().options;
        return k == o.forwardKey || k == o.backKey || k == o.leftKey || k == o.rightKey || k == o.jumpKey
                || k == o.sneakKey || k == o.sprintKey || k == o.useKey || k == o.attackKey;
    }
}
