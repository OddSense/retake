package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Curtain;
import com.studiobing.retake.OpenScreen;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.AbstractNautilusEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.screen.NamedScreenHandlerFactory;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.OptionalInt;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Your hunger, effects and statistics wait too, until you can see a reopened world. Also notes how containers get opened. */
@Mixin(ServerPlayerEntity.class)
public abstract class ServerPlayerEntityMixin {
    @Inject(method = "playerTick", at = @At("HEAD"), cancellable = true)
    private void retake$wait(CallbackInfo ci) {
        if (Curtain.holdsPlayers()) ci.cancel();
    }

    @Inject(method = "openHandledScreen", at = @At("RETURN"))
    private void retake$opened(NamedScreenHandlerFactory factory, CallbackInfoReturnable<OptionalInt> cir) {
        if (cir.getReturnValue().isPresent()) OpenScreen.opened(((ServerPlayerEntity) (Object) this).currentScreenHandler, factory);
    }

    @Inject(method = "openHorseInventory", at = @At("RETURN"))
    private void retake$openedHorse(AbstractHorseEntity horse, Inventory inventory, CallbackInfo ci) {
        OpenScreen.opened(((ServerPlayerEntity) (Object) this).currentScreenHandler, horse);
    }

    @Inject(method = "openNautilusInventory", at = @At("RETURN"))
    private void retake$openedNautilus(AbstractNautilusEntity nautilus, Inventory inventory, CallbackInfo ci) {
        OpenScreen.opened(((ServerPlayerEntity) (Object) this).currentScreenHandler, nautilus);
    }
}
