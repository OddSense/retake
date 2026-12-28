package com.studiobing.retake.mixin.server;

import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerChunkLoadingManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Asked for like this and not made public by the access widener: other mods (VMP) replace this method with a private one of
 * their own, which the game refuses to load once it's public.
 */
@Mixin(ServerChunkLoadingManager.class)
public interface ChunkSender {
    @Invoker("sendWatchPackets")
    void retake$sendWatchPackets(ServerPlayerEntity player);
}
