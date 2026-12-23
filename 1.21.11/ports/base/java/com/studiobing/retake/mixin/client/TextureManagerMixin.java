package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Timeline;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lava, water, fire and portals hold their frame while frozen. */
@Mixin(TextureManager.class)
public abstract class TextureManagerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$holdFrames(CallbackInfo ci) {
        if (Timeline.clientFrozen) ci.cancel();
    }
}
