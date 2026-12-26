package com.studiobing.retake.mixin.server;

import com.studiobing.retake.WorldFiles;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;
import net.minecraft.world.level.chunk.storage.RegionFile;

/** Tells {@link WorldFiles} before the world's biggest files are written into, and when. Their dates don't always say so while they're open. */
@Mixin(RegionFile.class)
public abstract class RegionFileMixin {
    @Shadow
    @Final
    private Path path;

    @Inject(method = {"write", "clear", "close"}, at = @At("HEAD"))
    private void retake$aboutToWrite(CallbackInfo ci) {
        WorldFiles.beforeWrite(path);
    }

    @Inject(method = "writeHeader", at = @At("HEAD"))
    private void retake$written(CallbackInfo ci) {
        WorldFiles.written(path);
    }
}
