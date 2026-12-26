package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.tick.OrderedTick;
import net.minecraft.world.tick.WorldTickScheduler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Water that starts to flow while the game finishes a chunk has to go on flowing after a rewind. */
@Mixin(WorldTickScheduler.class)
public abstract class WorldTickSchedulerMixin {
    @Inject(method = "scheduleTick", at = @At("HEAD"))
    private void retake$scheduled(OrderedTick<?> tick, CallbackInfo ci) {
        Journals.onScheduled(tick);
    }
}
