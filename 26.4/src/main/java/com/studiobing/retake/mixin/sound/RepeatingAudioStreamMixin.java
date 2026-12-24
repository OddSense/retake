package com.studiobing.retake.mixin.sound;

import com.studiobing.retake.state.StreamDuck;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.nio.ByteBuffer;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.LoopingAudioStream;

/**
 * A loop knows how many pieces it has once it has gone round. Without that, coming back to a loop that has been going for
 * twenty minutes would mean reading twenty minutes of sound first.
 */
@Mixin(LoopingAudioStream.class)
public abstract class RepeatingAudioStreamMixin implements StreamDuck {
    @Shadow
    private AudioStream stream;

    @Unique
    private int retake$read;
    @Unique
    private int retake$length;

    @Inject(method = "read", at = @At(value = "INVOKE", target = "Ljava/io/BufferedInputStream;reset()V"))
    private void retake$roundAgain(int size, CallbackInfoReturnable<ByteBuffer> cir) {
        retake$length = retake$read;
        retake$read = 0;
    }

    @Inject(method = "read", at = @At("RETURN"))
    private void retake$count(int size, CallbackInfoReturnable<ByteBuffer> cir) {
        retake$read++;
    }

    @Override
    public int retake$skip(int pieces, int size) throws IOException {
        int skipped = stream instanceof StreamDuck d ? d.retake$skip(pieces, size) : 0;
        retake$read += skipped;
        return skipped;
    }

    @Override
    public int retake$inLoop(int pieces) {
        return retake$length > 0 ? pieces % retake$length : pieces;
    }
}
