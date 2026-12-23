package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.studiobing.retake.state.Luck;
import net.minecraft.entity.ai.brain.sensor.Sensor;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** When a new villager, piglin and the like first looks around is rolled with dice that every thread shares. */
@Mixin(Sensor.class)
public abstract class SensorMixin {
    @WrapOperation(method = "<init>(I)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/math/random/Random;nextInt(I)I"))
    private int retake$sameLuckAgain(Random shared, int bound, Operation<Integer> original) {
        return Luck.counted() ? Luck.nextInt(bound) : original.call(shared, bound);
    }
}
