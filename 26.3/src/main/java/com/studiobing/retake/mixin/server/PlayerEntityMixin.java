package com.studiobing.retake.mixin.server;

import com.studiobing.retake.OpenScreen;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remembers which villager or other entity a container was opened with. */
@Mixin(Player.class)
public abstract class PlayerEntityMixin {
    @Inject(method = "interactOn", at = @At("HEAD"))
    private void retake$using(Entity entity, InteractionHand hand, Vec3 location, CallbackInfoReturnable<InteractionResult> cir) {
        if ((Object) this instanceof ServerPlayer) OpenScreen.using(entity);
    }

    @Inject(method = "interactOn", at = @At("RETURN"))
    private void retake$done(Entity entity, InteractionHand hand, Vec3 location, CallbackInfoReturnable<InteractionResult> cir) {
        if ((Object) this instanceof ServerPlayer) OpenScreen.doneUsing();
    }
}
