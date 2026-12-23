package com.studiobing.retake.mixin.server;

import java.util.function.Consumer;
import java.util.List;
import java.util.Comparator;
import java.util.ArrayList;
import net.minecraft.world.chunk.WorldChunk;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.studiobing.retake.state.Journals;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.studiobing.retake.StoredSaves;
import net.minecraft.server.world.ServerChunkLoadingManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/** Writing and unloading chunks waits while the world's files are being copied for a save. */
@Mixin(ServerChunkLoadingManager.class)
public abstract class ServerChunkLoadingManagerMixin {
    @Shadow
    @Final
    ServerWorld world;

    /*
     * Chunks take their turns in the order of a table that depends on everywhere you've been. Mob spawning, plants and
     * lightning all roll the world's dice in that order, so it has to be the same after a rewind. Sorted, it always is.
     */
    @Inject(method = "collectSpawningChunks", at = @At("TAIL"))
    private void retake$sameSpawnOrder(List<WorldChunk> chunks, CallbackInfo ci) {
        chunks.sort(Comparator.comparingLong(c -> c.getPos().toLong()));
    }

    @WrapMethod(method = "forEachBlockTickingChunk")
    private void retake$sameTickOrder(Consumer<WorldChunk> action, Operation<Void> original) {
        List<WorldChunk> chunks = new ArrayList<>();
        original.call((Consumer<WorldChunk>) chunks::add);
        chunks.sort(Comparator.comparingLong(c -> c.getPos().toLong()));
        chunks.forEach(action);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"), cancellable = true)
    private void retake$leaveFilesAlone(BooleanSupplier shouldKeepTicking, CallbackInfo ci) {
        if (StoredSaves.copying()) ci.cancel();
    }

    /** For a save, chunks are written a few at a time instead (see {@link StoredSaves}). */
    @Inject(method = "save(Z)V", at = @At("HEAD"), cancellable = true)
    private void retake$notAllAtOnce(boolean flush, CallbackInfo ci) {
        if (!flush && StoredSaves.skipChunks()) ci.cancel();
    }

    @Inject(method = "save(Lnet/minecraft/world/chunk/Chunk;)Z", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/SerializedChunk;fromChunk(Lnet/minecraft/server/world/ServerWorld;Lnet/minecraft/world/chunk/Chunk;)Lnet/minecraft/world/chunk/SerializedChunk;"))
    private void retake$written(Chunk chunk, CallbackInfoReturnable<Boolean> cir) {
        Journals.onServerChunkWritten(world, chunk.getPos());
    }
}
