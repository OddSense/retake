package com.studiobing.retake.mixin;

import com.studiobing.retake.Timeline;
import net.minecraft.network.PacketApplyBatcher;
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
 * (so it can be saved at the start of the next frame), and the server notes what it handles while recording a save.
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
            if (Timeline.holdAtMarker(e.packet())) return;
            entries.poll();
            if (e.listener() instanceof ServerCommonNetworkHandler) Timeline.onServerApply(e.listener(), e.packet());
            e.apply();
        }
    }
}
