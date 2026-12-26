package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Party;
import com.studiobing.retake.Side;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.ChatCommandSignedC2SPacket;
import net.minecraft.network.packet.c2s.play.ChatMessageC2SPacket;
import net.minecraft.network.packet.c2s.play.CommandExecutionC2SPacket;
import net.minecraft.network.packet.c2s.play.MessageAcknowledgmentC2SPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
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
@Mixin(ServerPlayNetworkHandler.class)
public abstract class ServerPlayNetworkHandlerMixin {
    @Shadow
    public ServerPlayerEntity player;

    @Inject(method = "onChatMessage", at = @At("HEAD"), cancellable = true)
    private void retake$message(ChatMessageC2SPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Inject(method = "onCommandExecution", at = @At("HEAD"), cancellable = true)
    private void retake$command(CommandExecutionC2SPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Inject(method = "onChatCommandSigned", at = @At("HEAD"), cancellable = true)
    private void retake$signedCommand(ChatCommandSignedC2SPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Inject(method = "onMessageAcknowledgment", at = @At("HEAD"), cancellable = true)
    private void retake$read(MessageAcknowledgmentC2SPacket packet, CallbackInfo ci) {
        retake$wait(packet, ci);
    }

    @Unique
    private void retake$wait(Packet<?> packet, CallbackInfo ci) {
        MinecraftServer server = player.getEntityWorld().getServer();
        if (server.isOnThread()) return;
        Party.says((ServerPlayNetworkHandler) (Object) this, packet, server.getPacketApplyBatcher());
        ci.cancel();
    }

    /** A message that was already on its way out. It would be counted, but never get there. */
    @Inject(method = "sendChatMessage", at = @At("HEAD"), cancellable = true)
    private void retake$saysNothing(CallbackInfo ci) {
        if (Side.frozen) ci.cancel();
    }
}
