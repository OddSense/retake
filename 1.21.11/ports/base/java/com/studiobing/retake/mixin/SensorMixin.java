package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.studiobing.retake.state.Luck;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.sensing.Sensor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** When a new villager, piglin and the like first looks around is rolled with dice that every thread shares. */
@Mixin(Sensor.class)
public abstract class SensorMixin {
    @WrapOperation(method = "<init>(I)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/RandomSource;nextInt(I)I"))
    private int retake$sameLuckAgain(RandomSource shared, int bound, Operation<Integer> original) {
        return Luck.counted() ? Luck.nextInt(bound) : original.call(shared, bound);
    }
}
