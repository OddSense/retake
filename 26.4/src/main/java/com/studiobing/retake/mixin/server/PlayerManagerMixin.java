package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Reopen;
import com.studiobing.retake.Side;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.state.FirstTicks;
import com.studiobing.retake.state.ServerState;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Function;

/** What a friend has when they leave is in their file from then on, and every save after that has to know it. */
@Mixin(PlayerList.class)
public abstract class PlayerManagerMixin {
    /** Everyone leaves the world and comes back when an old save is opened on a server. That's not worth a line in the chat. */
    @Inject(method = "broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Ljava/util/function/Function;Z)V", at = @At("HEAD"), cancellable = true)
    private void retake$nobodyLeft(Component message, Function<ServerPlayer, Component> forEach, boolean overlay, CallbackInfo ci) {
        if (Reopen.silent()) ci.cancel();
    }

    @Inject(method = "placeNewPlayer", at = @At("HEAD"))
    private void retake$comes(Connection connection, ServerPlayer player, CommonListenerCookie data, CallbackInfo ci) {
        Reopen.enters(connection);
        if (Side.here.holdsPlayers()) FirstTicks.comes(player);
    }

    @Inject(method = "placeNewPlayer", at = @At("RETURN"))
    private void retake$came(Connection connection, ServerPlayer player, CommonListenerCookie data, CallbackInfo ci) {
        Reopen.enters(null);
    }

    /** Or a save that's still being written would get their file from now, and the chests from a moment ago. */
    @Inject(method = "remove", at = @At("HEAD"))
    private void retake$notInTheMiddle(ServerPlayer player, CallbackInfo ci) {
        StoredSaves.finishCopy();
    }

    @Inject(method = "remove", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/server/players/PlayerList;save(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void retake$leaves(ServerPlayer player, CallbackInfo ci) {
        ServerState.leaves(player);
    }
}
