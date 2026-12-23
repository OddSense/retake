package com.studiobing.retake.mixin.server;

import com.studiobing.retake.state.Journals;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.poi.PointOfInterestStorage;
import net.minecraft.world.storage.SerializingRegionBasedStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Which beds and workstations are taken, for places that are read after a save. */
@Mixin(SerializingRegionBasedStorage.class)
public abstract class SerializingRegionBasedStorageMixin {
    @Inject(method = "onLoad(Lnet/minecraft/util/math/ChunkPos;Lnet/minecraft/world/storage/SerializingRegionBasedStorage$LoadResult;)V", at = @At("RETURN"))
    private void retake$read(ChunkPos pos, @org.spongepowered.asm.mixin.injection.Coerce Object result, CallbackInfo ci) {
        if ((Object) this instanceof PointOfInterestStorage storage) Journals.onPlacesRead(storage, pos);
    }
}
