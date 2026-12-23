package com.studiobing.retake.mixin.server;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateManager;
import net.minecraft.world.PersistentStateType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Maps and other saved data are only read when first needed, so a save has to hear about ones it hasn't seen. */
@Mixin(PersistentStateManager.class)
public abstract class PersistentStateManagerMixin {
    @Inject(method = "readFromFile", at = @At("RETURN"))
    private void retake$read(PersistentStateType<?> type, CallbackInfoReturnable<PersistentState> cir) {
        Journals.onStateRead((PersistentStateManager) (Object) this, type, cir.getReturnValue());
    }

    @Inject(method = "set", at = @At("HEAD"))
    private void retake$made(PersistentStateType<?> type, PersistentState state, CallbackInfo ci) {
        Journals.onStateRead((PersistentStateManager) (Object) this, type, null);
    }
}
