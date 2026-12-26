package com.studiobing.retake;

import com.studiobing.retake.state.SoundState;
import net.minecraft.client.MinecraftClient;

/** {@link SlowMotion} in a game, where there's a picture and sound to go with it. */
final class SlowFrames {
    /** Start of every frame, after everything that can stop the game or let it go on. */
    static void onFrame(MinecraftClient client) {
        // Whatever gets cut out anyway doesn't have to take longer than it does.
        boolean held = client.world == null || Timeline.clientFrozen || MenuHold.on() || Curtain.up() || Checker.active();
        // In a friend's world their game says how fast it goes.
        int wanted = client.getServer() == null ? Follower.rate() : SlowMotion.wanted();
        int rate = held ? SlowMotion.FULL : wanted;
        long now = SlowMotion.realNanos(), from = SlowMotion.goAt(rate);
        if (from >= 0) {
            TakeLog.speed(rate, from);
            Party.pace(rate);
            SoundState.changeSpeed(client, from - now);
        }
        Turns.onFrame(client, SlowMotion.realNanos(), from >= 0, held);
    }

    private SlowFrames() {
    }
}
