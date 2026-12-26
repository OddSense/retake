package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.studiobing.retake.Curtain;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Behind the picture of a save that's being opened, a needle goes right to where it belongs. Later it would still be swinging. */
@Mixin(targets = "net.minecraft.client.renderer.item.properties.numeric.NeedleDirectionHelper$1")
public abstract class NeedleMixin {
    @Shadow
    private float rotation;
    @Shadow
    private float deltaRotation;

    @ModifyReturnValue(method = "shouldUpdate", at = @At("RETURN"))
    private boolean retake$evenIfTimeStandsStill(boolean moves) {
        return moves || Curtain.up();
    }

    @Inject(method = "update", at = @At("TAIL"))
    private void retake$still(long time, float target, CallbackInfo ci) {
        if (!Curtain.up()) return;
        rotation = target;
        deltaRotation = 0;
    }
}
