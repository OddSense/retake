package com.studiobing.retake.mixin.server;

import com.studiobing.retake.Curtain;
import com.studiobing.retake.OpenScreen;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.OptionalInt;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.nautilus.AbstractNautilus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Your hunger, effects and statistics wait too, until you can see a reopened world. Also notes how containers get opened. */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerEntityMixin {
    @Inject(method = "doTick", at = @At("HEAD"), cancellable = true)
    private void retake$wait(CallbackInfo ci) {
        if (Curtain.holdsPlayers()) ci.cancel();
    }

    @Inject(method = "openMenu", at = @At("RETURN"))
    private void retake$opened(MenuProvider factory, CallbackInfoReturnable<OptionalInt> cir) {
        if (cir.getReturnValue().isPresent()) OpenScreen.opened(((ServerPlayer) (Object) this).containerMenu, factory);
    }

    @Inject(method = "openHorseInventory", at = @At("RETURN"))
    private void retake$openedHorse(AbstractHorse horse, Container inventory, CallbackInfo ci) {
        OpenScreen.opened(((ServerPlayer) (Object) this).containerMenu, horse);
    }

    @Inject(method = "openNautilusInventory", at = @At("RETURN"))
    private void retake$openedNautilus(AbstractNautilus nautilus, Container inventory, CallbackInfo ci) {
        OpenScreen.opened(((ServerPlayer) (Object) this).containerMenu, nautilus);
    }
}
