package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.studiobing.retake.RealClock;
import net.minecraft.client.renderer.WorldBorderRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The moving pattern of the world border runs on the computer's clock, like the enchantment shimmer. */
@Mixin(WorldBorderRenderer.class)
public abstract class WorldBorderRenderingMixin {
    @ModifyExpressionValue(method = "prepareDynamicTransforms", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Util;getMillis()J"))
    private long retake$rewoundClock(long now) {
        return RealClock.pattern(now);
    }
}
