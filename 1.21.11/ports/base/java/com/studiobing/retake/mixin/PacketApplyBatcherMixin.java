package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.studiobing.retake.Party;
import com.studiobing.retake.Side;
import com.studiobing.retake.Wire;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;

/**
 * Handles queued messages one at a time like the game does, with two additions: your game stops at the save marker
 * (so it can be saved at the start of the next frame), and the server notes what it handles while recording a save. In a
 * friend's world the host's signals are in there too.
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
            if (Side.here.stopsAt(e.packet())) return;
            packetsToBeHandled.poll();
            if (e.listener() instanceof ServerCommonPacketListenerImpl) Side.here.handles(e.listener(), e.packet());
            else if (Side.here.takes(e.packet())) continue;
            e.handle();
        }
    }

    /** So that everything stays in order while a friend's game puts older messages in front (Follower.carryOn). */
    @WrapMethod(method = "scheduleIfPossible")
    private void retake$inOrder(PacketListener listener, Packet<?> packet, Operation<Void> original) {
        synchronized (packetsToBeHandled) {
            original.call(listener, packet);
        }
    }

    /** Something a friend did in a world that's gone by now, or one of our own messages, which don't wait in line. */
    @Inject(method = "scheduleIfPossible", at = @At("HEAD"), cancellable = true)
    private void retake$drop(PacketListener listener, Packet<?> packet, CallbackInfo ci) {
        if (Wire.takes(listener, packet) || Party.drops(listener, packet)) ci.cancel();
    }
}
