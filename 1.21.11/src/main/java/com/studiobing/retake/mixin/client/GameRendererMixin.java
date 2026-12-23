package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.sugar.Local;
import com.studiobing.retake.Curtain;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Covers the finished frame with the save's picture while its world is reopened. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void retake$curtain(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci, @Local DrawContext context) {
        Curtain.draw(context);
    }
}
