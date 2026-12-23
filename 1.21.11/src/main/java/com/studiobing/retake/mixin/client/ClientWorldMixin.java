package com.studiobing.retake.mixin.client;

import com.studiobing.retake.state.Journals;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A chunk is about to leave your game: keep its light and block entities for putting it back. */
@Mixin(ClientWorld.class)
public abstract class ClientWorldMixin {
    @Inject(method = "unloadBlockEntities", at = @At("HEAD"))
    private void retake$beforeDrop(WorldChunk chunk, CallbackInfo ci) {
        Journals.beforeClientChunkDrop(chunk);
    }
}
