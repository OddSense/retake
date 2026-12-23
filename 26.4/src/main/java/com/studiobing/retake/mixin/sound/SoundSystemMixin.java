package com.studiobing.retake.mixin.sound;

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
}
