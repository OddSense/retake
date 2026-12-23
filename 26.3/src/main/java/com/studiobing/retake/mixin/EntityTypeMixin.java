package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.studiobing.retake.state.Luck;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;

/** The world's files don't have a mob's luck, so it gets new luck each time it's read. This makes it the same each time. */
@Mixin(EntityType.class)
public abstract class EntityTypeMixin {
    @WrapMethod(method = "create(Lnet/minecraft/world/level/storage/ValueInput;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnRequest;)Ljava/util/Optional;")
    private static Optional<Entity> retake$sameLuckAgain(ValueInput view, Level world, EntitySpawnRequest request, Operation<Optional<Entity>> original) {
        Long seed = request.reason() == EntitySpawnReason.LOAD && world instanceof ServerLevel ? Luck.seedOf(view) : null;
        return seed == null ? original.call(view, world, request) : Luck.from(seed, () -> original.call(view, world, request));
    }
}
