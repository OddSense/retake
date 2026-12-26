package com.studiobing.retake.mixin.server;

import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.state.Journals;
import com.studiobing.retake.state.ServerState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

/** Tells the saves which entities are new and which were read from disk, and keeps two entities from ever sharing a number. */
@Mixin(PersistentEntitySectionManager.class)
public abstract class ServerEntityManagerMixin {
    /** Set while the animals and villagers of newly made land are put into the world. */
    @Unique
    private boolean retake$newLand;

    @Inject(method = "addWorldGenChunkEntities", at = @At("HEAD"))
    private void retake$newLand(Stream<?> entities, CallbackInfo ci) {
        retake$newLand = true;
    }

    @Inject(method = "addWorldGenChunkEntities", at = @At("RETURN"))
    private void retake$newLandDone(Stream<?> entities, CallbackInfo ci) {
        retake$newLand = false;
    }

    @Inject(method = "addEntity(Lnet/minecraft/world/level/entity/EntityAccess;Z)Z", at = @At("HEAD"))
    private void retake$added(EntityAccess entity, boolean existing, CallbackInfoReturnable<Boolean> cir) {
        // If the world already has it, the game turns this copy away, and it must not be remembered either.
        if (!(entity instanceof Entity e) || ((PersistentEntitySectionManager<?>) (Object) this).isLoaded(e.getUUID())) return;
        if (existing || retake$newLand) Journals.onServerEntityRead(e);
        else Journals.onServerEntityMade(e);
    }

    @Inject(method = "requestChunkLoad", at = @At("HEAD"))
    private void retake$reading(long chunkPos, CallbackInfo ci) {
        Journals.onEntitiesReading((PersistentEntitySectionManager<?>) (Object) this, chunkPos);
    }

    /** Unloading writes to the world's files, so it waits while they're being copied for a save. */
    @Inject(method = "processUnloads", at = @At("HEAD"), cancellable = true)
    private void retake$leaveFilesAlone(CallbackInfo ci) {
        if (StoredSaves.copying()) ci.cancel();
    }

    /** The first step that files an entity under its number, so the last moment it can still change. */
    @Inject(method = "startTracking(Lnet/minecraft/world/level/entity/EntityAccess;)V", at = @At("HEAD"))
    private void retake$freeNumber(EntityAccess entity, CallbackInfo ci) {
        if (entity instanceof Entity e) {
            ServerState.giveFreeNumber(((PersistentEntitySectionManager<?>) (Object) this).visibleEntityStorage.getEntity(e.getId()), e);
        }
    }
}
