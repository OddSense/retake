package com.studiobing.retake.ui;

import java.util.function.IntConsumer;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** A setting that's a whole number, with the lowest one on the left. */
final class NumberSlider extends AbstractSliderButton {
    private final String name;
    private final int least, steps;
    private final IntConsumer change;

    /** @param name of the text it shows, which gets the number put in */
    NumberSlider(int x, int y, int width, int height, String name, int least, int most, int now, IntConsumer change) {
        super(x, y, width, height, Component.empty(), 0);
        this.name = name;
        this.least = least;
        this.steps = most - least;
        this.change = change;
        value = place(now);
        updateMessage();
    }

    private double place(int number) {
        return (number - least) / (double) steps;
    }

    private int number() {
        return least + (int) Math.round(value * steps);
    }

    @Override
    public void updateMessage() {
        setMessage(Component.translatable(name, number()));
    }

    @Override
    public void applyValue() {
        value = place(number());
        change.accept(number());
    }

    /** The usual step of a slider is one pixel, and that would never get as far as the next number. */
    @Override
    public boolean keyPressed(KeyEvent input) {
        if (canChangeValue && (input.isLeft() || input.isRight())) {
            setValue(value + (input.isLeft() ? -1.0 : 1.0) / steps);
            return true;
        }
        return super.keyPressed(input);
    }
}
