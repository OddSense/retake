package com.studiobing.retake.state;

import java.io.IOException;

/** Added to sounds that are read bit by bit (music, long loops), so a rewind can start one partway without reading all of it. */
public interface StreamDuck {
    /** Jumps over whole pieces of {@code size} bytes, exactly as if they had been read. Returns how many. */
    int retake$skip(int pieces, int size) throws IOException;

    /** The same spot counted from the start of the loop, for a sound that has gone round before. */
    default int retake$inLoop(int pieces) {
        return pieces;
    }
}
