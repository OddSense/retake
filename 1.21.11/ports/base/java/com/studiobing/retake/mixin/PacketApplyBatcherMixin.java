package com.studiobing.retake.mixin;

import com.studiobing.retake.Timeline;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;
import net.minecraft.network.PacketProcessor;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;

/**
 * Handles queued messages one at a time like the game does, with two additions: your game stops at the save marker
 * (so it can be saved at the start of the next frame), and the server notes what it handles while recording a save.
 */
@Mixin(PacketProcessor.class)
public abstract class PacketApplyBatcherMixin {
    @Shadow
    @Final
    private Queue<PacketProcessor.ListenerAndPacket<?>> packetsToBeHandled;
    @Shadow
    private boolean closed;

    @Inject(method = "processQueuedPackets", at = @At("HEAD"), cancellable = true)
    private void retake$apply(CallbackInfo ci) {
        if (closed) return;
        ci.cancel();
        while (!packetsToBeHandled.isEmpty()) {
            PacketProcessor.ListenerAndPacket<?> e = packetsToBeHandled.peek();
            if (Timeline.holdAtMarker(e.packet())) return;
            packetsToBeHandled.poll();
            if (e.listener() instanceof ServerCommonPacketListenerImpl) Timeline.onServerApply(e.listener(), e.packet());
            e.handle();
        }
    }
}
