package com.studiobing.retake;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Who gets into a world that's opened with this mod: only someone who has it too. A rewind has to put back everyone's game,
 * and one without this mod can't be stopped, slowed down or put back.
 *
 * <p>It's asked while they're still at the door, before anything about them is read. A game without this mod says by
 * itself that it doesn't understand the question.
 */
final class Door {
    static final Identifier QUESTION = Identifier.fromNamespaceAndPath(Retake.ID, "version");
    /** The first version of this mod that speaks {@link Signal#VERSION}. */
    private static final String SINCE = "0.49.0";

    static void prepare() {
        ServerLoginConnectionEvents.QUERY_START.register((handler, server, sender, synchronizer) -> {
            // Whoever opened the world has to get in no matter what.
            GameProfile who = handler.authenticatedProfile, host = server.getSingleplayerProfile();
            if (who != null && host != null && who.name().equalsIgnoreCase(host.name())) return;
            sender.sendPacket(QUESTION, version());
        });
        ServerLoginNetworking.registerGlobalReceiver(QUESTION, (server, handler, understood, answer, synchronizer, sender) -> {
            // A proxy like Velocity answers for the player, who is asked again once they're in (see Signal.HELLO). A server behind
            // one can't check accounts itself.
            if (!understood && !server.usesAuthentication()) return;
            Component why = reason(understood && answer.isReadable() ? answer.readVarInt() : 0);
            if (why != null) handler.disconnect(why);
        });
    }

    /** Both what the world asks with and what a game answers. */
    static FriendlyByteBuf version() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(Signal.VERSION);
        return buf;
    }

    /**
     * Why someone can't come in, or null if they can. Their game may not have this mod's texts.
     *
     * @param version what their game speaks, or 0 if it doesn't speak at all
     */
    static @Nullable Component reason(int version) {
        if (version == Signal.VERSION) return null;
        return version > Signal.VERSION ? Component.translatableWithFallback("retake.door.host_outdated", "Host needs a newer Retake mod")
                : Component.translatableWithFallback("retake.door.required", "Retake mod " + SINCE + " or newer required", SINCE);
    }

    private Door() {
    }
}
