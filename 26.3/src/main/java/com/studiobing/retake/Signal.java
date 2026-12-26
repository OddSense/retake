package com.studiobing.retake;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import org.jspecify.annotations.Nullable;

/**
 * What the host's game and the ones of its friends tell each other. The host asks, and a friend's game answers.
 *
 * <p>All of it goes through the game's own ping messages, with the meaning packed into their number. Those are handled in
 * order with everything else, which is what makes it possible to say "everything before this". And a game without this
 * mod answers them as well: it sends the same number back, so the host knows if one ever gets in.
 */
enum Signal {
    /** The host says which version of this it speaks. A game that doesn't, or not at all, sends it back as it is. */
    HELLO,
    /** A friend's game speaks it too. */
    HI,
    /** Nothing. A connection is given up after 30 silent seconds, and a rewind can be held for longer than that. */
    BEAT,
    /** Just comes back. Whatever a friend did before that was done to a world that's gone. */
    SYNC,
    /** Copy your game as it is right here. */
    SAVE,
    /** It's copied. Everything sent before this belongs to the moment of the save. */
    SAVED,
    /** Go back to a save, and forget everything from here up to {@link #GO}. */
    REWIND,
    /** The saved moment is there, ready to go on. */
    BACK,
    /** The answer to {@link #REWIND} if there's no way back to that save. */
    CANT,
    /** Carry on from the save. */
    GO,
    /** Stand still (1), or not anymore (0). */
    HOLD,
    /** The tick rate from now on. */
    PACE,
    /** A save isn't needed anymore. */
    FORGET,
    /** A friend's game doesn't have a copy of this save, or not anymore. */
    DROPPED,
    /** Everything a friend sees is there and drawn. */
    READY,
    /** For how long their game stood still for the last quiet save, in tenths of a millisecond. */
    TOOK;

    /** Goes up whenever two versions of this mod wouldn't understand each other. */
    static final int VERSION = 3;

    private static final int MARK = 0x5270_0000, MASK = 0xFFF0_0000;
    private static final Signal[] ALL = values();

    int with(int value) {
        return MARK | ordinal() << 16 | value & 0xFFFF;
    }

    /** From the host. */
    ClientboundPingPacket ping(int value) {
        return new ClientboundPingPacket(with(value));
    }

    /** From a friend. */
    ServerboundPongPacket pong(int value) {
        return new ServerboundPongPacket(with(value));
    }

    static @Nullable Signal of(int number) {
        int at = number >> 16 & 0xF;
        return (number & MASK) == MARK && at < ALL.length ? ALL[at] : null;
    }

    static int value(int number) {
        return number & 0xFFFF;
    }

    /** What the host is asking, or null if this is any other message. */
    static @Nullable Signal of(Packet<?> packet) {
        return packet instanceof ClientboundPingPacket ping ? of(ping.getId()) : null;
    }

    static int value(Packet<?> packet) {
        return value(((ClientboundPingPacket) packet).getId());
    }
}
