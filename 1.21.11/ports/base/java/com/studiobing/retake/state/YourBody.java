package com.studiobing.retake.state;

import com.studiobing.retake.copy.Copier;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientAvatarState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ElytraAnimationState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.WalkAnimationState;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.Vec3;

/** You in a world that was just opened, which to the game is somebody new. Everything here is on the render thread. */
public final class YourBody {
    /** By then nothing glides anymore. */
    private static final int LONG_ENOUGH = 1000;
    /** Further than anyone gets in a tick. The world has you somewhere else then, and it knows better. */
    static final double MOST_AHEAD = 10;

    /** The hand comes up, the item's name shows, the view rises to eye height and more, all in the first moments. Skips that. */
    public static void settle(Minecraft client) {
        LocalPlayer you = client.player;
        ItemInHandRenderer hands = client.getEntityRenderDispatcher().getItemInHandRenderer();
        hands.mainHandItem = you.getMainHandItem();
        hands.offHandItem = you.getOffhandItem();
        float raised = you.isHandsBusy() ? 0 : 1;
        hands.mainHandHeight = hands.oMainHandHeight = raised;
        hands.offHandHeight = hands.oOffHandHeight = raised;
        // Or it counts as having just been picked, which lowers the hand and makes the first hit a weak one.
        you.lastItemInMainHand = you.getMainHandItem().copy();
        you.attackStrengthTicker = you.itemSwapTicker = FirstTicks.RESTED;
        client.gui.lastToolHighlight = you.getInventory().getSelectedItem();
        client.gui.toolHighlightTimer = 0;
        // How to get off again, if you were riding.
        client.gui.overlayMessageTime = 0;
        // To the game you were just healed, and it counts the time for that by the clock that's about to be set back.
        client.gui.healthBlinkTime = 0;
        client.gui.lastHealth = client.gui.displayHealth = Mth.ceil(you.getHealth());
        // A wither turns the sky dark within a second.
        client.gameRenderer.darkenWorldAmount = client.gameRenderer.darkenWorldAmountO = client.gui.getBossOverlay().shouldDarkenScreen() ? 1 : 0;

        you.yBob = you.yBobO = you.getYRot();
        you.xBob = you.xBobO = you.getXRot();
        you.yHeadRot = you.yHeadRotO = you.yBodyRot = you.yBodyRotO = you.getYRot();
        dive(you);
        you.waterVisionTime = you.isEyeInFluid(FluidTags.WATER) ? LONG_ENOUGH : 0;
        for (int i = 0; i < LONG_ENOUGH; i++) client.gui.updateVignetteBrightness(you);
        for (int i = 0; i < 40; i++) {
            client.gameRenderer.getMainCamera().tick();
            // A cape hangs behind where you were.
            you.avatarState().tick(you.position(), you.getDeltaMovement());
        }
        FirstTicks.wake(client.level);
        // Or it would be drawn as if it still stood still, until your game's next tick.
        client.level.tickRateManager().tick();
    }

    /** Normally you'd only find out in your first tick that you're in water, and it would look murky until then. */
    private static void dive(LocalPlayer you) {
        Vec3 speed = you.getDeltaMovement();
        you.updateInWaterStateAndDoFluidPushing();
        for (int i = 0; i < 2; i++) you.updateFluidOnEyes();
        // A current pushes.
        you.setDeltaMovement(speed);
    }

    /** At a save. */
    public static Stance now(Minecraft client) {
        LocalPlayer you = client.player;
        Stance s = new Stance();
        s.world = world(client);
        s.x = you.getX();
        s.y = you.getY();
        s.z = you.getZ();
        s.lastX = you.xo;
        s.lastY = you.yo;
        s.lastZ = you.zo;
        Vec3 speed = you.getDeltaMovement();
        s.speedX = speed.x;
        s.speedY = speed.y;
        s.speedZ = speed.z;
        s.yaw = you.getYRot();
        s.pitch = you.getXRot();
        s.lastYaw = you.yRotO;
        s.lastPitch = you.xRotO;
        s.sprinting = you.isSprinting();
        s.swimming = you.isSwimming();
        s.crouching = you.crouching;
        s.rowing = you.handsBusy;
        s.onGround = you.onGround();
        s.pose = you.getPose().name();
        s.fallen = you.fallDistance;
        s.walked = you.moveDist;
        s.nextStep = you.nextStep;
        Input keys = you.input.keyPresses;
        s.pressed = new boolean[]{keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), keys.shift(), keys.sprint()};
        s.gliding = you.fallFlyTicks;
        s.hurt = you.hurtTime;
        s.mostHurt = you.hurtDuration;
        s.dying = you.deathTime;
        s.asleep = you.sleepCounter;
        s.age = you.tickCount;
        s.hurtFrom = you.hurtDir;
        s.perspective = client.options.getCameraType().name();
        s.noHud = client.options.hideGui;
        s.smoothCamera = client.options.smoothCamera;
        DebugLines debug = DebugLines.now(client);
        s.f3 = debug.open();
        s.f3Lines = debug.written();
        s.toggles = Access.toggles(client.options);

        s.bodyYaw = you.yBodyRot;
        s.lastBodyYaw = you.yBodyRotO;
        s.headYaw = you.yHeadRot;
        s.lastHeadYaw = you.yHeadRotO;
        WalkAnimationState limbs = you.walkAnimation;
        s.limbSpeed = limbs.speed;
        s.lastLimbSpeed = limbs.speedOld;
        s.limbProgress = limbs.position;
        s.leaning = you.swimAmount;
        s.lastLeaning = you.swimAmountO;

        GameRenderer view = client.gameRenderer;
        Camera camera = view.getMainCamera();
        s.eyeHeight = camera.eyeHeight;
        s.lastEyeHeight = camera.eyeHeightOld;
        s.zoom = view.fovModifier;
        s.lastZoom = view.oldFovModifier;
        s.walk = Copier.numbers(you.avatarState(), ClientAvatarState.class);
        s.wings = Copier.numbers(you.elytraAnimationState, ElytraAnimationState.class);
        s.nausea = you.portalEffectIntensity;
        s.lastNausea = you.oPortalEffectIntensity;
        s.underWater = you.waterVisionTime;
        s.darkEdges = client.gui.vignetteBrightness;

        s.handYaw = you.yBob;
        s.lastHandYaw = you.yBobO;
        s.handPitch = you.xBob;
        s.lastHandPitch = you.xBobO;
        ItemInHandRenderer hands = client.getEntityRenderDispatcher().getItemInHandRenderer();
        s.mainHand = hands.mainHandHeight;
        s.lastMainHand = hands.oMainHandHeight;
        s.offHand = hands.offHandHeight;
        s.lastOffHand = hands.oOffHandHeight;
        s.swinging = you.swinging;
        s.swingsOffHand = you.swingingArm == InteractionHand.OFF_HAND;
        s.swingTicks = you.swingTime;
        s.swing = you.attackAnim;
        s.lastSwing = you.oAttackAnim;
        s.sinceAttack = you.attackStrengthTicker;
        s.sinceEquip = you.itemSwapTicker;
        s.nameTicks = client.gui.toolHighlightTimer;

        Entity ride = steered(you);
        if (ride != null) {
            s.steering = true;
            Vec3 goes = ride.getDeltaMovement();
            s.rideSpeedX = goes.x;
            s.rideSpeedY = goes.y;
            s.rideSpeedZ = goes.z;
            if (ride instanceof AbstractBoat boat) {
                s.boatTurn = boat.deltaRotation;
                s.paddles = boat.paddlePositions.clone();
            }
        }
        s.others = Nearby.now(client);
        MovingBlocks.note(client, s.blocks);
        Access.notePictures(client.getTextureManager(), s.pictures);
        s.skyTicks = client.levelRenderer.ticks;
        return s.written();
    }

    private static String world(Minecraft client) {
        return client.level.dimension().identifier().toString();
    }

    /** What you're riding, if it goes where you want. */
    private static @Nullable Entity steered(LocalPlayer you) {
        Entity ride = you.getRootVehicle();
        return ride != you && ride.isLocalInstanceAuthoritative() ? ride : null;
    }

    /** Right before a reopened save is copied, after {@link #settle}. */
    public static void take(Minecraft client, Stance s) {
        LocalPlayer you = client.player;
        Access.showPictures(client.getTextureManager(), s.pictures);
        client.levelRenderer.ticks = s.skyTicks;
        boolean there = world(client).equals(s.world);
        if (there) {
            Entity ride = s.steering ? steered(you) : null;
            Nearby.take(client, s.others, ride);
            if (s.blocks != null) MovingBlocks.show(client, s.blocks);
            if (ride != null) ride.setDeltaMovement(s.rideSpeedX, s.rideSpeedY, s.rideSpeedZ);
            if (ride instanceof AbstractBoat boat) {
                boat.deltaRotation = s.boatTurn;
                System.arraycopy(s.paddles, 0, boat.paddlePositions, 0, Math.min(s.paddles.length, boat.paddlePositions.length));
            }
        }
        // The world knows in which bed you are, and puts you in it.
        if (!you.isSleeping() && !Pose.SLEEPING.name().equals(s.pose)) {
            // First, because it decides how tall you are.
            Arrays.stream(Pose.values()).filter(pose -> pose.name().equals(s.pose)).findFirst().ifPresent(you::setPose);
            if (there && you.position().closerThan(new Vec3(s.x, s.y, s.z), MOST_AHEAD)) {
                // Where you sit follows from what you ride.
                if (!you.isPassenger()) you.setPos(s.x, s.y, s.z);
                you.xo = you.xOld = s.lastX;
                you.yo = you.yOld = s.lastY;
                you.zo = you.zOld = s.lastZ;
                dive(you);
            }
            you.setDeltaMovement(s.speedX, s.speedY, s.speedZ);
            you.setOnGround(s.onGround);
        }
        you.fallDistance = s.fallen;
        you.moveDist = s.walked;
        you.nextStep = s.nextStep;
        boolean[] keys = s.pressed;
        if (keys.length == 7) you.input.keyPresses = new Input(keys[0], keys[1], keys[2], keys[3], keys[4], keys[5], keys[6]);
        you.fallFlyTicks = s.gliding;
        you.hurtTime = s.hurt;
        you.hurtDuration = s.mostHurt;
        you.deathTime = s.dying;
        // If you couldn't be put back to bed, your screen would only turn dark.
        you.sleepCounter = you.isSleeping() || !Pose.SLEEPING.name().equals(s.pose) ? s.asleep : 0;
        you.tickCount = s.age;
        you.hurtDir = s.hurtFrom;
        Arrays.stream(CameraType.values()).filter(view -> view.name().equals(s.perspective)).findFirst().ifPresent(client.options::setCameraType);
        client.options.hideGui = s.noHud;
        client.options.smoothCamera = s.smoothCamera;
        if (s.f3Lines != null) DebugLines.read(s.f3, s.f3Lines).back(client);
        Access.setToggles(client.options, s.toggles);
        you.setYRot(s.yaw);
        you.setXRot(s.pitch);
        you.yRotO = s.lastYaw;
        you.xRotO = s.lastPitch;
        you.setSprinting(s.sprinting);
        you.setSwimming(s.swimming);
        you.crouching = s.crouching;
        you.handsBusy = s.rowing;

        you.yBodyRot = s.bodyYaw;
        you.yBodyRotO = s.lastBodyYaw;
        you.yHeadRot = s.headYaw;
        you.yHeadRotO = s.lastHeadYaw;
        WalkAnimationState limbs = you.walkAnimation;
        limbs.speed = s.limbSpeed;
        limbs.speedOld = s.lastLimbSpeed;
        limbs.position = s.limbProgress;
        you.swimAmount = s.leaning;
        you.swimAmountO = s.lastLeaning;

        GameRenderer view = client.gameRenderer;
        Camera camera = view.getMainCamera();
        camera.eyeHeight = s.eyeHeight;
        camera.eyeHeightOld = s.lastEyeHeight;
        view.fovModifier = s.zoom;
        view.oldFovModifier = s.lastZoom;
        Copier.setNumbers(you.avatarState(), ClientAvatarState.class, s.walk);
        Copier.setNumbers(you.elytraAnimationState, ElytraAnimationState.class, s.wings);
        you.portalEffectIntensity = s.nausea;
        you.oPortalEffectIntensity = s.lastNausea;
        you.waterVisionTime = s.underWater;
        client.gui.vignetteBrightness = s.darkEdges;

        you.yBob = s.handYaw;
        you.yBobO = s.lastHandYaw;
        you.xBob = s.handPitch;
        you.xBobO = s.lastHandPitch;
        ItemInHandRenderer hands = client.getEntityRenderDispatcher().getItemInHandRenderer();
        hands.mainHandHeight = s.mainHand;
        hands.oMainHandHeight = s.lastMainHand;
        hands.offHandHeight = s.offHand;
        hands.oOffHandHeight = s.lastOffHand;
        you.swinging = s.swinging;
        you.swingingArm = s.swingsOffHand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        you.swingTime = s.swingTicks;
        you.attackAnim = s.swing;
        you.oAttackAnim = s.lastSwing;
        you.attackStrengthTicker = s.sinceAttack;
        you.itemSwapTicker = s.sinceEquip;
        client.gui.toolHighlightTimer = s.nameTicks;
    }

    private YourBody() {
    }
}
