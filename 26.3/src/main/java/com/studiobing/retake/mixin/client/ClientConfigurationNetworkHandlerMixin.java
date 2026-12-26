package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.studiobing.retake.Curtain;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A server with a code of conduct shows it again whenever it opens its world anew. Whoever is behind the picture has agreed to it when they came in. */
@Mixin(ClientConfigurationPacketListenerImpl.class)
public abstract class ClientConfigurationNetworkHandlerMixin {
    @ModifyExpressionValue(method = "handleCodeOfConduct", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ServerData;hasAcceptedCodeOfConduct(Ljava/lang/String;)Z"))
    private boolean retake$agreedBefore(boolean accepted) {
        return accepted || Curtain.up();
    }
}
