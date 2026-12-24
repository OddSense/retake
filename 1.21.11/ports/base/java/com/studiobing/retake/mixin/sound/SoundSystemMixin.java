package com.studiobing.retake.mixin.sound;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.studiobing.retake.state.SoundState;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets a rewind set where a restarted sound begins, right after it gets its source. */
@Mixin(SoundEngine.class)
public abstract class SoundSystemMixin {
    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At(value = "INVOKE", target = "Lcom/google/common/collect/Multimap;put(Ljava/lang/Object;Ljava/lang/Object;)Z"))
    private void retake$sourceAssigned(SoundInstance sound, CallbackInfoReturnable<?> cir) {
        SoundState.onSourceAssigned((SoundEngine) (Object) this, sound);
    }

    /** Nothing from a world that's being reopened is heard before it's seen. */
    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At("HEAD"), cancellable = true)
    private void retake$behindCurtain(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if (SoundState.keepQuiet(sound)) cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
    }

    /** The game doesn't start a sound that's silent right now, but one that was already going, like the wind on an elytra, goes on. */
    @WrapOperation(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/resources/sounds/SoundInstance;canStartSilent()Z"))
    private boolean retake$silentToo(SoundInstance sound, Operation<Boolean> original) {
        return SoundState.replaying || original.call(sound);
    }
}
