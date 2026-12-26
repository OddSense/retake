package com.studiobing.retake;

import com.studiobing.retake.copy.ScreenRules;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.ClientState;
import com.studiobing.retake.state.Luck;
import com.studiobing.retake.ui.SavesScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.world.LevelLoadingScreen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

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
    private static final KeyBinding.Category CATEGORY = KeyBinding.Category.create(Identifier.of(Retake.ID, "retake"));
    static KeyBinding saveKey;
    static KeyBinding rewindKey;
    static KeyBinding secondsKey;
    static KeyBinding savesKey;
    static KeyBinding slowKey;

    @Override
    public void onInitializeClient() {
        Side.here = new InGame();
        Moderator.game = new YourOrders();
        ScreenRules.add();
        ClientState.prepare();
        TakeLog.prepare();
        ClientLoginNetworking.registerGlobalReceiver(Door.QUESTION, (client, handler, question, callbacks) -> CompletableFuture.completedFuture(Door.version()));
        for (CustomPayload.Id<? extends CustomPayload> id : Wire.TO_YOU) ClientPlayNetworking.registerGlobalReceiver(id, (what, context) -> { });
        saveKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.retake.save", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_I, CATEGORY));
        rewindKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.retake.rewind", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_O, CATEGORY));
        secondsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.retake.rewind_seconds", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_COMMA, CATEGORY));
        savesKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.retake.saves", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_L, CATEGORY));
        slowKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.retake.slow_motion", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            leaveWorld();
            Saves.load(client.getServer());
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
                ClientCommandManager.literal("retake").then(ClientCommandManager.literal("check").executes(ctx -> {
                    MinecraftClient client = MinecraftClient.getInstance();
                    client.execute(() -> Checker.start(client));
                    return 1;
                }))));
    }

    /** Start of every frame (render thread), before anything in the frame runs. */
    public static void onFrameStart(MinecraftClient client) {
        Luck.onRenderThread();
        Hitches.onFrame();
        Curtain.onFrame(client);
        Party.onFrame(Timeline.clientFrozen);
        ScreenKeys.onFrame(client);
        MenuHold.onFrame(client);
        // After that one: a menu in someone else's game ends the way one in yours does, a frame after the world runs again.
        if (client.getServer() != null) Moderator.onFrame();
        else Remote.onFrame();
        if (client.world != null) {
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
    public static boolean isOurKey(KeyInput input) {
        for (KeyBinding key : keys()) if (key.matchesKey(input)) return true;
        return false;
    }

    static KeyBinding[] keys() {
        return new KeyBinding[]{saveKey, rewindKey, secondsKey, savesKey, slowKey};
    }

    private static void afterTick(MinecraftClient client) {
        if (client.world == null || Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        WarmUp.tick(client);
        Timeline.tick(client);
        InitialJoin.tick(client);
        boolean loading = client.currentScreen instanceof LevelLoadingScreen;
        Trail.missing(loading || Moderator.you() && client.player != null && client.player.isDead());
        Trail.watch();
        if (menuNext != null || MenuHold.on()) return;
        // Initial Join is worth more, and so are the first moments after it.
        if (Trail.due(WarmUp.done()) && !InitialJoin.waiting() && !loading) Timeline.requestQuiet(client);
    }

    /** Every frame and not every tick, because in slow motion the next one of those can be a whole second away. */
    private static void onKeys(MinecraftClient client) {
        if (!inCharge(client)) {
            // Or all of them would happen at once in the next world.
            for (KeyBinding key : keys()) Access.forgetPresses(key);
            return;
        }
        if (Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        while (saveKey.wasPressed()) save(client);
        while (rewindKey.wasPressed()) {
            Access.forgetOthers(rewindKey, keys());
            rewindToLast();
        }
        while (secondsKey.wasPressed()) {
            Access.forgetOthers(secondsKey, keys());
            rewindSeconds(client);
        }
        while (savesKey.wasPressed()) {
            // Advancements have the same one. In someone else's world the menu only opens once they've answered, which is too late.
            Access.forgetOthers(savesKey, keys());
            if (client.currentScreen == null) openMenu(client, null);
        }
        while (slowKey.wasPressed()) slowMotion();
    }

    // ================================================================ what the keys and the menu do, in your world or a friend's

    /** Whether this game's keys and menu are the ones that count. */
    static boolean inCharge(MinecraftClient client) {
        return client.getServer() != null ? Moderator.you() : Remote.on();
    }

    static void save(MinecraftClient client) {
        if (!Remote.on()) Timeline.requestSave(client);
        else if (client.player != null && !client.player.isDead()) Remote.send(Wire.Ask.SAVE, 0);
    }

    static void rewindToLast() {
        if (Remote.on()) {
            if (Saves.current() != null) Remote.rewindToLast();
        } else if (Saves.current() != null || Timeline.inProgress() != null) {
            // Which one that is only shows then: it may be one that's still being made.
            Timeline.requestRewind(Saves::current, rewindKey, false, false);
        }
    }

    static void rewindSeconds(MinecraftClient client) {
        if (Remote.on()) Remote.rewindSeconds();
        else Timeline.requestRewind(Trail.back(), secondsKey, false, false);
    }

    /** A rewind chosen in the saves menu. There's no key to hold for it, so the saved frame stays until something is pressed. */
    public static void rewindTo(MinecraftClient client, Save save) {
        if (Remote.on()) Remote.rewindTo(save);
        else Timeline.requestRewind(save, true);
    }

    static void slowMotion() {
        if (Remote.on()) Remote.send(Wire.Ask.SLOW_MOTION, 0);
        else SlowMotion.toggle();
    }

    static void openMenu(MinecraftClient client, @Nullable Screen over) {
        if (Remote.on()) Remote.askForMenu(over);
        else if (menuNext == null) menuNext = new MenuWish(over, Util.getMeasuringTimeNano());
    }

    private record MenuWish(@Nullable Screen over, long since) {
    }

    private static @Nullable MenuWish menuNext;

    /** Once no save is being made anymore, because that would have the menu in it. Nearly always that's in the same frame. */
    private static void openAskedMenu(MinecraftClient client) {
        MenuWish asked = menuNext;
        if (asked == null) return;
        boolean late = Timeline.isFrozen() || Curtain.up() || client.currentScreen != asked.over;
        if (!late && Timeline.saving() && Util.getMeasuringTimeNano() - asked.since < Timeline.MAX_WAIT_FOR_SAVE_NANOS) return;
        menuNext = null;
        if (!late) client.setScreen(new SavesScreen(asked.over));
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
    public static void onLeaving(MinecraftClient client) {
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
