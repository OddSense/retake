package com.studiobing.retake.state;

import net.minecraft.client.sound.Sound;
import org.jspecify.annotations.Nullable;

/** Added to every sound source. Sound thread only. */
public interface SourceDuck {
    /** Where it is in its sound, or null if the sound is over. */
    SoundState.@Nullable Spot retake$spot();

    /** Its number in the sound library. */
    int retake$number();

    /** Takes on the speed the game has now, see {@link com.studiobing.retake.SlowMotion}. */
    void retake$changeSpeed();
}
