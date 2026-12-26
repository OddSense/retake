package com.studiobing.retake.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.studiobing.retake.state.Luck;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;

/** A mob thinks every other tick, and its number decides which one. So numbers have to repeat like luck does. */
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    @WrapMethod(method = "getNextEntityId")
    private int retake$sameNumberAgain(Operation<Integer> original) {
        return Luck.entityNumber(false, original::call);
    }
}
