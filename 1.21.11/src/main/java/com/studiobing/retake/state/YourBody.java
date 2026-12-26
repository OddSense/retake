package com.studiobing.retake.state;

import com.studiobing.retake.copy.Copier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerLikeState;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.LimbAnimator;
import net.minecraft.entity.mob.ElytraFlightController;
import net.minecraft.entity.vehicle.AbstractBoatEntity;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.Hand;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;

/** You in a world that was just opened, which to the game is somebody new. Everything here is on the render thread. */
public final class YourBody {
    /** By then nothing glides anymore. */
    private static final int LONG_ENOUGH = 1000;
    /** Further than anyone gets in a tick. The world has you somewhere else then, and it knows better. */
    static final double MOST_AHEAD = 10;

    /** The hand comes up, the item's name shows, the view rises to eye height and more, all in the first moments. Skips that. */
    public static void settle(MinecraftClient client) {
        ClientPlayerEntity you = client.player;
        HeldItemRenderer hands = client.getEntityRenderDispatcher().getHeldItemRenderer();
        hands.mainHand = you.getMainHandStack();
        hands.offHand = you.getOffHandStack();
        float raised = you.isRiding() ? 0 : 1;
        hands.equipProgressMainHand = hands.lastEquipProgressMainHand = raised;
        hands.equipProgressOffHand = hands.lastEquipProgressOffHand = raised;
        // Or it counts as having just been picked, which lowers the hand and makes the first hit a weak one.
        you.selectedItem = you.getMainHandStack().copy();
        you.ticksSinceLastAttack = you.ticksSinceHandEquipping = FirstTicks.RESTED;
        client.inGameHud.currentStack = you.getInventory().getSelectedStack();
        client.inGameHud.heldItemTooltipFade = 0;
        // How to get off again, if you were riding.
        client.inGameHud.overlayRemaining = 0;
        // To the game you were just healed, and it counts the time for that by the clock that's about to be set back.
        client.inGameHud.heartJumpEndTick = 0;
        client.inGameHud.lastHealthValue = client.inGameHud.renderHealthValue = MathHelper.ceil(you.getHealth());
        // A wither turns the sky dark within a second.
        client.gameRenderer.skyDarkness = client.gameRenderer.lastSkyDarkness = client.inGameHud.getBossBarHud().shouldDarkenSky() ? 1 : 0;

        you.renderYaw = you.lastRenderYaw = you.getYaw();
        you.renderPitch = you.lastRenderPitch = you.getPitch();
        you.headYaw = you.lastHeadYaw = you.bodyYaw = you.lastBodyYaw = you.getYaw();
        dive(you);
        you.underwaterVisibilityTicks = you.isSubmergedIn(FluidTags.WATER) ? LONG_ENOUGH : 0;
        for (int i = 0; i < LONG_ENOUGH; i++) client.inGameHud.updateVignetteDarkness(you);
        for (int i = 0; i < 40; i++) {
            client.gameRenderer.getCamera().updateEyeHeight();
            // A cape hangs behind where you were.
            you.getState().tick(you.getEntityPos(), you.getVelocity());
        }
        FirstTicks.wake(client.world);
        // Or it would be drawn as if it still stood still, until your game's next tick.
        client.world.getTickManager().step();
    }

    /** Normally you'd only find out in your first tick that you're in water, and it would look murky until then. */
    private static void dive(ClientPlayerEntity you) {
        Vec3d speed = you.getVelocity();
        you.updateWaterState();
        for (int i = 0; i < 2; i++) you.updateSubmergedInWaterState();
        // A current pushes.
        you.setVelocity(speed);
    }

    /** At a save. */
    public static Stance now(MinecraftClient client) {
        ClientPlayerEntity you = client.player;
        Stance s = new Stance();
        s.world = world(client);
        s.x = you.getX();
        s.y = you.getY();
        s.z = you.getZ();
        s.lastX = you.lastX;
        s.lastY = you.lastY;
        s.lastZ = you.lastZ;
        Vec3d speed = you.getVelocity();
        s.speedX = speed.x;
        s.speedY = speed.y;
        s.speedZ = speed.z;
        s.yaw = you.getYaw();
        s.pitch = you.getPitch();
        s.lastYaw = you.lastYaw;
        s.lastPitch = you.lastPitch;
        s.sprinting = you.isSprinting();
        s.swimming = you.isSwimming();
        s.crouching = you.inSneakingPose;
        s.rowing = you.riding;
        s.onGround = you.isOnGround();
        s.pose = you.getPose().name();
        s.fallen = you.fallDistance;
        s.walked = you.distanceTraveled;
        s.nextStep = you.nextStepSoundDistance;
        PlayerInput keys = you.input.playerInput;
        s.pressed = new boolean[]{keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), keys.sneak(), keys.sprint()};
        s.gliding = you.glidingTicks;
        s.hurt = you.hurtTime;
        s.mostHurt = you.maxHurtTime;
        s.dying = you.deathTime;
        s.asleep = you.sleepTimer;
        s.age = you.age;
        s.hurtFrom = you.damageTiltYaw;
        s.perspective = client.options.getPerspective().name();
        s.noHud = client.options.hudHidden;
        s.smoothCamera = client.options.smoothCameraEnabled;
        DebugLines debug = DebugLines.now(client);
        s.f3 = debug.open();
        s.f3Lines = debug.written();
        s.toggles = Access.toggles(client.options);

        s.bodyYaw = you.bodyYaw;
        s.lastBodyYaw = you.lastBodyYaw;
        s.headYaw = you.headYaw;
        s.lastHeadYaw = you.lastHeadYaw;
        LimbAnimator limbs = you.limbAnimator;
        s.limbSpeed = limbs.speed;
        s.lastLimbSpeed = limbs.lastSpeed;
        s.limbProgress = limbs.animationProgress;
        s.leaning = you.leaningPitch;
        s.lastLeaning = you.lastLeaningPitch;

        GameRenderer view = client.gameRenderer;
        Camera camera = view.getCamera();
        s.eyeHeight = camera.cameraY;
        s.lastEyeHeight = camera.lastCameraY;
        s.zoom = view.fovMultiplier;
        s.lastZoom = view.lastFovMultiplier;
        s.walk = Copier.numbers(you.getState(), ClientPlayerLikeState.class);
        s.wings = Copier.numbers(you.elytraFlightController, ElytraFlightController.class);
        s.nausea = you.nauseaIntensity;
        s.lastNausea = you.lastNauseaIntensity;
        s.underWater = you.underwaterVisibilityTicks;
        s.darkEdges = client.inGameHud.vignetteDarkness;

        s.handYaw = you.renderYaw;
        s.lastHandYaw = you.lastRenderYaw;
        s.handPitch = you.renderPitch;
        s.lastHandPitch = you.lastRenderPitch;
        HeldItemRenderer hands = client.getEntityRenderDispatcher().getHeldItemRenderer();
        s.mainHand = hands.equipProgressMainHand;
        s.lastMainHand = hands.lastEquipProgressMainHand;
        s.offHand = hands.equipProgressOffHand;
        s.lastOffHand = hands.lastEquipProgressOffHand;
        s.swinging = you.handSwinging;
        s.swingsOffHand = you.preferredHand == Hand.OFF_HAND;
        s.swingTicks = you.handSwingTicks;
        s.swing = you.handSwingProgress;
        s.lastSwing = you.lastHandSwingProgress;
        s.sinceAttack = you.ticksSinceLastAttack;
        s.sinceEquip = you.ticksSinceHandEquipping;
        s.nameTicks = client.inGameHud.heldItemTooltipFade;

        Entity ride = steered(you);
        if (ride != null) {
            s.steering = true;
            Vec3d goes = ride.getVelocity();
            s.rideSpeedX = goes.x;
            s.rideSpeedY = goes.y;
            s.rideSpeedZ = goes.z;
            if (ride instanceof AbstractBoatEntity boat) {
                s.boatTurn = boat.yawVelocity;
                s.paddles = boat.paddlePhases.clone();
            }
        }
        s.others = Nearby.now(client);
        MovingBlocks.note(client, s.blocks);
        Access.notePictures(client.getTextureManager(), s.pictures);
        s.skyTicks = client.worldRenderer.ticks;
        return s.written();
    }

    private static String world(MinecraftClient client) {
        return client.world.getRegistryKey().getValue().toString();
    }

    /** What you're riding, if it goes where you want. */
    private static @Nullable Entity steered(ClientPlayerEntity you) {
        Entity ride = you.getRootVehicle();
        return ride != you && ride.isLogicalSideForUpdatingMovement() ? ride : null;
    }

    /** Right before a reopened save is copied, after {@link #settle}. */
    public static void take(MinecraftClient client, Stance s) {
        ClientPlayerEntity you = client.player;
        Access.showPictures(client.getTextureManager(), s.pictures);
        client.worldRenderer.ticks = s.skyTicks;
        boolean there = world(client).equals(s.world);
        if (there) {
            Entity ride = s.steering ? steered(you) : null;
            Nearby.take(client, s.others, ride);
            if (s.blocks != null) MovingBlocks.show(client, s.blocks);
            if (ride != null) ride.setVelocity(s.rideSpeedX, s.rideSpeedY, s.rideSpeedZ);
            if (ride instanceof AbstractBoatEntity boat) {
                boat.yawVelocity = s.boatTurn;
                System.arraycopy(s.paddles, 0, boat.paddlePhases, 0, Math.min(s.paddles.length, boat.paddlePhases.length));
            }
        }
        // The world knows in which bed you are, and puts you in it.
        if (!you.isSleeping() && !EntityPose.SLEEPING.name().equals(s.pose)) {
            // First, because it decides how tall you are.
            Arrays.stream(EntityPose.values()).filter(pose -> pose.name().equals(s.pose)).findFirst().ifPresent(you::setPose);
            if (there && you.getEntityPos().isInRange(new Vec3d(s.x, s.y, s.z), MOST_AHEAD)) {
                // Where you sit follows from what you ride.
                if (!you.hasVehicle()) you.setPosition(s.x, s.y, s.z);
                you.lastX = you.lastRenderX = s.lastX;
                you.lastY = you.lastRenderY = s.lastY;
                you.lastZ = you.lastRenderZ = s.lastZ;
                dive(you);
            }
            you.setVelocity(s.speedX, s.speedY, s.speedZ);
            you.setOnGround(s.onGround);
        }
        you.fallDistance = s.fallen;
        you.distanceTraveled = s.walked;
        you.nextStepSoundDistance = s.nextStep;
        boolean[] keys = s.pressed;
        if (keys.length == 7) you.input.playerInput = new PlayerInput(keys[0], keys[1], keys[2], keys[3], keys[4], keys[5], keys[6]);
        you.glidingTicks = s.gliding;
        you.hurtTime = s.hurt;
        you.maxHurtTime = s.mostHurt;
        you.deathTime = s.dying;
        // If you couldn't be put back to bed, your screen would only turn dark.
        you.sleepTimer = you.isSleeping() || !EntityPose.SLEEPING.name().equals(s.pose) ? s.asleep : 0;
        you.age = s.age;
        you.damageTiltYaw = s.hurtFrom;
        Arrays.stream(Perspective.values()).filter(view -> view.name().equals(s.perspective)).findFirst().ifPresent(client.options::setPerspective);
        client.options.hudHidden = s.noHud;
        client.options.smoothCameraEnabled = s.smoothCamera;
        if (s.f3Lines != null) DebugLines.read(s.f3, s.f3Lines).back(client);
        Access.setToggles(client.options, s.toggles);
        you.setYaw(s.yaw);
        you.setPitch(s.pitch);
        you.lastYaw = s.lastYaw;
        you.lastPitch = s.lastPitch;
        you.setSprinting(s.sprinting);
        you.setSwimming(s.swimming);
        you.inSneakingPose = s.crouching;
        you.riding = s.rowing;

        you.bodyYaw = s.bodyYaw;
        you.lastBodyYaw = s.lastBodyYaw;
        you.headYaw = s.headYaw;
        you.lastHeadYaw = s.lastHeadYaw;
        LimbAnimator limbs = you.limbAnimator;
        limbs.speed = s.limbSpeed;
        limbs.lastSpeed = s.lastLimbSpeed;
        limbs.animationProgress = s.limbProgress;
        you.leaningPitch = s.leaning;
        you.lastLeaningPitch = s.lastLeaning;

        GameRenderer view = client.gameRenderer;
        Camera camera = view.getCamera();
        camera.cameraY = s.eyeHeight;
        camera.lastCameraY = s.lastEyeHeight;
        view.fovMultiplier = s.zoom;
        view.lastFovMultiplier = s.lastZoom;
        Copier.setNumbers(you.getState(), ClientPlayerLikeState.class, s.walk);
        Copier.setNumbers(you.elytraFlightController, ElytraFlightController.class, s.wings);
        you.nauseaIntensity = s.nausea;
        you.lastNauseaIntensity = s.lastNausea;
        you.underwaterVisibilityTicks = s.underWater;
        client.inGameHud.vignetteDarkness = s.darkEdges;

        you.renderYaw = s.handYaw;
        you.lastRenderYaw = s.lastHandYaw;
        you.renderPitch = s.handPitch;
        you.lastRenderPitch = s.lastHandPitch;
        HeldItemRenderer hands = client.getEntityRenderDispatcher().getHeldItemRenderer();
        hands.equipProgressMainHand = s.mainHand;
        hands.lastEquipProgressMainHand = s.lastMainHand;
        hands.equipProgressOffHand = s.offHand;
        hands.lastEquipProgressOffHand = s.lastOffHand;
        you.handSwinging = s.swinging;
        you.preferredHand = s.swingsOffHand ? Hand.OFF_HAND : Hand.MAIN_HAND;
        you.handSwingTicks = s.swingTicks;
        you.handSwingProgress = s.swing;
        you.lastHandSwingProgress = s.lastSwing;
        you.ticksSinceLastAttack = s.sinceAttack;
        you.ticksSinceHandEquipping = s.sinceEquip;
        client.inGameHud.heldItemTooltipFade = s.nameTicks;
    }

    private YourBody() {
    }
}
