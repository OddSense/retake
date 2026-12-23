package com.studiobing.retake.mixin.client;

import com.studiobing.retake.state.Access;
import net.minecraft.client.renderer.item.properties.numeric.NeedleDirectionHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers every compass and clock needle, so their wobble can be saved too. */
@Mixin(NeedleDirectionHelper.class)
public abstract class NeedleAngleStateMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void retake$track(CallbackInfo ci) {
        Access.trackNeedle(this);
    }
}
