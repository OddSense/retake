package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.sugar.Local;
import com.studiobing.retake.CinematicCursor;
import com.studiobing.retake.Curtain;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws the gliding cursor on top of everything, and covers all of it with the save's picture while its world is reopened. */
@Mixin(Gui.class)
public abstract class GuiMixin {
    @Inject(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;applyCursor(Lcom/mojang/blaze3d/platform/Window;)V"))
    private void retake$curtain(DeltaTracker deltaTracker, boolean shouldRenderLevel, boolean resourcesLoaded, CallbackInfo ci,
                                @Local GuiGraphicsExtractor graphics) {
        CinematicCursor.draw(graphics);
        Curtain.draw(graphics);
    }
}
