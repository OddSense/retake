package com.studiobing.retake.ui;

import com.studiobing.retake.Moderator;
import com.studiobing.retake.Retake;
import com.studiobing.retake.RetakeClient;
import com.studiobing.retake.Wire;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/** Who gets to be the Retake Moderator next. Belongs to the saves menu, so everything stands still here too. */
public final class ModeratorScreen extends Screen {
    private static final int TOP = 32, BUTTON_W = 200, NARROW_W = 150, BUTTON_H = 20, GAP = 4;
    private static final int HEAD = 12, HEAD_INSET = 4;

    private final SavesScreen saves;
    private List<Wire.Person> people = List.of();
    /** One for each of them. */
    private final List<ButtonWidget> buttons = new ArrayList<>();

    ModeratorScreen(SavesScreen saves) {
        super(Text.translatable("retake.moderator.title"));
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
            buttons.add(addDrawableChild(ButtonWidget.builder(Text.literal(person.name()), b -> ask(person))
                    .dimensions(left + i / rows * (w + GAP), TOP + i % rows * (BUTTON_H + GAP), w, BUTTON_H).build()));
        }
        addDrawableChild(ButtonWidget.builder(ScreenTexts.CANCEL, b -> close()).dimensions((width - BUTTON_W) / 2, height - 28, BUTTON_W, BUTTON_H).build());
    }

    /** There's no way back without them, so one wrong click mustn't be enough. */
    private void ask(Wire.Person person) {
        client.setScreen(new ConfirmScreen(yes -> {
            if (!yes) {
                client.setScreen(this);
                return;
            }
            RetakeClient.handOver(person);
            saves.close();
        }, Text.translatable("retake.moderator.confirm", person.name()), Text.empty(), Text.translatable("retake.moderator.transfer"), ScreenTexts.CANCEL));
    }

    /** Someone may come or go in the meantime. */
    @Override
    public void tick() {
        super.tick();
        List<Wire.Person> now = RetakeClient.others();
        if (now.isEmpty()) close();
        else if (!now.equals(people)) clearAndInit();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        super.renderBackground(context, mouseX, mouseY, deltaTicks);
        context.fill(0, 0, width, height, 0x80000000);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        super.render(context, mouseX, mouseY, deltaTicks);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFFFFFFF);
        for (int i = 0; i < buttons.size(); i++) {
            ButtonWidget button = buttons.get(i);
            PlayerSkinDrawer.draw(context, skin(people.get(i)), button.getX() + HEAD_INSET, button.getY() + HEAD_INSET, HEAD);
        }
    }

    private SkinTextures skin(Wire.Person person) {
        PlayerListEntry entry = client.getNetworkHandler() == null ? null : client.getNetworkHandler().getPlayerListEntry(person.id());
        return entry == null ? DefaultSkinHelper.getSkinTextures(person.id()) : entry.getSkinTextures();
    }

    @Override
    public void close() {
        client.setScreen(saves);
    }

    @Override
    public boolean shouldPause() {
        return true;
    }
}
