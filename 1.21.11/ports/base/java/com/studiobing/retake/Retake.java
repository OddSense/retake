package com.studiobing.retake;

import com.mojang.blaze3d.platform.InputConstants;
import com.studiobing.retake.state.Access;
import com.studiobing.retake.state.Luck;
import com.studiobing.retake.ui.SavesScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Retake: save a moment, rewind to it, and carry on so smoothly nobody watching a recording can tell.
 *
 * <p>Five keys: Save (I), Rewind (O, hold to look at the saved frame first), Rewind Seconds (comma, holds the same way), Saves
 * (L, the menu of every save) and Toggle Slow Motion (B). Only in a world you opened yourself, because rewinding needs both the
 * world and your game in the same program. Friends in it go along (see {@link Party}), and in theirs the keys do nothing.
 */
public final class Retake implements ClientModInitializer {
    public static final String ID = "retake";
    public static final Logger LOG = LoggerFactory.getLogger("Retake");

    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, "retake"));
    static KeyMapping saveKey;
    static KeyMapping rewindKey;
    static KeyMapping secondsKey;
    static KeyMapping savesKey;
    static KeyMapping slowKey;
    private static int worldsJoined;

    @Override
    public void onInitializeClient() {
        TakeLog.prepare();
        saveKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.retake.save", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_I, CATEGORY));
        rewindKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.retake.rewind", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, CATEGORY));
        secondsKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.retake.rewind_seconds", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_COMMA, CATEGORY));
        savesKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.retake.saves", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_L, CATEGORY));
        slowKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.retake.slow_motion", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            int left = worldsJoined;
            client.execute(() -> {
                // Might only run once the next world is already open, whose saves have to stay.
                if (left != worldsJoined) return;
                leaveWorld();
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            worldsJoined++;
            leaveWorld();
            Saves.load(client);
            CinematicCursor.prepare(client);
            // Behind the curtain everything has run before, and practicing would only delay it.
            if (!Curtain.up()) WarmUp.joined();
            InitialJoin.joined(client);
            Trail.joined();
        });
        ServerLifecycleEvents.SERVER_STARTED.register(Curtain::onServerStarted);
        ClientTickEvents.START_CLIENT_TICK.register(client -> Hitches.tickStarts());
        ClientTickEvents.END_CLIENT_TICK.register(client -> Hitches.tickEnds());
        ClientTickEvents.END_CLIENT_TICK.register(Retake::afterTick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                ClientCommandManager.literal("retake").then(ClientCommandManager.literal("check").executes(ctx -> {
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
        Party.onFrame();
        ScreenKeys.onFrame(client);
        MenuHold.onFrame(client);
        if (client.level != null) {
            GameClock.onFrame(client);
            onKeys(client);
            Follower.onFrame(client);
            Timeline.onFrameStart(client);
            Checker.onFrame(client);
        }
        SlowMotion.onFrame(client);
        CinematicCursor.onFrame(client);
    }

    /** Whether this key press belongs to one of our keys. */
    public static boolean isOurKey(KeyEvent input) {
        for (KeyMapping key : keys()) if (key.matches(input)) return true;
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
        Trail.tick(client);
    }

    /** Every frame and not every tick, because in slow motion the next one of those can be a whole second away. */
    private static void onKeys(Minecraft client) {
        if (!Party.inCharge(client)) {
            // Or all of them would happen at once in the next world.
            for (KeyMapping key : keys()) Access.forgetPresses(key);
            return;
        }
        if (Timeline.isFrozen() || Curtain.up() || Checker.active()) return;
        while (saveKey.consumeClick()) Timeline.requestSave(client);
        while (rewindKey.consumeClick()) rewindToLast();
        while (secondsKey.consumeClick()) Trail.rewind(client);
        while (savesKey.consumeClick()) {
            if (client.screen == null) client.setScreen(new SavesScreen(null));
        }
        while (slowKey.consumeClick()) SlowMotion.toggle();
    }

    static void rewindToLast() {
        Save save = Saves.current();
        if (save != null) Timeline.requestRewind(save, false);
    }

    /** A rewind chosen in the saves menu. There's no key to hold for it, so the saved frame stays until something is pressed. */
    public static void rewindTo(Minecraft client, Save save) {
        Timeline.requestRewind(save, true);
    }

    private static void leaveWorld() {
        Follower.reset();
        Timeline.reset();
        Saves.clear();
        Party.clear();
        // A rewind to before the world was closed leaves it too, but that's none of the player's business.
        if (!Curtain.up()) SlowMotion.off();
    }
}
