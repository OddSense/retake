package com.studiobing.retake;

import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/** What a moderator's orders do in the game whose world it is, and what your own settings are. */
final class YourOrders extends Moderator.Game {
    @Override
    Wire.@Nullable Person you() {
        LocalPlayer you = Minecraft.getInstance().player;
        return you == null ? null : new Wire.Person(you.getUUID(), you.getGameProfile().name());
    }

    @Override
    boolean busy() {
        return Timeline.isFrozen() || Curtain.up() || Checker.active();
    }

    @Override
    void save() {
        Timeline.requestSave(Minecraft.getInstance());
    }

    @Override
    boolean saving() {
        return Timeline.saving();
    }

    @Override
    void rewind(Supplier<@Nullable Save> save, boolean stay) {
        Timeline.requestRewind(save, RetakeClient.rewindKey, stay, true);
    }

    @Override
    void rewindSeconds() {
        Timeline.requestRewind(Trail.back(), RetakeClient.secondsKey, false, true);
    }

    @Override
    void hold() {
        MenuHold.start(Minecraft.getInstance());
    }

    @Override
    void picture(Party.Guest to, Save save) {
        Thumbnails.send(to, save);
    }

    @Override
    void handedToYou() {
        tellYou(Minecraft.getInstance());
    }

    /** You've just become the moderator, of your own world again or of someone else's. */
    static void tellYou(Minecraft client) {
        client.gui.hud.setOverlayMessage(Component.translatable("retake.moderator.now"), false);
    }

    @Override
    int slowTickRate() {
        return Settings.slowTickRate();
    }

    @Override
    int seconds() {
        return Settings.rewindSeconds();
    }

    @Override
    boolean hasSecondsKey() {
        return !RetakeClient.secondsKey.isUnbound();
    }
}
