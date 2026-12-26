package com.studiobing.retake.mixin.server;

import com.studiobing.retake.StoredSaves;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.level.storage.SessionLock;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;

/** Before anything of a world is read: puts it back together if the game ended while a save was taking its place. */
@Mixin(LevelStorage.Session.class)
public abstract class LevelStorageSessionMixin {
    @Shadow
    @Final
    LevelStorage.LevelSave directory;
    @Shadow
    @Final
    SessionLock lock;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void retake$repair(CallbackInfo ci) throws IOException {
        try {
            StoredSaves.repair(directory.path());
        } catch (IOException e) {
            // Better no world for now than half of one, with new land where the rest should be.
            lock.close();
            throw e;
        }
    }
}
