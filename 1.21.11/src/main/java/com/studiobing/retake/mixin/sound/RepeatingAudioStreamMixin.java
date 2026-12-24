package com.studiobing.retake.mixin.sound;

import com.studiobing.retake.state.StreamDuck;
import net.minecraft.client.sound.AudioStream;
import net.minecraft.client.sound.RepeatingAudioStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * A loop knows how many pieces it has once it has gone round. Without that, coming back to a loop that has been going for
 * twenty minutes would mean reading twenty minutes of sound first.
 */
@Mixin(RepeatingAudioStream.class)
public abstract class RepeatingAudioStreamMixin implements StreamDuck {
    @Shadow
    private AudioStream delegate;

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
        int skipped = delegate instanceof StreamDuck d ? d.retake$skip(pieces, size) : 0;
        retake$read += skipped;
        return skipped;
    }

    @Override
    public int retake$inLoop(int pieces) {
        return retake$length > 0 ? pieces % retake$length : pieces;
    }
}
