package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Checker;
import com.studiobing.retake.Timeline;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every key reads as up while the game is held mid-rewind, and movement keys while the checker runs. */
@Mixin(KeyMapping.class)
public abstract class KeyBindingMixin {
    @Inject(method = "isDown", at = @At("HEAD"), cancellable = true)
    private void retake$noKeysWhileHeld(CallbackInfoReturnable<Boolean> cir) {
        KeyMapping self = (KeyMapping) (Object) this;
        if (Checker.holdInput() && isMovement(self)) {
            cir.setReturnValue(false);
            return;
        }
        if (Timeline.clientFrozen) cir.setReturnValue(false);
    }

    private static boolean isMovement(KeyMapping k) {
        var o = Minecraft.getInstance().options;
        return k == o.keyUp || k == o.keyDown || k == o.keyLeft || k == o.keyRight || k == o.keyJump
                || k == o.keyShift || k == o.keySprint || k == o.keyUse || k == o.keyAttack;
    }
}
