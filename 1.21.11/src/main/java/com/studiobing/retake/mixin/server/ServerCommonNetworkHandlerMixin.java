package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Timeline;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonNetworkHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pongs are normally handled on the network thread. Our return marker has to be handled in order with everything else
 * your game sent, so it's queued for the server thread like any other message.
 */
@Mixin(ServerCommonNetworkHandler.class)
public abstract class ServerCommonNetworkHandlerMixin {
    @Shadow
    @Final
    protected MinecraftServer server;

    @Inject(method = "onPong", at = @At("HEAD"), cancellable = true)
    private void retake$queueMarker(CommonPongC2SPacket packet, CallbackInfo ci) {
        if (Timeline.isPongMarker(packet) && !server.isOnThread()) {
            server.getPacketApplyBatcher().add((ServerCommonNetworkHandler) (Object) this, packet);
            ci.cancel();
        }
    }
}
