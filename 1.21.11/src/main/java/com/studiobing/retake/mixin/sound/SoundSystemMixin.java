package com.studiobing.retake.mixin.sound;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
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

    /** Nothing from a world that's being reopened is heard before it's seen. */
    @Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;",
            at = @At("HEAD"), cancellable = true)
    private void retake$behindCurtain(SoundInstance sound, CallbackInfoReturnable<SoundSystem.PlayResult> cir) {
        if (SoundState.keepQuiet(sound)) cir.setReturnValue(SoundSystem.PlayResult.NOT_STARTED);
    }

    /** The game doesn't start a sound that's silent right now, but one that was already going, like the wind on an elytra, goes on. */
    @WrapOperation(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sound/SoundInstance;shouldAlwaysPlay()Z"))
    private boolean retake$silentToo(SoundInstance sound, Operation<Boolean> original) {
        return SoundState.replaying || original.call(sound);
    }
}
