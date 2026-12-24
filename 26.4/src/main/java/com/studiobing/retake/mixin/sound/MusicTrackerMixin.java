package com.studiobing.retake.mixin.sound;

import com.studiobing.retake.Curtain;
import com.studiobing.retake.MenuHold;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The wait for the next song goes on even while the game is paused. Not while the saves menu is open, or a world is being reopened. */
@Mixin(MusicManager.class)
public abstract class MusicTrackerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void retake$hold(CallbackInfo ci) {
        if (MenuHold.on() || Curtain.up()) ci.cancel();
    }
}
