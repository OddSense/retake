package com.studiobing.retake.mixin.server;

import com.studiobing.retake.WorldFiles;
import net.minecraft.world.storage.RegionFile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

/** Tells {@link WorldFiles} before the world's biggest files are written into, and when. Their dates don't always say so while they're open. */
@Mixin(RegionFile.class)
public abstract class RegionFileMixin {
    @Shadow
    @Final
    private Path path;

    @Inject(method = {"writeChunk", "delete", "close"}, at = @At("HEAD"))
    private void retake$aboutToWrite(CallbackInfo ci) {
        WorldFiles.beforeWrite(path);
    }

    @Inject(method = "writeHeader", at = @At("HEAD"))
    private void retake$written(CallbackInfo ci) {
        WorldFiles.written(path);
    }
}
