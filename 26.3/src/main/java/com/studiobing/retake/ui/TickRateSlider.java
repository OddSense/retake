package com.studiobing.retake.ui;

import com.studiobing.retake.Settings;
import com.studiobing.retake.SlowMotion;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** How slow slow motion is, as the ticks a second the game runs at: from 1 up to 10, which is half as fast as usual. */
final class TickRateSlider extends AbstractSliderButton {
    private static final int STEPS = SlowMotion.FASTEST - SlowMotion.SLOWEST;

    TickRateSlider(int x, int y, int width, int height) {
        super(x, y, width, height, Component.empty(), 0);
        value = place(Settings.slowTickRate());
        updateMessage();
    }

    private static double place(int rate) {
        return (rate - SlowMotion.SLOWEST) / (double) STEPS;
    }

    private int rate() {
        return SlowMotion.SLOWEST + (int) Math.round(value * STEPS);
    }

    @Override
    public void updateMessage() {
        setMessage(Component.translatable("retake.saves.slow_motion", rate()));
    }

    @Override
    public void applyValue() {
        value = place(rate());
        Settings.setSlowTickRate(rate());
    }

    /** The usual step of a slider is one pixel, and that would never get as far as the next number. */
    @Override
    public boolean keyPressed(KeyEvent input) {
        if (canChangeValue && (input.isLeft() || input.isRight())) {
            setValue(value + (input.isLeft() ? -1.0 : 1.0) / STEPS);
            return true;
        }
        return super.keyPressed(input);
    }
}
