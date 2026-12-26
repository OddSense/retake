package com.studiobing.retake.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.studiobing.retake.Curtain;
import net.minecraft.client.network.ClientConfigurationNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A server with a code of conduct shows it again whenever it opens its world anew. Whoever is behind the picture has agreed to it when they came in. */
@Mixin(ClientConfigurationNetworkHandler.class)
public abstract class ClientConfigurationNetworkHandlerMixin {
    @ModifyExpressionValue(method = "onCodeOfConduct", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ServerInfo;hasAcceptedCodeOfConduct(Ljava/lang/String;)Z"))
    private boolean retake$agreedBefore(boolean accepted) {
        return accepted || Curtain.up();
    }
}
