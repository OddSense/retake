package com.studiobing.retake.mixin.sound;

import com.studiobing.retake.state.SoundState;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets a rewind set where a restarted sound begins, right after it gets its source. */
@Mixin(SoundSystem.class)
public abstract class SoundSystemMixin {
    @Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;",
            at = @At(value = "INVOKE", target = "Lcom/google/common/collect/Multimap;put(Ljava/lang/Object;Ljava/lang/Object;)Z"))
    private void retake$sourceAssigned(SoundInstance sound, CallbackInfoReturnable<?> cir) {
        SoundState.onSourceAssigned((SoundSystem) (Object) this, sound);
    }
}
