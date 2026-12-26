package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Water that starts to flow while the game finishes a chunk has to go on flowing after a rewind. */
@Mixin(LevelTicks.class)
public abstract class WorldTickSchedulerMixin {
    @Inject(method = "schedule", at = @At("HEAD"))
    private void retake$scheduled(ScheduledTick<?> tick, CallbackInfo ci) {
        Journals.onScheduled(tick);
    }
}
