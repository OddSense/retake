package com.studiobing.retake.mixin.server;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Asked for like this and not made public by the access widener: other mods (VMP) replace this method with a private one of
 * their own, which the game refuses to load once it's public.
 */
@Mixin(ChunkMap.class)
public interface ChunkSender {
    @Invoker("updateChunkTracking")
    void retake$sendWatchPackets(ServerPlayer player);
}
