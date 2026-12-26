package com.studiobing.retake.state;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What only your game knows about you at a save: how fast you were going, whether you sprinted, how far your view had zoomed out
 * for it, where in its swing your hand was. The world's files have none of that, so it's written down next to them. Otherwise
 * you'd stand still for a moment after going back to a save from an earlier session, and your hand would come up from below.
 *
 * <p>These fields are what's in the save's notes. {@link YourBody} fills them in and puts them back.
 */
public final class Stance {
    /** Your game is up to a tick ahead of the world, and maybe already in another one. */
    String world;
    double x, y, z, lastX, lastY, lastZ;
    double speedX, speedY, speedZ;
    float yaw, pitch, lastYaw, lastPitch;
    boolean sprinting, swimming, crouching, rowing, onGround;
    String pose;
    double fallen;
    float walked, nextStep;
    /** Forward, back, left, right, jump, sneak, sprint. The game compares with these to notice a key that was just pressed. */
    boolean[] pressed = new boolean[7];
    int gliding, hurt, mostHurt, dying, asleep, age;
    float hurtFrom;

    /** F5, F1, and the camera that glides. */
    String perspective;
    boolean noHud, smoothCamera;
    /** F3 and what it shows. */
    boolean f3;
    Map<String, String> f3Lines;
    /** Keys that are set to toggle. */
    int[] toggles = {};

    /** The body and the head, which others and the view from behind show. */
    float bodyYaw, lastBodyYaw, headYaw, lastHeadYaw;
    float limbSpeed, lastLimbSpeed, limbProgress, leaning, lastLeaning;

    /** The view: its height, the zoom, and how it bobs while walking. */
    float eyeHeight, lastEyeHeight, zoom, lastZoom;
    /** That one also has the cape in it, which hangs behind you. */
    long[] walk = {}, wings = {};
    float nausea, lastNausea;
    int underWater;
    float darkEdges;

    /** The hand lags behind when you turn, goes down when you pick another item, and swings. */
    float handYaw, lastHandYaw, handPitch, lastHandPitch;
    float mainHand, lastMainHand, offHand, lastOffHand;
    boolean swinging, swingsOffHand;
    int swingTicks;
    float swing, lastSwing;
    int sinceAttack, sinceEquip;
    /** How long the held item's name still shows. */
    int nameTicks;

    /** Where water, lava and fire are in their pictures. Everything with the same pictures shows the same one. */
    Map<String, int[]> pictures = new TreeMap<>();
    /** Where the rain is. */
    int skyTicks;

    /** What you're steering. The world waits to hear from your game where it goes. */
    boolean steering;
    double rideSpeedX, rideSpeedY, rideSpeedZ;
    float boatTurn;
    float[] paddles = {};

    List<Other> others = new ArrayList<>();
    List<Block> blocks = new ArrayList<>();

    /** The notes can only hold real numbers, or none of them would be written. Another mod may have made something else of one. */
    Stance written() {
        try {
            for (Field f : Stance.class.getDeclaredFields()) {
                if (f.getType() == double.class && !Double.isFinite(f.getDouble(this))) f.setDouble(this, 0);
                if (f.getType() == float.class && !Float.isFinite(f.getFloat(this))) f.setFloat(this, 0);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        return this;
    }

    /** A block that moves, and only in your game: see {@link MovingBlocks}. */
    static final class Block {
        int x, y, z;
        /** Whether somebody has it open. */
        boolean open;
        long[] numbers;
    }

    /** Something near you. Your game draws it a bit behind where the world has it, and knows alone how far its legs are. */
    static final class Other {
        String who;
        int age;
        /** Where in its spin an item is. */
        float spin;
        /** x, y, z, the same a tick earlier, and then the same for where it looks. */
        double[] place;
        /** The body, the head and the legs, for whatever has them. */
        float @Nullable [] body;
        int hurt, mostHurt, dying;
    }
}
