package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.studiobing.retake.state.Luck;
import net.minecraft.entity.Entity;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.atomic.AtomicInteger;

/** A mob thinks every other tick, and its number decides which one. So numbers have to repeat like luck does. */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/atomic/AtomicInteger;incrementAndGet()I"))
    private int retake$sameNumberAgain(AtomicInteger counter, Operation<Integer> original) {
        return Luck.entityNumber((Object) this instanceof ServerPlayerEntity, () -> original.call(counter));
    }
}
