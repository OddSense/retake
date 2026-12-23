package com.studiobing.retake.mixin.sound;

import com.mojang.blaze3d.audio.Channel;
import com.studiobing.retake.state.SoundState;
import com.studiobing.retake.state.SourceDuck;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import net.minecraft.client.sounds.AudioStream;

/**
 * Sound sources know how far into their sound they are, and can start partway in. Streamed sounds (music, long
 * sounds) are fed in one-second pieces, so their position is the pieces already played plus the spot in the current one.
 */
@Mixin(Channel.class)
public abstract class SourceMixin implements SourceDuck {
    @Shadow
    @Final
    private int source;
    @Shadow
    private AudioStream stream;
    @Shadow
    private int streamingBufferSize;

    @Unique
    private int retake$playedPieces;

    @Override
    public float retake$seconds() {
        float within = AL10.alGetSourcef(source, AL11.AL_SEC_OFFSET);
        return stream == null ? within : retake$playedPieces + within;
    }

    @Inject(method = "removeProcessedBuffers", at = @At("RETURN"))
    private void retake$countPieces(CallbackInfoReturnable<Integer> cir) {
        retake$playedPieces += cir.getReturnValueI();
    }

    /** A streamed sound restarting partway: skip the whole seconds before it starts filling. */
    @Inject(method = "attachBufferStream", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/audio/Channel;pumpBuffers(I)V"))
    private void retake$skipStream(AudioStream stream, CallbackInfo ci) {
        Float seek = SoundState.SEEKS.get((Channel) (Object) this);
        if (seek == null || seek < 1) return;
        int whole = (int) Math.floor(seek);
        try {
            for (int i = 0; i < whole; i++) {
                if (stream.read(streamingBufferSize) == null) break;
            }
        } catch (IOException ignored) {
        }
        retake$playedPieces = whole;
        SoundState.SEEKS.put((Channel) (Object) this, seek - whole);
    }

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void retake$startPartway(CallbackInfo ci) {
        Channel self = (Channel) (Object) this;
        Float seek = SoundState.takeSeek(self);
        if (seek != null && seek > 0) AL10.alSourcef(source, AL11.AL_SEC_OFFSET, seek);
        // Mid-rewind: ready at its spot, started when the game carries on.
        if (SoundState.holdBack(self)) ci.cancel();
    }
}
