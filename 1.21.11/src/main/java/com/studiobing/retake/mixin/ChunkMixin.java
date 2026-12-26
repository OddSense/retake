package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.biome.source.BiomeSupplier;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** New land gets its biomes here, and so does old land if a command changes them. Only that has to be undone by a rewind. */
@Mixin(Chunk.class)
public abstract class ChunkMixin {
    @Inject(method = "populateBiomes", at = @At("HEAD"))
    private void retake$biomes(BiomeSupplier biomes, MultiNoiseUtil.MultiNoiseSampler sampler, CallbackInfo ci) {
        if ((Object) this instanceof WorldChunk chunk) Journals.beforeBiomeChange(chunk);
    }
}
