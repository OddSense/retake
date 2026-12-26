package com.studiobing.retake.mixin.server;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.studiobing.retake.Reopen;
import com.studiobing.retake.Side;
import com.studiobing.retake.StoredSaves;
import com.studiobing.retake.state.Luck;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BooleanSupplier;

/** The world skips its ticks while it's frozen, and its saves are taken between two of them. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Inject(method = "processPacketsAndTick", at = @At("HEAD"), cancellable = true)
    private void retake$frozen(boolean sprint, CallbackInfo ci) {
        Luck.onServerThread();
        if (!Side.here.beforeTick((MinecraftServer) (Object) this)) ci.cancel();
    }

    /** A server's world stands still for the saves menu. In a game that's what its own pause is for. */
    @Inject(method = "tickServer", at = @At("HEAD"), cancellable = true)
    private void retake$stands(BooleanSupplier shouldKeepTicking, CallbackInfo ci) {
        if (!Side.here.stands()) return;
        tickConnection();
        ci.cancel();
    }

    /** So that nobody's hunger or air goes on either. */
    @ModifyReturnValue(method = "isPaused", at = @At("RETURN"))
    private boolean retake$pausedForMenu(boolean paused) {
        return paused || Side.here.stands();
    }

    @Shadow
    public abstract void tickConnection();

    @Shadow
    private int ticksUntilAutosave;

    /** It would have to wait for a copy that's being made of the world's files, and everyone in it too. So it just comes later. */
    @Inject(method = "autoSave", at = @At("HEAD"), cancellable = true)
    private void retake$later(CallbackInfo ci) {
        if (!StoredSaves.copying()) return;
        ticksUntilAutosave = 100;
        ci.cancel();
    }

    /** Or "Saving world" would show for a moment in the corner of the screen. */
    @ModifyReturnValue(method = "isCurrentlySaving", at = @At("RETURN"))
    private boolean retake$inSilence(boolean saving) {
        return saving && !StoredSaves.skipChunks();
    }

    /** The game writes its files itself here, so a copy being made of them has to be finished first. */
    @Inject(method = "saveEverything", at = @At("HEAD"))
    private void retake$beforeSaveAll(boolean suppressLogs, boolean flush, boolean force, CallbackInfoReturnable<Boolean> cir) {
        StoredSaves.finishCopy();
    }

    /** If the world couldn't be opened again (see {@link Reopen}) there's nothing to write, and trying to would keep the server from closing. */
    @Inject(method = "saveAllChunks", at = @At("HEAD"), cancellable = true)
    private void retake$noWorld(boolean suppressLogs, boolean flush, boolean force, CallbackInfoReturnable<Boolean> cir) {
        if (overworld() == null) cir.setReturnValue(false);
    }

    @Shadow
    public abstract ServerLevel overworld();

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void retake$beforeShutdown(CallbackInfo ci) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        Side.here.closing(server);
        StoredSaves.finishAll(server);
        Side.here.closed(server);
    }

    @Inject(method = "processPacketsAndTick", at = @At("TAIL"))
    private void retake$tickEnd(boolean sprint, CallbackInfo ci) {
        Side.here.afterTick((MinecraftServer) (Object) this);
    }
}
