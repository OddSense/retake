package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Curtain;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** You don't move in a reopened world until you can see it. */
@Mixin(LocalPlayer.class)
public abstract class ClientPlayerEntityMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$wait(CallbackInfo ci) {
        if (Curtain.up()) ci.cancel();
    }
}
