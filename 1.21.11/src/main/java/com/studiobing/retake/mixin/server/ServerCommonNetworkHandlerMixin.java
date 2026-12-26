package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Party;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.s2c.common.DisconnectS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonNetworkHandler;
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
@Mixin(value = ServerCommonNetworkHandler.class, priority = 900)
public abstract class ServerCommonNetworkHandlerMixin {
    @Shadow
    @Final
    protected MinecraftServer server;

    @Inject(method = "onPong", at = @At("HEAD"), cancellable = true)
    private void retake$queueMarker(CommonPongC2SPacket packet, CallbackInfo ci) {
        ServerCommonNetworkHandler self = (ServerCommonNetworkHandler) (Object) this;
        if (Party.onPong(self, packet)) {
            ci.cancel();
        } else if (Party.waitsInLine(packet) && !server.isOnThread()) {
            server.getPacketApplyBatcher().add(self, packet);
            ci.cancel();
        }
    }

    /** Nothing a friend's game is told while the world is being put back would make sense to it. */
    @Inject(method = "send", at = @At("HEAD"), cancellable = true)
    private void retake$mute(Packet<?> packet, @Nullable ChannelFutureListener listener, CallbackInfo ci) {
        if (Party.mutes((ServerCommonNetworkHandler) (Object) this) && !(packet instanceof DisconnectS2CPacket)) ci.cancel();
    }
}
