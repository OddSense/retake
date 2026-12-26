package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.studiobing.retake.Side;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** When the game holds a world still, a minecart with somebody in it drives on. While one is being opened again it mustn't. */
@Mixin(TickRateManager.class)
public abstract class TickManagerMixin {
    @ModifyReturnValue(method = "isEntityFrozen", at = @At("RETURN"))
    private boolean retake$hold(boolean skips, Entity entity) {
        return skips || Side.here.holdsPlayers() && !(entity instanceof Player);
    }
}
