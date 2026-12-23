package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Luck;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.SingleThreadedRandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Like {@link RandomSeedMixin}, for dice that are only used once. Those skip the usual way of getting a seed. */
@Mixin(RandomSource.class)
public interface QuickRandomMixin {
    @Inject(method = "createThreadLocalInstance()Lnet/minecraft/util/RandomSource;", at = @At("HEAD"), cancellable = true)
    private static void retake$sameLuckAgain(CallbackInfoReturnable<RandomSource> cir) {
        if (Luck.counted()) cir.setReturnValue(new SingleThreadedRandomSource(Luck.next()));
    }
}
