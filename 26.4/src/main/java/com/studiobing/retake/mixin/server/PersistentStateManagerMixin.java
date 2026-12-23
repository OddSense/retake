package com.studiobing.retake.mixin.server;

import com.studiobing.retake.state.Journals;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Maps and other saved data are only read when first needed, so a save has to hear about ones it hasn't seen. */
@Mixin(SavedDataStorage.class)
public abstract class PersistentStateManagerMixin {
    @Inject(method = "readSavedData", at = @At("RETURN"))
    private void retake$read(SavedDataType<?> type, CallbackInfoReturnable<SavedData> cir) {
        Journals.onStateRead((SavedDataStorage) (Object) this, type, cir.getReturnValue());
    }

    @Inject(method = "set", at = @At("HEAD"))
    private void retake$made(SavedDataType<?> type, SavedData state, CallbackInfo ci) {
        Journals.onStateRead((SavedDataStorage) (Object) this, type, null);
    }
}
