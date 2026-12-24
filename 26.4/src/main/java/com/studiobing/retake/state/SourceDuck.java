package com.studiobing.retake.state;

import org.jspecify.annotations.Nullable;

/** Added to every sound source. Sound thread only. */
public interface SourceDuck {
    /** Where it is in its sound, or null if the sound is over. */
    SoundState.@Nullable Spot retake$spot();

    /** Its number in the sound library. */
    int retake$number();
}
