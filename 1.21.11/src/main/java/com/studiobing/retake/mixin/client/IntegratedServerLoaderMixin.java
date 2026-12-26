package com.studiobing.retake.mixin.client;

import com.studiobing.retake.Curtain;
import net.minecraft.server.integrated.IntegratedServerLoader;
import net.minecraft.world.level.storage.LevelStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A world with certain data packs asks about a backup every time it's opened. For an old save it was open just before. */
@Mixin(IntegratedServerLoader.class)
public abstract class IntegratedServerLoaderMixin {
    @Inject(method = "showBackupPromptScreen", at = @At("HEAD"), cancellable = true)
    private void retake$askedBefore(LevelStorage.Session session, boolean customized, Runnable callback, Runnable onCancel, CallbackInfo ci) {
        if (!Curtain.up()) return;
        ci.cancel();
        callback.run();
    }
}
