package com.studiobing.retake;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketListener;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * What the host's game and the moderator's tell each other when those are two different ones: orders one way, and what the
 * saves menu shows the other way. {@link Signal} can only carry a small number, so this has messages of its own.
 */
public final class Wire {
    /** What a moderator wants done. */
    enum Ask {
        SAVE,
        /** To the starred save, for as long as the key is held. */
        REWIND,
        /** To the save with this number, picked in the menu. */
        REWIND_TO,
        /** By their number of seconds. */
        REWIND_SECONDS,
        /** They've let go of the key, or pressed one if the saved frame was to stay. */
        LET_GO,
        SLOW_MOTION,
        /** Their menu opens (1) or closes (0). */
        MENU,
        /** What they've set in it, see {@link #settings}. */
        SETTINGS,
        STAR, DELETE, RENAME,
        /** Their game has no picture of this save. */
        PICTURE,
        /** Someone else gets to be the moderator. */
        HAND_OVER
    }

    private static final Ask[] ASKS = Ask.values();
    private static final int LONGEST_TEXT = 256, MOST_BYTES = 1_000_000, MOST = 10_000;

    record Order(Ask ask, int number, String text) implements CustomPacketPayload {
        static final Type<Order> ID = new Type<>(Identifier.fromNamespaceAndPath(Retake.ID, "order"));
        static final StreamCodec<FriendlyByteBuf, Order> CODEC = CustomPacketPayload.codec(Order::write, Order::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(ask.ordinal());
            buf.writeVarInt(number);
            buf.writeUtf(text, LONGEST_TEXT);
        }

        private static Order read(FriendlyByteBuf buf) {
            return new Order(ASKS[Math.clamp(buf.readVarInt(), 0, ASKS.length - 1)], buf.readVarInt(), buf.readUtf(LONGEST_TEXT));
        }

        @Override
        public Type<Order> type() {
            return ID;
        }
    }

    /** Someone who could be the moderator. */
    public record Person(UUID id, String name) {
    }

    /**
     * One save the way the menu shows it.
     *
     * @param name   the one it was given, or empty
     * @param joined who had just come in, or empty
     * @param there  whether there's a way back to it by now
     * @param keys   the ones that were held
     */
    record Entry(int number, String name, boolean initial, String joined, long madeAt, boolean there, List<String> keys) {
        static Entry of(Save save) {
            String name = save.name, joined = save.joined;
            return new Entry(save.number, name == null ? "" : name, save.initial, joined == null ? "" : joined, save.madeAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    save.canRewind(), save.heldKeys.stream().sorted().toList());
        }

        /** The two of them can be in different time zones. */
        LocalDateTime madeHere() {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(madeAt), ZoneId.systemDefault());
        }
    }

    /**
     * Everything a moderator's menu shows.
     *
     * @param yours  whether whoever gets this is the moderator. If not, the rest is empty
     * @param star   the number of the starred save, or -1
     * @param others who else could be
     */
    record Listing(boolean yours, List<Entry> saves, int star, List<Person> others) implements CustomPacketPayload {
        static final Type<Listing> ID = new Type<>(Identifier.fromNamespaceAndPath(Retake.ID, "listing"));
        static final StreamCodec<FriendlyByteBuf, Listing> CODEC = CustomPacketPayload.codec(Listing::write, Listing::read);
        static final Listing NOT_YOURS = new Listing(false, List.of(), -1, List.of());

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(yours);
            buf.writeVarInt(saves.size());
            for (Entry save : saves) {
                buf.writeVarInt(save.number);
                buf.writeUtf(save.name);
                buf.writeBoolean(save.initial);
                buf.writeUtf(save.joined);
                buf.writeLong(save.madeAt);
                buf.writeBoolean(save.there);
                buf.writeVarInt(save.keys.size());
                for (String key : save.keys) buf.writeUtf(key);
            }
            buf.writeVarInt(star);
            buf.writeVarInt(others.size());
            for (Person person : others) {
                buf.writeUUID(person.id);
                buf.writeUtf(person.name);
            }
        }

        private static Listing read(FriendlyByteBuf buf) {
            boolean yours = buf.readBoolean();
            List<Entry> saves = new ArrayList<>();
            for (int i = count(buf); i > 0; i--) {
                int number = buf.readVarInt();
                String name = buf.readUtf();
                boolean initial = buf.readBoolean();
                String joined = buf.readUtf();
                long madeAt = buf.readLong();
                boolean there = buf.readBoolean();
                List<String> keys = new ArrayList<>();
                for (int k = count(buf); k > 0; k--) keys.add(buf.readUtf());
                saves.add(new Entry(number, name, initial, joined, madeAt, there, keys));
            }
            int star = buf.readVarInt();
            List<Person> others = new ArrayList<>();
            for (int i = count(buf); i > 0; i--) others.add(new Person(buf.readUUID(), buf.readUtf()));
            return new Listing(yours, saves, star, others);
        }

        private static int count(FriendlyByteBuf buf) {
            return Math.clamp(buf.readVarInt(), 0, MOST);
        }

        @Override
        public Type<Listing> type() {
            return ID;
        }
    }

    /** What the host saw at a save, for a moderator whose own game has no picture of it. */
    record Picture(int number, byte[] png) implements CustomPacketPayload {
        static final Type<Picture> ID = new Type<>(Identifier.fromNamespaceAndPath(Retake.ID, "picture"));
        static final StreamCodec<FriendlyByteBuf, Picture> CODEC = CustomPacketPayload.codec(Picture::write, Picture::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(number);
            buf.writeByteArray(png);
        }

        private static Picture read(FriendlyByteBuf buf) {
            return new Picture(buf.readVarInt(), buf.readByteArray(MOST_BYTES));
        }

        @Override
        public Type<Picture> type() {
            return ID;
        }
    }

    // ================================================================ on a server, where nobody sees anything

    /**
     * What a server would like to have for the notes of a save, from a game that has just copied itself for it.
     *
     * @param picture whether it needs the picture too. Only the moderator's, because that's whose menu it's for
     */
    record Wanted(int number, boolean picture) implements CustomPacketPayload {
        static final Type<Wanted> ID = new Type<>(Identifier.fromNamespaceAndPath(Retake.ID, "wanted"));
        static final StreamCodec<FriendlyByteBuf, Wanted> CODEC = CustomPacketPayload.codec(Wanted::write, Wanted::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(number);
            buf.writeBoolean(picture);
        }

        private static Wanted read(FriendlyByteBuf buf) {
            return new Wanted(buf.readVarInt(), buf.readBoolean());
        }

        @Override
        public Type<Wanted> type() {
            return ID;
        }
    }

    /**
     * A piece of that. A game can only say so much at a time.
     *
     * @param last whether that's all of it
     */
    record Parcel(int number, boolean picture, boolean last, byte[] bytes) implements CustomPacketPayload {
        static final Type<Parcel> ID = new Type<>(Identifier.fromNamespaceAndPath(Retake.ID, "parcel"));
        static final StreamCodec<FriendlyByteBuf, Parcel> CODEC = CustomPacketPayload.codec(Parcel::write, Parcel::read);
        static final int MOST = 30_000;

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(number);
            buf.writeBoolean(picture);
            buf.writeBoolean(last);
            buf.writeByteArray(bytes);
        }

        private static Parcel read(FriendlyByteBuf buf) {
            return new Parcel(buf.readVarInt(), buf.readBoolean(), buf.readBoolean(), buf.readByteArray(MOST));
        }

        static List<Parcel> of(int number, boolean picture, byte[] all) {
            List<Parcel> out = new ArrayList<>();
            for (int at = 0; at == 0 || at < all.length; at += MOST) {
                int end = Math.min(all.length, at + MOST);
                out.add(new Parcel(number, picture, end == all.length, Arrays.copyOfRange(all, at, end)));
            }
            return out;
        }

        /** Any thread, but always the same one for the same friend. Returns the whole thing once it's all there. */
        byte @Nullable [] addTo(Party.Guest from) {
            int key = number << 1 | (picture ? 1 : 0);
            ByteArrayOutputStream all = from.parcels.computeIfAbsent(key, k -> new ByteArrayOutputStream());
            all.writeBytes(bytes);
            boolean over = all.size() > MOST_BYTES || from.parcels.size() > MOST_AT_ONCE;
            if (last || over) from.parcels.remove(key);
            return last && !over ? all.toByteArray() : null;
        }

        @Override
        public Type<Parcel> type() {
            return ID;
        }
    }

    private static final int MOST_AT_ONCE = 16;

    /**
     * The world on a server goes back to a save from before the server was started, which takes longer. A game shows the picture
     * until it's there.
     *
     * @param number the save, or -1 if it's over
     * @param stay   whether the saved frame stays until something is pressed
     * @param notes  what this game had to say at the save, or empty
     */
    record Reopening(int number, boolean stay, String notes, byte[] png) implements CustomPacketPayload {
        static final Type<Reopening> ID = new Type<>(Identifier.fromNamespaceAndPath(Retake.ID, "reopening"));
        static final Reopening OVER = new Reopening(-1, false, "", new byte[0]);
        static final StreamCodec<FriendlyByteBuf, Reopening> CODEC = CustomPacketPayload.codec(Reopening::write, Reopening::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeInt(number);
            buf.writeBoolean(stay);
            buf.writeUtf(notes, MOST_BYTES);
            buf.writeByteArray(png);
        }

        private static Reopening read(FriendlyByteBuf buf) {
            return new Reopening(buf.readInt(), buf.readBoolean(), buf.readUtf(MOST_BYTES), buf.readByteArray(MOST_BYTES));
        }

        @Override
        public Type<Reopening> type() {
            return ID;
        }
    }

    // ================================================================ sending and getting them

    /** What a game hears from the world it's in. */
    static final List<CustomPacketPayload.Type<? extends CustomPacketPayload>> TO_YOU = List.of(Listing.ID, Picture.ID, Wanted.ID, Reopening.ID);

    static void prepare() {
        PayloadTypeRegistry.serverboundPlay().register(Order.ID, Order.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Parcel.ID, Parcel.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Listing.ID, Listing.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Picture.ID, Picture.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Wanted.ID, Wanted.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Reopening.ID, Reopening.CODEC);
        // Without someone to give them to they'd never get as far as takes(). A game does the same for the others.
        ServerPlayNetworking.registerGlobalReceiver(Order.ID, (order, context) -> { });
        ServerPlayNetworking.registerGlobalReceiver(Parcel.ID, (parcel, context) -> { });
    }

    /**
     * Any thread: a message is about to get in line with the others. These don't: a rewind throws away everything that's
     * waiting, and letting go of the key has to be heard in the middle of one. Returns whether it was one of these.
     */
    public static boolean takes(PacketListener listener, Packet<?> packet) {
        if (packet instanceof ServerboundCustomPayloadPacket fromFriend && fromFriend.payload() instanceof Order order) {
            Moderator.hear(listener, order);
            return true;
        }
        if (packet instanceof ServerboundCustomPayloadPacket fromFriend && fromFriend.payload() instanceof Parcel parcel) {
            Side.here.receive(listener, parcel);
            return true;
        }
        if (packet instanceof ClientboundCustomPayloadPacket fromHost && ours(fromHost.payload())) {
            Side.here.hear(fromHost.payload());
            return true;
        }
        return false;
    }

    private static boolean ours(CustomPacketPayload fromHost) {
        return fromHost instanceof Listing || fromHost instanceof Picture || fromHost instanceof Wanted || fromHost instanceof Reopening;
    }

    /** @param seconds how far their Rewind Seconds key goes back, or 0 if they have none */
    static int settings(int slowTickRate, int seconds) {
        return slowTickRate | seconds << 8;
    }

    static int slowTickRate(int settings) {
        return Math.clamp(settings & 0xFF, SlowMotion.SLOWEST, SlowMotion.FASTEST);
    }

    static int seconds(int settings) {
        return Math.clamp(settings >> 8, 0, Settings.LONGEST_REWIND);
    }

    private Wire() {
    }
}
