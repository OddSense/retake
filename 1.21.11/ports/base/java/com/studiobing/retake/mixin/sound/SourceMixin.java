package com.studiobing.retake.mixin.sound;

import com.mojang.blaze3d.audio.Channel;
import com.studiobing.retake.Retake;
import com.studiobing.retake.SlowMotion;
import com.studiobing.retake.state.SoundState;
import com.studiobing.retake.state.SourceDuck;
import com.studiobing.retake.state.StreamDuck;
import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.nio.ByteBuffer;
import net.minecraft.client.sounds.AudioStream;

/**
 * Sound sources know how far into their sound they are, and can start partway in. Streamed sounds (music, long
 * sounds) are fed in pieces of about a second, so their position is the pieces already played plus the samples since.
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
    /** Its pitch at the game's usual speed. */
    @Unique
    private float retake$pitch = 1;

    @Override
    public SoundState.@Nullable Spot retake$spot() {
        // Still waiting to be let go by a rewind.
        SoundState.Spot waiting = SoundState.SEEKS.get((Channel) (Object) this);
        if (waiting != null) return waiting;
        int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
        if (state == AL10.AL_STOPPED) return null;
        int offset = AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET);
        int pieces = stream instanceof StreamDuck s ? s.retake$inLoop(retake$playedPieces) : retake$playedPieces;
        return new SoundState.Spot(pieces, offset, state == AL10.AL_PAUSED);
    }

    @Override
    public int retake$number() {
        return source;
    }

    @Override
    public void retake$changeSpeed() {
        AL10.alSourcef(source, AL10.AL_PITCH, retake$pitch * SlowMotion.speed());
    }

    /** A sound's pitch is how fast it plays, so that's all it takes to slow it down along with the rest of the game. */
    @ModifyArg(method = "setPitch", at = @At(value = "INVOKE", target = "Lorg/lwjgl/openal/AL10;alSourcef(IIF)V", remap = false), index = 2)
    private float retake$slower(float pitch) {
        retake$pitch = pitch;
        return pitch * SlowMotion.speed();
    }

    @Inject(method = "removeProcessedBuffers", at = @At("RETURN"))
    private void retake$countPieces(CallbackInfoReturnable<Integer> cir) {
        retake$playedPieces += cir.getReturnValueI();
    }

    /** A streamed sound restarting partway: skip the pieces before it, before it starts filling. */
    @Inject(method = "attachBufferStream", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/audio/Channel;pumpBuffers(I)V"))
    private void retake$skipStream(AudioStream stream, CallbackInfo ci) {
        SoundState.Spot spot = SoundState.SEEKS.get((Channel) (Object) this);
        if (spot == null || spot.pieces() == 0) return;
        try {
            int done = stream instanceof StreamDuck s ? s.retake$skip(spot.pieces(), streamingBufferSize) : 0;
            for (; done < spot.pieces(); done++) {
                ByteBuffer piece = stream.read(streamingBufferSize);
                if (piece == null || !piece.hasRemaining()) break;
            }
        } catch (IOException e) {
            Retake.LOG.warn("Couldn't go to the saved spot of a sound", e);
        }
        retake$playedPieces = spot.pieces();
    }

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void retake$startPartway(CallbackInfo ci) {
        Channel self = (Channel) (Object) this;
        SoundState.Spot spot = SoundState.SEEKS.get(self);
        if (spot == null) return;
        if (spot.offset() > 0) AL10.alSourcei(source, AL11.AL_SAMPLE_OFFSET, spot.offset());
        // Mid-rewind: ready at its spot, started when the game carries on.
        if (SoundState.holdBack(self)) ci.cancel();
        else SoundState.SEEKS.remove(self);
    }
}
