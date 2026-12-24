package com.studiobing.retake.mixin.sound;

import com.jcraft.jogg.Packet;
import com.jcraft.jorbis.Block;
import com.jcraft.jorbis.DspState;
import com.jcraft.jorbis.Info;
import com.studiobing.retake.state.StreamDuck;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.io.IOException;
import net.minecraft.client.sounds.JOrbisAudioStream;

/**
 * Jumping ahead in a sound file. Turning it into sound is what takes long, and that isn't needed for the part that's
 * skipped: how much sound each packet gives follows from the size of it and of the one before. Only the first packet and
 * the last one before the spot are really read. The last one because every packet blends into the next.
 */
@Mixin(JOrbisAudioStream.class)
public abstract class OggAudioStreamMixin implements StreamDuck {
    @Shadow
    @Final
    private Info info;
    @Shadow
    @Final
    private DspState dspState;
    @Shadow
    @Final
    private Block block;

    @Shadow
    private @Nullable Packet readPacket() throws IOException {
        throw new AssertionError();
    }

    /** How much of this many samples is still part of the sound. Counts them as played. */
    @Shadow
    private long getSamplesToWrite(int samples) {
        throw new AssertionError();
    }

    @Override
    public int retake$skip(int pieces, int size) throws IOException {
        int before = -1;
        for (int piece = 0; piece < pieces; piece++) {
            long bytes = 0;
            while (bytes < size) {
                Packet packet = readPacket();
                if (packet == null) return bytes > 0 ? piece + 1 : piece;
                int now = info.blocksize(packet);
                if (now < 0) throw new IOException("Can't skip audio packet");
                int samples = before < 0 ? retake$decode(packet) : (before + now) / 4;
                bytes += getSamplesToWrite(samples) * info.channels * 2;
                if (before >= 0 && bytes >= size && piece == pieces - 1) retake$decode(packet);
                before = now;
            }
        }
        return pieces;
    }

    /** Really reads a packet, and throws its sound away. Returns how many samples it was. */
    @Unique
    private int retake$decode(Packet packet) throws IOException {
        if (block.synthesis(packet) < 0) throw new IOException("Can't decode audio packet");
        dspState.synthesis_blockin(block);
        float[][][] sound = new float[1][][];
        int[] from = new int[info.channels];
        int all = 0;
        for (int n; (n = dspState.synthesis_pcmout(sound, from)) > 0; all += n) dspState.synthesis_read(n);
        return all;
    }
}
