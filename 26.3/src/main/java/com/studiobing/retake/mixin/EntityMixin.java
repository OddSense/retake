package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.studiobing.retake.state.Luck;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Players have numbers of their own. Everything else gets its one from {@link ServerLevelMixin}. */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getNextEntityId()I"))
    private int retake$playerNumber(Level level, Operation<Integer> original) {
        return (Object) this instanceof ServerPlayer ? Luck.entityNumber(true, () -> original.call(level)) : original.call(level);
    }
}
