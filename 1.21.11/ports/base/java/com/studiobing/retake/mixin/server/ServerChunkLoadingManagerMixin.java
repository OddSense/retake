package com.studiobing.retake.mixin.server;

import java.util.function.Consumer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import java.util.List;
import java.util.Comparator;
import java.util.ArrayList;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.studiobing.retake.state.Journals;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.studiobing.retake.StoredSaves;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/** Writing and unloading chunks waits while the world's files are being copied for a save. */
@Mixin(ChunkMap.class)
public abstract class ServerChunkLoadingManagerMixin {
    @Shadow
    @Final
    ServerLevel level;

    /*
     * Chunks take their turns in the order of a table that depends on everywhere you've been. Mob spawning, plants and
     * lightning all roll the world's dice in that order, so it has to be the same after a rewind. Sorted, it always is.
     */
    @Inject(method = "collectSpawningChunks", at = @At("TAIL"))
    private void retake$sameSpawnOrder(List<LevelChunk> chunks, CallbackInfo ci) {
        chunks.sort(Comparator.comparingLong(c -> c.getPos().toLong()));
    }

    @WrapMethod(method = "forEachBlockTickingChunk")
    private void retake$sameTickOrder(Consumer<LevelChunk> action, Operation<Void> original) {
        List<LevelChunk> chunks = new ArrayList<>();
        original.call((Consumer<LevelChunk>) chunks::add);
        chunks.sort(Comparator.comparingLong(c -> c.getPos().toLong()));
        chunks.forEach(action);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"), cancellable = true)
    private void retake$leaveFilesAlone(BooleanSupplier shouldKeepTicking, CallbackInfo ci) {
        if (StoredSaves.copying()) ci.cancel();
    }

    /** For a save, chunks are written a few at a time instead (see {@link StoredSaves}). */
    @Inject(method = "saveAllChunks(Z)V", at = @At("HEAD"), cancellable = true)
    private void retake$notAllAtOnce(boolean flush, CallbackInfo ci) {
        if (!flush && StoredSaves.skipChunks()) ci.cancel();
    }

    @Inject(method = "save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;copyOf(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;)Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;"))
    private void retake$written(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
        Journals.onServerChunkWritten(level, chunk.getPos());
    }
}
