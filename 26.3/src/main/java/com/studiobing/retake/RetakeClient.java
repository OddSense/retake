package com.studiobing.retake;

import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.copy.ScreenRules;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.Luck;
import com.studiobing.retake.ui.SavesScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Retake in a game: the keys, the menu, and everything that happens around a frame.
 *
 * <p>Five keys: Save (I), Rewind (O, hold to look at the saved frame first), Rewind Seconds (comma, holds the same way), Saves
 * (L, the menu of every save) and Toggle Slow Motion (B). They work in a world you opened yourself, where friends go along (see
 * {@link Party}). In someone else's world, or on a server, they do nothing, unless you're the one who decides about time in
 * there (see {@link Moderator}).
 */
public final class RetakeClient implements ClientModInitializer {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(Retake.ID, "retake"));
    static KeyMapping saveKey;
    static KeyMapping rewindKey;
    static KeyMapping secondsKey;
    static KeyMapping savesKey;
    static KeyMapping slowKey;

    @Override
    public void onInitializeClient() {
        Side.here = new InGame();
        Moderator.game = new YourOrders();
        ScreenRules.add();
        ClientState.prepare();
        TakeLog.prepare();
        ClientLoginNetworking.registerGlobalReceiver(Door.QUESTION, (client, handler, question, callbacks) -> CompletableFuture.completedFuture(Door.version()));
        for (CustomPacketPayload.Type<? extends CustomPacketPayload> id : Wire.TO_YOU) ClientPlayNetworking.registerGlobalReceiver(id, (what, context) -> { });
        saveKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.retake.save", InputConstants.Type.KEYBOARD, InputConstants.KEY_I, CATEGORY));
        rewindKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.retake.rewind", InputConstants.Type.KEYBOARD, InputConstants.KEY_O, CATEGORY));
        secondsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.retake.rewind_seconds", InputConstants.Type.KEYBOARD, InputConstants.KEY_COMMA, CATEGORY));
        savesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.retake.saves", InputConstants.Type.KEYBOARD, InputConstants.KEY_L, CATEGORY));
        slowKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.retake.slow_motion", InputConstants.Type.KEYBOARD, InputConstants.KEY_B, CATEGORY));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            leaveWorld();
            Saves.load(client.getSingleplayerServer());
            CinematicCursor.prepare(client);
            // Behind the curtain everything has run before, and practicing would only delay it.
            if (!Curtain.up()) WarmUp.joined();
            InitialJoin.joined(client);
            Trail.joined();
        });
        ClientTickEvents.START_CLIENT_TICK.register(client -> Hitches.tickStarts());
        ClientTickEvents.END_CLIENT_TICK.register(client -> Hitches.tickEnds());
        ClientTickEvents.END_CLIENT_TICK.register(RetakeClient::afterTick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                ClientCommands.literal("retake").then(ClientCommands.literal("check").executes(ctx -> {
                    Minecraft client = Minecraft.getInstance();
                    client.execute(() -> Checker.start(client));
                    return 1;
                }))));
    }

    /** Start of every frame (render thread), before anything in the frame runs. */
    public static void onFrameStart(Minecraft client) {
        Luck.onRenderThread();
        Hitches.onFrame();
        Curtain.onFrame(client);
        Party.onFrame(Timeline.clientFrozen);
        ScreenKeys.onFrame(client);
        MenuHold.onFrame(client);
        // After that one: a menu in someone else's game ends the way one in yours does, a frame after the world runs again.
        if (client.getSingleplayerServer() != null) Moderator.onFrame();
        else Remote.onFrame();
        if (client.level != null) {
            GameClock.onFrame(client);
            onKeys(client);
            Follower.onFrame(client);
            Timeline.onFrameStart(client);
            openAskedMenu(client);
            Checker.onFrame(client);
        }
        SlowFrames.onFrame(client);
        CinematicCursor.onFrame(client);
    }

    /** Whether this key press belongs to one of our keys. */
    public static boolean isOurKey(KeyEvent input) {
        for (KeyMapping key : keys()) if (key.matches(input)) return true;
        return false;
    }

    /** Whether one of ours is on this key and does something right now. Then it isn't for the game's list of friends. */
    public static boolean wants(Minecraft client, InputConstants.Key pressed) {
        if (client.level == null || !inCharge(client)) return false;
        for (KeyMapping key : keys()) if (key.matches(pressed)) return true;
        return false;
    }

    static KeyMapping[] keys() {
        return new KeyMapping[]{saveKey, rewindKey, secondsKey, savesKey, slowKey};
    }

    private static void afterTick(Minecraft client) {
        if (client.level == null || Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        WarmUp.tick(client);
        Timeline.tick(client);
        InitialJoin.tick(client);
        boolean loading = client.gui.screen() instanceof LevelLoadingScreen;
        Trail.missing(loading || Moderator.you() && client.player != null && client.player.isDeadOrDying());
        Trail.watch();
        if (menuNext != null || MenuHold.on()) return;
        // Initial Join is worth more, and so are the first moments after it.
        if (Trail.due(WarmUp.done()) && !InitialJoin.waiting() && !loading) Timeline.requestQuiet(client);
    }

    /** Every frame and not every tick, because in slow motion the next one of those can be a whole second away. */
    private static void onKeys(Minecraft client) {
        if (!inCharge(client)) {
            // Or all of them would happen at once in the next world.
            for (KeyMapping key : keys()) Access.forgetPresses(key);
            return;
        }
        if (Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        while (saveKey.consumeClick()) save(client);
        while (rewindKey.consumeClick()) {
            Access.forgetOthers(rewindKey, keys());
            rewindToLast();
        }
        while (secondsKey.consumeClick()) {
            Access.forgetOthers(secondsKey, keys());
            rewindSeconds(client);
        }
        while (savesKey.consumeClick()) {
            // Advancements have the same one. In someone else's world the menu only opens once they've answered, which is too late.
            Access.forgetOthers(savesKey, keys());
            if (client.gui.screen() == null) openMenu(client, null);
        }
        while (slowKey.consumeClick()) slowMotion();
    }

    // ================================================================ what the keys and the menu do, in your world or a friend's

    /** Whether this game's keys and menu are the ones that count. */
    static boolean inCharge(Minecraft client) {
        return client.getSingleplayerServer() != null ? Moderator.you() : Remote.on();
    }

    static void save(Minecraft client) {
        if (!Remote.on()) Timeline.requestSave(client);
        else if (client.player != null && !client.player.isDeadOrDying()) Remote.send(Wire.Ask.SAVE, 0);
    }

    static void rewindToLast() {
        if (Remote.on()) {
            if (Saves.current() != null) Remote.rewindToLast();
        } else if (Saves.current() != null || Timeline.inProgress() != null) {
            // Which one that is only shows then: it may be one that's still being made.
            Timeline.requestRewind(Saves::current, rewindKey, false, false);
        }
    }

    static void rewindSeconds(Minecraft client) {
        if (Remote.on()) Remote.rewindSeconds();
        else Timeline.requestRewind(Trail.back(), secondsKey, false, false);
    }

    /** A rewind chosen in the saves menu. There's no key to hold for it, so the saved frame stays until something is pressed. */
    public static void rewindTo(Minecraft client, Save save) {
        if (Remote.on()) Remote.rewindTo(save);
        else Timeline.requestRewind(save, true);
    }

    static void slowMotion() {
        if (Remote.on()) Remote.send(Wire.Ask.SLOW_MOTION, 0);
        else SlowMotion.toggle();
    }

    static void openMenu(Minecraft client, @Nullable Screen over) {
        if (Remote.on()) Remote.askForMenu(over);
        else if (menuNext == null) menuNext = new MenuWish(over, Util.getNanos());
    }

    private record MenuWish(@Nullable Screen over, long since) {
    }

    private static @Nullable MenuWish menuNext;

    /** Once no save is being made anymore, because that would have the menu in it. Nearly always that's in the same frame. */
    private static void openAskedMenu(Minecraft client) {
        MenuWish asked = menuNext;
        if (asked == null) return;
        boolean late = Timeline.isFrozen() || Curtain.up() || client.gui.screen() != asked.over;
        if (!late && Timeline.saving() && Util.getNanos() - asked.since < Timeline.MAX_WAIT_FOR_SAVE_NANOS) return;
        menuNext = null;
        if (!late) client.gui.setScreen(new SavesScreen(asked.over));
    }

    /** Everyone who could be the moderator instead of you. */
    public static List<Wire.Person> others() {
        return Remote.on() ? Remote.others() : Moderator.others();
    }

    public static void handOver(Wire.Person to) {
        if (Remote.on()) Remote.send(Wire.Ask.HAND_OVER, 0, to.id().toString());
        else Moderator.handOver(to.id());
    }

    /**
     * Your game is about to leave the world, or a server sends it out for a moment. This has to happen first: a world that
     * stands still for this mod never closes, and one with saves takes its time for every last one of them.
     */
    public static void onLeaving(Minecraft client) {
        try {
            Curtain.listen(client);
            Curtain.leaving();
            Timeline.leave(client);
            leaveWorld();
            // In slow motion the world would take up to twenty times as long to close.
            if (SlowMotion.slowed()) SlowFrames.onFrame(client);
        } catch (RuntimeException e) {
            Retake.LOG.error("Couldn't tidy up before leaving", e);
            Side.frozen = Timeline.clientFrozen = false;
        }
    }

    private static void leaveWorld() {
        menuNext = null;
        Checker.stop();
        Follower.reset();
        Timeline.reset();
        Saves.clear();
        Party.clear();
        // A rewind to before the world was closed leaves it too, but that's none of the player's business.
        if (!Curtain.up()) SlowMotion.off();
    }
}
