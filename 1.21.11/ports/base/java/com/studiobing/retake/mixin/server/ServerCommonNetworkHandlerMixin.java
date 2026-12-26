package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Party;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pongs are normally handled on the network thread. Our return marker has to be handled in order with everything else
 * your game sent, so it's queued for the server thread like any other message. What else friends' games have to say is
 * dealt with right there, because it's needed most while the server stands still.
 *
 * <p>Before Fabric gets to see them, which takes any pong during the login for the answer to its own question, and throws out
 * whoever gave it too early.
 */
@Mixin(value = ServerCommonPacketListenerImpl.class, priority = 900)
public abstract class ServerCommonNetworkHandlerMixin {
    @Shadow
    @Final
    protected MinecraftServer server;

    @Inject(method = "handlePong", at = @At("HEAD"), cancellable = true)
    private void retake$queueMarker(ServerboundPongPacket packet, CallbackInfo ci) {
        ServerCommonPacketListenerImpl self = (ServerCommonPacketListenerImpl) (Object) this;
        if (Party.onPong(self, packet)) {
            ci.cancel();
        } else if (Party.waitsInLine(packet) && !server.isSameThread()) {
            server.packetProcessor().scheduleIfPossible(self, packet);
            ci.cancel();
        }
    }

    /** Nothing a friend's game is told while the world is being put back would make sense to it. */
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;)V", at = @At("HEAD"), cancellable = true)
    private void retake$mute(Packet<?> packet, @Nullable ChannelFutureListener listener, CallbackInfo ci) {
        if (Party.mutes((ServerCommonPacketListenerImpl) (Object) this) && !(packet instanceof ClientboundDisconnectPacket)) ci.cancel();
    }
}
