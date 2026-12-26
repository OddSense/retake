package com.studiobing.retake;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.text.Text;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/** What a moderator's orders do in the game whose world it is, and what your own settings are. */
final class YourOrders extends Moderator.Game {
    @Override
    Wire.@Nullable Person you() {
        ClientPlayerEntity you = MinecraftClient.getInstance().player;
        return you == null ? null : new Wire.Person(you.getUuid(), you.getGameProfile().name());
    }

    @Override
    boolean busy() {
        return Timeline.isFrozen() || Curtain.up() || Checker.active();
    }

    @Override
    void save() {
        Timeline.requestSave(MinecraftClient.getInstance());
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
        MenuHold.start(MinecraftClient.getInstance());
    }

    @Override
    void picture(Party.Guest to, Save save) {
        Thumbnails.send(to, save);
    }

    @Override
    void handedToYou() {
        tellYou(MinecraftClient.getInstance());
    }

    /** You've just become the moderator, of your own world again or of someone else's. */
    static void tellYou(MinecraftClient client) {
        client.inGameHud.setOverlayMessage(Text.translatable("retake.moderator.now"), false);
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
