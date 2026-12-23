package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.studiobing.retake.RealClock;
import net.minecraft.client.render.TextureTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The shimmer on enchanted things moves with the computer's clock, which a rewind has to turn back. */
@Mixin(TextureTransform.class)
public abstract class TextureTransformMixin {
    @ModifyExpressionValue(method = "getGlintTransformation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Util;getMeasuringTimeMs()J"))
    private static long retake$rewoundClock(long now) {
        return RealClock.pattern(now);
    }
}
