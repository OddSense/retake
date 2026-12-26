package com.studiobing.retake.mixin.server;

import com.studiobing.retake.StoredSaves;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import net.minecraft.util.DirectoryLock;
import net.minecraft.world.level.storage.LevelStorageSource;

/** Before anything of a world is read: puts it back together if the game ended while a save was taking its place. */
@Mixin(LevelStorageSource.LevelStorageAccess.class)
public abstract class LevelStorageSessionMixin {
    @Shadow
    @Final
    LevelStorageSource.LevelDirectory levelDirectory;
    @Shadow
    @Final
    DirectoryLock lock;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void retake$repair(CallbackInfo ci) throws IOException {
        try {
            StoredSaves.repair(levelDirectory.path());
        } catch (IOException e) {
            // Better no world for now than half of one, with new land where the rest should be.
            lock.close();
            throw e;
        }
    }
}
