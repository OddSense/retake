package com.studiobing.retake.mixin.client;

import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Iris counts the time for shaders on a clock of its own, so waves and clouds would go on at full speed in slow motion. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.SystemTimeUniforms$Timer", remap = false)
public abstract class IrisTimerMixin {
    @ModifyVariable(method = "beginFrame(J)V", at = @At("HEAD"), argsOnly = true, require = 0)
    private long retake$gameTime(long nanos) {
        return Util.getMeasuringTimeNano();
    }
}
