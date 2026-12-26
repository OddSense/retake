package com.studiobing.retake.ui;

import com.studiobing.retake.Moderator;
import com.studiobing.retake.Retake;
import com.studiobing.retake.RetakeClient;
import com.studiobing.retake.Wire;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

/** Who gets to be the Retake Moderator next. Belongs to the saves menu, so everything stands still here too. */
public final class ModeratorScreen extends Screen {
    private static final int TOP = 32, BUTTON_W = 200, NARROW_W = 150, BUTTON_H = 20, GAP = 4;
    private static final int HEAD = 12, HEAD_INSET = 4;

    private final SavesScreen saves;
    private List<Wire.Person> people = List.of();
    /** One for each of them. */
    private final List<Button> buttons = new ArrayList<>();

    ModeratorScreen(SavesScreen saves) {
        super(Component.translatable("retake.moderator.title"));
        this.saves = saves;
    }

    @Override
    protected void init() {
        people = RetakeClient.others();
        buttons.clear();
        int rows = Math.max(1, (height - TOP - 36) / (BUTTON_H + GAP));
        int columns = Math.max(1, Math.ceilDiv(people.size(), rows));
        int w = columns == 1 ? BUTTON_W : Math.min(NARROW_W, (width - 20 + GAP) / columns - GAP);
        int left = (width - columns * (w + GAP) + GAP) / 2;
        for (int i = 0; i < people.size(); i++) {
            Wire.Person person = people.get(i);
            buttons.add(addRenderableWidget(Button.builder(Component.literal(person.name()), b -> ask(person))
                    .bounds(left + i / rows * (w + GAP), TOP + i % rows * (BUTTON_H + GAP), w, BUTTON_H).build()));
        }
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds((width - BUTTON_W) / 2, height - 28, BUTTON_W, BUTTON_H).build());
    }

    /** There's no way back without them, so one wrong click mustn't be enough. */
    private void ask(Wire.Person person) {
        minecraft.gui.setScreen(new ConfirmScreen(yes -> {
            if (!yes) {
                minecraft.gui.setScreen(this);
                return;
            }
            RetakeClient.handOver(person);
            saves.onClose();
        }, Component.translatable("retake.moderator.confirm", person.name()), Component.empty(), Component.translatable("retake.moderator.transfer"), CommonComponents.GUI_CANCEL));
    }

    /** Someone may come or go in the meantime. */
    @Override
    public void tick() {
        super.tick();
        List<Wire.Person> now = RetakeClient.others();
        if (now.isEmpty()) onClose();
        else if (!now.equals(people)) rebuildWidgets();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor context, int mouseX, int mouseY, float deltaTicks) {
        super.extractBackground(context, mouseX, mouseY, deltaTicks);
        context.fill(0, 0, width, height, 0x80000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float deltaTicks) {
        super.extractRenderState(context, mouseX, mouseY, deltaTicks);
        context.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        for (int i = 0; i < buttons.size(); i++) {
            Button button = buttons.get(i);
            PlayerFaceExtractor.extractRenderState(context, skin(people.get(i)), button.getX() + HEAD_INSET, button.getY() + HEAD_INSET, HEAD);
        }
    }

    private PlayerSkin skin(Wire.Person person) {
        PlayerInfo entry = minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(person.id());
        return entry == null ? DefaultPlayerSkin.get(person.id()) : entry.getSkin();
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(saves);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
