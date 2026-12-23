package com.studiobing.retake.mixin.sound;

import com.studiobing.retake.state.SoundState;
import net.minecraft.client.sound.AbstractSoundInstance;
import net.minecraft.client.sound.Sound;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.WeightedSoundSet;
import net.minecraft.util.Identifier;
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
    protected Identifier id;

    @Inject(method = "getSoundSet", at = @At("HEAD"), cancellable = true)
    private void retake$keepVariant(SoundManager manager, CallbackInfoReturnable<WeightedSoundSet> cir) {
        if (!SoundState.replaying || sound == null) return;
        WeightedSoundSet set = manager.get(id);
        if (set != null) cir.setReturnValue(set);
    }
}
