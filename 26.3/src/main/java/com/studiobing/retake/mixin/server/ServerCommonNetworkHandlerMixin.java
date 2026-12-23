package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Timeline;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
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
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class ServerCommonNetworkHandlerMixin {
    @Shadow
    @Final
    protected MinecraftServer server;

    @Inject(method = "handlePong", at = @At("HEAD"), cancellable = true)
    private void retake$queueMarker(ServerboundPongPacket packet, CallbackInfo ci) {
        if (Timeline.isPongMarker(packet) && !server.isSameThread()) {
            server.packetProcessor().scheduleIfPossible((ServerCommonPacketListenerImpl) (Object) this, packet);
            ci.cancel();
        }
    }
}
