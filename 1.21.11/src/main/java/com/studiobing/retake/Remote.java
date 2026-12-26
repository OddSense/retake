package com.studiobing.retake;

import com.studiobing.retake.ui.SavesScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.c2s.common.CustomPayloadC2SPacket;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Being the moderator of a friend's world (see {@link Moderator}). Your keys and your menu work like in your own one, but
 * everything they do is done by the host's game, and gets to yours the way it gets to everyone's (see {@link Follower}).
 *
 * <p>That's also why the menu takes a moment to open and close: it's only there while the whole world stands still, from
 * the same tick for everyone.
 *
 * <p>Render thread, except where it says otherwise.
 */
public final class Remote {
    /** What this does to your game. The tests have one that's a lot simpler. */
    static class Game {
        void send(Wire.Order order) {
            ClientPlayNetworkHandler handler = MinecraftClient.getInstance().getNetworkHandler();
            if (handler != null) handler.sendPacket(new CustomPayloadC2SPacket(order));
        }

        void list(Wire.Listing listing) {
            List<Save> now = new ArrayList<>();
            for (Wire.Entry entry : listing.saves()) {
                // The one your game copied has what you saw in its picture, not what the host did.
                Save save = Follower.copy(entry.number());
                if (save == null) save = Saves.numbered(entry.number());
                if (save == null) {
                    save = new Save(entry.number());
                    save.madeAt = entry.madeHere();
                    save.heldKeys = entry.keys();
                }
                save.name = entry.name().isEmpty() ? null : entry.name();
                save.joined = entry.joined().isEmpty() ? null : entry.joined();
                save.initial = entry.initial();
                // Your game's copy of an old one doesn't know, because that was made just now.
                if (save.reopened) save.heldKeys = entry.keys();
                save.there = entry.there();
                now.add(save);
            }
            Saves.replace(now, listing.star());
        }

        /** Returns false if it has to be asked again a little later. */
        boolean tellNotes(Wire.Wanted wanted) {
            return YourNotes.tell(MinecraftClient.getInstance(), wanted);
        }

        void picture(Wire.Picture picture) {
            Save save = Saves.numbered(picture.number());
            if (save != null) Thumbnails.receive(MinecraftClient.getInstance(), save, picture.png());
        }

        void handedToYou() {
            // Not really news, you were it before the server opened its world again.
            if (!Curtain.up()) YourOrders.tellYou(MinecraftClient.getInstance());
        }

        int settings() {
            return Wire.settings(Settings.slowTickRate(), RetakeClient.secondsKey.isUnbound() ? 0 : Settings.rewindSeconds());
        }

        /** Returns whether it's open now. Something else may have come up since the key was pressed. */
        boolean openMenu() {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.currentScreen != under) return false;
            client.setScreen(new SavesScreen(under));
            return true;
        }

        /** The world may have opened a chest in its place that you had clicked just before. */
        boolean menuShows() {
            return MenuHold.isMenu(MinecraftClient.getInstance().currentScreen);
        }

        void look(@Nullable KeyBinding key, boolean stay) {
            Timeline.expectRewind(key, stay);
        }

        boolean looks() {
            return Timeline.looks(MinecraftClient.getInstance());
        }

        long nanos() {
            return System.nanoTime();
        }
    }

    static Game game = new Game();

    private enum Menu {
        CLOSED,
        /** The host's game is being asked to stand still for it. */
        ASKED,
        OPEN,
        /** It's done, but the world hasn't carried on yet. */
        CLOSING
    }

    /** The host gets around to everything within a moment, or never. */
    private static final long GIVE_UP_NANOS = 3_000_000_000L;

    private static boolean on;
    private static final Queue<CustomPayload> news = new ConcurrentLinkedQueue<>();
    /** Saves a server would like to have your notes on, and hasn't got them yet. */
    private static final List<Wire.Wanted> wanted = new ArrayList<>();
    private static List<Wire.Person> others = List.of();
    private static int told = -1;
    private static Menu menu = Menu.CLOSED;
    private static long askedAt;
    /** The screen the menu opens on top of. */
    private static @Nullable Screen under;
    /** A rewind was asked for, and the host doesn't know yet that it doesn't have to be held anymore. */
    private static boolean looking;
    private static long lookingSince;

    /** Whether you're the moderator of a friend's world. */
    public static boolean on() {
        return on;
    }

    static List<Wire.Person> others() {
        return others;
    }

    static void reset() {
        on = false;
        news.clear();
        wanted.clear();
        others = List.of();
        told = -1;
        menu = Menu.CLOSED;
        under = null;
        looking = false;
        pictureSince = 0;
    }

    // ================================================================ what the host says

    /** Any thread. */
    static void hear(CustomPayload what) {
        // Leaving the world is what comes next, and everything else in here is thrown away with that.
        if (what instanceof Wire.Reopening reopening) Curtain.hear(reopening);
        else news.add(what);
    }

    /** Start of every frame. */
    static void onFrame() {
        for (CustomPayload what; (what = news.poll()) != null; ) {
            if (what instanceof Wire.Listing listing) list(listing);
            else if (what instanceof Wire.Wanted notes) wanted.add(notes);
            else if (what instanceof Wire.Picture picture && on) {
                pictureSince = 0;
                game.picture(picture);
            }
        }
        wanted.removeIf(game::tellNotes);
        if (menu == Menu.ASKED) {
            if (Follower.held()) {
                if (game.openMenu()) menu = Menu.OPEN;
                else closeMenu();
            } else if (game.nanos() - askedAt > GIVE_UP_NANOS) {
                closeMenu();
            }
        } else if (menu == Menu.OPEN && !game.menuShows()) {
            // Or everything would stand still for a menu that nobody can close.
            closeMenu();
        }
        if (!on) return;
        int settings = game.settings();
        if (settings != told) send(Wire.Ask.SETTINGS, told = settings);
        if (!looking) return;
        boolean never = !Follower.goingBack() && game.nanos() - lookingSince > GIVE_UP_NANOS;
        if (!never && game.looks()) return;
        looking = false;
        if (never) game.look(null, false);
        send(Wire.Ask.LET_GO, 0);
    }

    private static void list(Wire.Listing listing) {
        boolean was = on;
        on = listing.yours();
        others = listing.others();
        game.list(listing);
        if (on && !was) {
            told = -1;
            game.handedToYou();
        }
        // It would open the next time someone else's does.
        if (!on && menu == Menu.ASKED) closeMenu();
        if (!on && looking) {
            looking = false;
            game.look(null, false);
        }
    }

    // ================================================================ what you want

    static void send(Wire.Ask what, int number) {
        send(what, number, "");
    }

    static void send(Wire.Ask what, int number, String text) {
        game.send(new Wire.Order(what, number, text));
    }

    static void rewindToLast() {
        rewind(Wire.Ask.REWIND, 0, RetakeClient.rewindKey, false);
    }

    static void rewindTo(Save save) {
        rewind(Wire.Ask.REWIND_TO, save.number, RetakeClient.rewindKey, true);
    }

    /** The world was just opened again at this save, and you still want to look at it. */
    static void lookAt(Save save, boolean stay) {
        rewind(Wire.Ask.REWIND_TO, save.number, RetakeClient.rewindKey, stay);
    }

    static void rewindSeconds() {
        rewind(Wire.Ask.REWIND_SECONDS, 0, RetakeClient.secondsKey, false);
    }

    private static void rewind(Wire.Ask what, int number, KeyBinding key, boolean stay) {
        send(what, number);
        closeMenu();
        looking = true;
        lookingSince = game.nanos();
        game.look(key, stay);
    }

    // ================================================================ the menu

    static void askForMenu(@Nullable Screen over) {
        // While the world still waits for the last moderator's menu, this one would go away together with that.
        if (menu != Menu.CLOSED || Follower.held()) return;
        menu = Menu.ASKED;
        askedAt = game.nanos();
        under = over;
        send(Wire.Ask.MENU, 1);
    }

    /** Whether the menu in your game is up because the host's stands still. */
    public static boolean menuIsUp() {
        return menu == Menu.OPEN || menu == Menu.CLOSING;
    }

    /** It goes away once the world carries on. */
    public static void closeMenu() {
        if (menu != Menu.ASKED && menu != Menu.OPEN) return;
        menu = menu == Menu.OPEN ? Menu.CLOSING : Menu.CLOSED;
        send(Wire.Ask.MENU, 0);
    }

    /** The world carries on, or goes back. Returns whether the menu was up. */
    static boolean menuGone() {
        boolean up = menuIsUp();
        // Or the host's game could go on waiting for a menu that nobody has open.
        if (menu == Menu.OPEN) closeMenu();
        if (up) menu = Menu.CLOSED;
        return up;
    }

    /** What was on screen before the menu. */
    static @Nullable Screen under() {
        return under;
    }

    /** When a picture was asked for that isn't here yet, or 0. */
    private static long pictureSince;

    /** The menu is drawing this save and has nothing to show. One by one, or everything else would have to wait behind them. */
    public static void wantPicture(Save save) {
        if (!on || save.pictureAsked || !save.canRewind()) return;
        long now = game.nanos();
        if (pictureSince != 0 && now - pictureSince < GIVE_UP_NANOS) return;
        pictureSince = now;
        save.pictureAsked = true;
        send(Wire.Ask.PICTURE, save.number);
    }

    private Remote() {
    }
}
