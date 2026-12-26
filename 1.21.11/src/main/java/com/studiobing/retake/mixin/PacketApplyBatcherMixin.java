package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.studiobing.retake.Party;
import com.studiobing.retake.Side;
import com.studiobing.retake.Wire;
import net.minecraft.network.PacketApplyBatcher;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.server.network.ServerCommonNetworkHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;

/**
 * Handles queued messages one at a time like the game does, with two additions: your game stops at the save marker
 * (so it can be saved at the start of the next frame), and the server notes what it handles while recording a save. In a
 * friend's world the host's signals are in there too.
 */
@Mixin(PacketApplyBatcher.class)
public abstract class PacketApplyBatcherMixin {
    @Shadow
    @Final
    private Queue<PacketApplyBatcher.Entry<?>> entries;
    @Shadow
    private boolean closed;

    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private void retake$apply(CallbackInfo ci) {
        if (closed) return;
        ci.cancel();
        while (!entries.isEmpty()) {
            PacketApplyBatcher.Entry<?> e = entries.peek();
            if (Side.here.stopsAt(e.packet())) return;
            entries.poll();
            if (e.listener() instanceof ServerCommonNetworkHandler) Side.here.handles(e.listener(), e.packet());
            else if (Side.here.takes(e.packet())) continue;
            e.apply();
        }
    }

    /** So that everything stays in order while a friend's game puts older messages in front (Follower.carryOn). */
    @WrapMethod(method = "add")
    private void retake$inOrder(PacketListener listener, Packet<?> packet, Operation<Void> original) {
        synchronized (entries) {
            original.call(listener, packet);
        }
    }

    /** Something a friend did in a world that's gone by now, or one of our own messages, which don't wait in line. */
    @Inject(method = "add", at = @At("HEAD"), cancellable = true)
    private void retake$drop(PacketListener listener, Packet<?> packet, CallbackInfo ci) {
        if (Wire.takes(listener, packet) || Party.drops(listener, packet)) ci.cancel();
    }
}
