package com.studiobing.retake.mixin.server;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Maps and other saved data are only read when first needed, so a save has to hear about ones it hasn't seen. */
@Mixin(DimensionDataStorage.class)
public abstract class PersistentStateManagerMixin {
    @Inject(method = "readSavedData", at = @At("RETURN"))
    private void retake$read(SavedDataType<?> type, CallbackInfoReturnable<SavedData> cir) {
        Journals.onStateRead((DimensionDataStorage) (Object) this, type, cir.getReturnValue());
    }

    @Inject(method = "set", at = @At("HEAD"))
    private void retake$made(SavedDataType<?> type, SavedData state, CallbackInfo ci) {
        Journals.onStateRead((DimensionDataStorage) (Object) this, type, null);
    }
}
