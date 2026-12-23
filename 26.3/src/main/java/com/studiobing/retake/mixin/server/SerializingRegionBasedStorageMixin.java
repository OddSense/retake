package com.studiobing.retake.mixin.server;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Which beds and workstations are taken, for places that are read after a save. */
@Mixin(SectionStorage.class)
public abstract class SerializingRegionBasedStorageMixin {
    @Inject(method = "unpackChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/storage/SectionStorage$PackedChunk;)V", at = @At("RETURN"))
    private void retake$read(ChunkPos pos, @org.spongepowered.asm.mixin.injection.Coerce Object result, CallbackInfo ci) {
        if ((Object) this instanceof PoiManager storage) Journals.onPlacesRead(storage, pos);
    }
}
