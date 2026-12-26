package com.studiobing.retake;

import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

/**
 * Who decides about time in your world. That's you, until you hand it to a friend in the saves menu. Then it's their keys and
 * their menu that count, and yours do nothing until they hand it on or leave. On a server it's whoever came in first, and
 * when they leave, whoever has been there the longest. An operator can choose someone else (see {@link RetakeCommand}).
 *
 * <p>The world and its saves stay in your game all the same. What the moderator wants done comes in as a {@link Wire.Order}
 * and happens here, as if you had pressed the key. This is the host's side of that, {@link Remote} is the moderator's.
 *
 * <p>Render thread, except where it says otherwise.
 */
public final class Moderator {
    /** What an order does, to your game or to a server. The tests have one that's a lot simpler. */
    abstract static class Game {
        /** The player whose game this is, or null on a server. */
        abstract Wire.@Nullable Person you();

        /** Your own keys wouldn't do anything right now either. */
        abstract boolean busy();

        abstract void save();

        /** Whether a save was asked for that isn't made yet. The menu would be in it. */
        abstract boolean saving();

        /** Which save it is only gets looked up once it happens. */
        abstract void rewind(Supplier<@Nullable Save> save, boolean stay);

        abstract void rewindSeconds();

        void slowMotion() {
            SlowMotion.toggle();
        }

        abstract void hold();

        abstract void picture(Party.Guest to, Save save);

        abstract void handedToYou();

        // What it goes by while nobody else is the moderator.

        abstract int slowTickRate();

        abstract int seconds();

        abstract boolean hasSecondsKey();

        long nanos() {
            return Util.getNanos();
        }

        /** Who should be the moderator if nobody is, or null. In your own world that's always you. */
        Party.@Nullable Guest next() {
            return null;
        }
    }

    static Game game = new OnServer.Orders();

    private record Sent(PacketListener from, Wire.Order order, long at) {
    }

    /** Only for when something's wrong with a save. By the game's clock, because in slow motion a tick can take a whole second. */
    private static final long MAX_WAIT_FOR_SAVE_NANOS = 250_000_000;

    /** The friend who's the moderator, or null if you are. On a server, nobody is then. */
    private static volatile Party.@Nullable Guest who;
    private static final Queue<Sent> orders = new ConcurrentLinkedQueue<>();
    /** They have the saves menu open. */
    private static volatile boolean menu;
    /** They haven't let go of the saved frame yet. */
    private static boolean looking;
    private static int slowTickRate, seconds;
    /** What their game last heard. */
    private static Wire.@Nullable Listing told;

    /** Whether it's you. Any thread. */
    static boolean you() {
        return who == null && Side.here.hosted();
    }

    static boolean is(PacketListener listener) {
        Party.Guest now = who;
        return now != null && now.listener == listener;
    }

    /** Who it is, or null if that's you or nobody. */
    static @Nullable UUID id() {
        Party.Guest now = who;
        return now == null ? null : now.person.id();
    }

    static boolean nobody() {
        return who == null && !Side.here.hosted();
    }

    /** Whether everything stands still because of a menu that isn't in your game. Any thread. */
    static boolean menu() {
        return menu;
    }

    static void menuGone() {
        menu = false;
    }

    /** Whether the saved frame stays for now. Only for someone who sees it: a game that couldn't go back by itself shows something else. */
    static boolean looking() {
        Party.Guest now = who;
        return looking && now != null && now.exact && Party.hands.connected(now);
    }

    // ================================================================ their settings

    static int slowTickRate() {
        return who == null ? game.slowTickRate() : slowTickRate;
    }

    static int rewindSeconds() {
        return who == null ? game.seconds() : seconds;
    }

    /** Whether there's a key to go back some seconds with. If not, nobody needs any quiet saves. */
    static boolean hasSecondsKey() {
        return who == null ? game.hasSecondsKey() : seconds > 0;
    }

    // ================================================================ handing it over

    /** Everyone it could be handed to. */
    static List<Wire.Person> others() {
        List<Wire.Person> all = new ArrayList<>();
        Wire.Person you = who == null ? null : game.you();
        if (you != null) all.add(you);
        all.addAll(Party.others(who));
        return all;
    }

    static void handOver(UUID to) {
        Wire.Person you = game.you();
        boolean toYou = you != null && you.id().equals(to);
        Party.Guest next = toYou ? null : Party.guest(to), before = who;
        if (next == before || next == null && !toYou) return;
        // They've just left. Whoever has it would lose it for nothing.
        if (next != null && !Party.hands.connected(next)) return;
        // Theirs are on the way.
        int rate = slowTickRate(), back = rewindSeconds();
        slowTickRate = rate;
        seconds = back;
        menu = looking = false;
        told = null;
        who = next;
        if (before != null) before.send(new ClientboundCustomPayloadPacket(Wire.Listing.NOT_YOURS));
        if (next == null) game.handedToYou();
        Retake.LOG.info("The Retake Moderator is {} now", next == null ? you.name() : next.person.name());
    }

    static void clear() {
        who = null;
        orders.clear();
        menu = looking = false;
        told = null;
    }

    // ================================================================ their orders

    /** Any thread: something a friend's game wants. */
    static void hear(PacketListener from, Wire.Order order) {
        orders.add(new Sent(from, order, game.nanos()));
        Side.here.wake();
    }

    /** Start of every frame, or before every tick of a server. */
    static void onFrame() {
        Party.Guest now = who;
        // The world stands still while their menu is open, so it doesn't notice by itself that they're gone.
        if (now != null && (!Party.here(now) || !Party.hands.connected(now))) {
            Retake.LOG.info("The Retake Moderator left");
            who = null;
            menu = looking = false;
        }
        if (who == null) {
            Party.Guest next = game.next();
            if (next != null) handOver(next.person.id());
        }
        for (Sent sent; (sent = orders.peek()) != null; ) {
            boolean opens = sent.order.ask() == Wire.Ask.MENU && sent.order.number() != 0;
            if (opens && game.saving() && game.nanos() - sent.at < MAX_WAIT_FOR_SAVE_NANOS) break;
            orders.poll();
            if (who != null && sent.from == who.listener) obey(sent.order);
        }
        tell();
    }

    private static void obey(Wire.Order order) {
        int number = order.number();
        switch (order.ask()) {
            case LET_GO -> looking = false;
            case SETTINGS -> {
                slowTickRate = Wire.slowTickRate(number);
                seconds = Wire.seconds(number);
            }
            case MENU -> {
                menu = number != 0 && !game.busy();
                if (menu) game.hold();
            }
            case HAND_OVER -> {
                try {
                    handOver(UUID.fromString(order.text()));
                } catch (IllegalArgumentException e) {
                    Retake.LOG.warn("That's nobody: {}", order.text());
                }
            }
            case SAVE -> {
                if (!game.busy()) game.save();
            }
            case SLOW_MOTION -> {
                if (!game.busy()) game.slowMotion();
            }
            case REWIND -> {
                // It may be one that's still being made.
                if (game.saving() || canRewind(Saves.current())) rewind(Saves::current, false);
            }
            case REWIND_TO -> {
                Save save = Saves.numbered(number);
                if (canRewind(save)) rewind(() -> save, true);
            }
            case REWIND_SECONDS -> {
                if (game.busy()) return;
                looking = true;
                game.rewindSeconds();
            }
            case STAR, DELETE, RENAME, PICTURE -> {
                Save save = Saves.numbered(number);
                if (save != null) change(order, save);
            }
        }
    }

    private static boolean canRewind(@Nullable Save save) {
        return save != null && save.canRewind();
    }

    private static void rewind(Supplier<@Nullable Save> save, boolean stay) {
        if (game.busy()) return;
        looking = true;
        game.rewind(save, stay);
    }

    private static void change(Wire.Order order, Save save) {
        switch (order.ask()) {
            case STAR -> {
                if (save.canRewind()) Saves.star(save);
            }
            case DELETE -> Saves.delete(save);
            case RENAME -> Saves.rename(save, order.text());
            default -> game.picture(who, save);
        }
    }

    /** Their menu always shows what yours would. */
    private static void tell() {
        Party.Guest to = who;
        if (to == null) return;
        Save starred = Saves.current();
        Wire.Listing now = new Wire.Listing(true, Saves.all.stream().map(Wire.Entry::of).toList(), starred == null ? -1 : starred.number, others());
        if (now.equals(told)) return;
        told = now;
        to.send(new ClientboundCustomPayloadPacket(now));
    }

    private Moderator() {
    }
}
