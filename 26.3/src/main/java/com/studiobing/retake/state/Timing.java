package com.studiobing.retake.state;

import java.util.ArrayList;
import java.util.List;

/** What something spent its time on, for the log. */
public final class Timing {
    private List<String> parts = new ArrayList<>();
    private long last;

    void start() {
        parts = new ArrayList<>();
        last = System.nanoTime();
    }

    /** Everything since the last call was {@code part}. */
    void lap(String part) {
        long now = System.nanoTime(), millis = (now - last) / 1_000_000;
        if (millis > 0) parts.add(part + " " + millis);
        last = now;
    }

    public Timing finish(String part) {
        lap(part);
        return this;
    }

    @Override
    public String toString() {
        return parts.isEmpty() ? "nothing took long" : String.join(", ", parts);
    }
}
