package com.studiobing.retake.mixin;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** New land gets its biomes here, and so does old land if a command changes them. Only that has to be undone by a rewind. */
@Mixin(ChunkAccess.class)
public abstract class ChunkMixin {
    @Inject(method = "fillBiomesFromNoise", at = @At("HEAD"))
    private void retake$biomes(BiomeResolver biomes, Climate.Sampler sampler, CallbackInfo ci) {
        if ((Object) this instanceof LevelChunk chunk) Journals.beforeBiomeChange(chunk);
    }
}
