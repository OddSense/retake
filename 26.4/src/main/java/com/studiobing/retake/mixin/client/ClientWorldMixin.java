package com.studiobing.retake.mixin.client;

import com.studiobing.retake.state.Journals;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A chunk is about to leave your game: keep its light and block entities for putting it back. */
@Mixin(ClientLevel.class)
public abstract class ClientWorldMixin {
    @Inject(method = "unload", at = @At("HEAD"))
    private void retake$beforeDrop(LevelChunk chunk, CallbackInfo ci) {
        Journals.beforeClientChunkDrop(chunk);
    }
}
