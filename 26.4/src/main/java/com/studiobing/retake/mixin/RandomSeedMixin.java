package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Luck;
import net.minecraft.world.level.levelgen.RandomSupport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** New things get their luck from {@link Luck} instead of the clock, so it's the same again after a rewind. */
@Mixin(RandomSupport.class)
public abstract class RandomSeedMixin {
    @Inject(method = "generateUniqueSeed", at = @At("HEAD"), cancellable = true)
    private static void retake$sameLuckAgain(CallbackInfoReturnable<Long> cir) {
        if (Luck.counted()) cir.setReturnValue(Luck.next());
    }
}
