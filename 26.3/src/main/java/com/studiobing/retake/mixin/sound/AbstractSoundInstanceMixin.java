package com.studiobing.retake.mixin.sound;

import com.studiobing.retake.state.SoundState;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A sound started again by a rewind keeps the recording it had (no new random pick). */
@Mixin(AbstractSoundInstance.class)
public abstract class AbstractSoundInstanceMixin {
    @Shadow
    protected Sound sound;
    @Shadow
    @Final
    protected Identifier identifier;

    @Inject(method = "getOrResolve", at = @At("HEAD"), cancellable = true)
    private void retake$keepVariant(SoundManager manager, CallbackInfoReturnable<WeighedSoundEvents> cir) {
        if (!SoundState.replaying || sound == null) return;
        WeighedSoundEvents set = manager.getSoundEvent(identifier);
        if (set != null) cir.setReturnValue(set);
    }
}
