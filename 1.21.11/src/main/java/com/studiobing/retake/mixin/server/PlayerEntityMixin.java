package com.studiobing.retake.mixin.server;

import com.studiobing.retake.OpenScreen;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remembers which villager or other entity a container was opened with. */
@Mixin(PlayerEntity.class)
public abstract class PlayerEntityMixin {
    @Inject(method = "interact", at = @At("HEAD"))
    private void retake$using(Entity entity, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
        if ((Object) this instanceof ServerPlayerEntity) OpenScreen.using(entity);
    }

    @Inject(method = "interact", at = @At("RETURN"))
    private void retake$done(Entity entity, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
        if ((Object) this instanceof ServerPlayerEntity) OpenScreen.doneUsing();
    }
}
