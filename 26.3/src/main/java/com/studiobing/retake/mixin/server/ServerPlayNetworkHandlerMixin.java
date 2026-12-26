package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Party;
import com.studiobing.retake.Side;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatAckPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat doesn't wait in line with everything else. The world's game and everyone else's keep count of it, and whoever's
 * count is off gets thrown out. So here it does wait, and nothing of it gets lost or counted twice when the world goes back.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerPlayNetworkHandlerMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleChat", at = @At("HEAD"), cancellable = true)
    private void retake$message(ServerboundChatPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Inject(method = "handleChatCommand", at = @At("HEAD"), cancellable = true)
    private void retake$command(ServerboundChatCommandPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Inject(method = "handleSignedChatCommand", at = @At("HEAD"), cancellable = true)
    private void retake$signedCommand(ServerboundChatCommandSignedPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Inject(method = "handleChatAck", at = @At("HEAD"), cancellable = true)
    private void retake$read(ServerboundChatAckPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Unique
    private void retake$wait(Packet<?> packet, CallbackInfo ci) {
        MinecraftServer server = player.level().getServer();
        if (server.isSameThread()) return;
        Party.says((ServerGamePacketListenerImpl) (Object) this, packet, server.packetProcessor());
        ci.cancel();
    }

    /** A message that was already on its way out. It would be counted, but never get there. */
    @Inject(method = "sendPlayerChatMessage", at = @At("HEAD"), cancellable = true)
    private void retake$saysNothing(CallbackInfo ci) {
        if (Side.frozen) ci.cancel();
    }
}
