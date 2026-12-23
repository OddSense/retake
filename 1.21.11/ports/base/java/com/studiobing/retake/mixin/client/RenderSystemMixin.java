package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.systems.RenderSystem;
import com.studiobing.retake.Timeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps the last picture up while a rewind redraws chunks, so the jump is one clean cut. */
@Mixin(value = RenderSystem.class, remap = false)
public abstract class RenderSystemMixin {
    @WrapWithCondition(method = "flipFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSwapBuffers(J)V"))
    private static boolean retake$show(long window) {
        return !Timeline.hidingFrames();
    }
}
