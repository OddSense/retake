package com.studiobing.retake.mixin.server;

import com.studiobing.retake.state.Luck;
import com.studiobing.retake.Checker;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.Timeline;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The server skips its ticks while frozen, and takes saves between two ticks. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Inject(method = "processPacketsAndTick", at = @At("HEAD"), cancellable = true)
    private void retake$frozen(boolean sprint, CallbackInfo ci) {
        Luck.onServerThread();
        if (Timeline.serverFrozen) ci.cancel();
    }

    /** The game writes its files itself here, so a copy being made of them has to be finished first. */
    @Inject(method = "saveEverything", at = @At("HEAD"))
    private void retake$beforeSaveAll(boolean suppressLogs, boolean flush, boolean force, CallbackInfoReturnable<Boolean> cir) {
        StoredSaves.finishCopy();
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void retake$beforeShutdown(CallbackInfo ci) {
        StoredSaves.finishAll((MinecraftServer) (Object) this);
    }

    @Inject(method = "processPacketsAndTick", at = @At("TAIL"))
    private void retake$tickEnd(boolean sprint, CallbackInfo ci) {
        if ((Object) this instanceof IntegratedServer server) {
            Timeline.onServerTickEnd(server);
            Checker.onServerTick(server);
            StoredSaves.tick(server);
        }
    }
}
