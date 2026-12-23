package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.studiobing.retake.state.Luck;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.ReadView;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;

/** The world's files don't have a mob's luck, so it gets new luck each time it's read. This makes it the same each time. */
@Mixin(EntityType.class)
public abstract class EntityTypeMixin {
    @WrapMethod(method = "getEntityFromData(Lnet/minecraft/storage/ReadView;Lnet/minecraft/world/World;Lnet/minecraft/entity/SpawnReason;)Ljava/util/Optional;")
    private static Optional<Entity> retake$sameLuckAgain(ReadView view, World world, SpawnReason reason, Operation<Optional<Entity>> original) {
        Long seed = reason == SpawnReason.LOAD && world instanceof ServerWorld ? Luck.seedOf(view) : null;
        return seed == null ? original.call(view, world, reason) : Luck.from(seed, () -> original.call(view, world, reason));
    }
}
