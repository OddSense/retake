package com.studiobing.retake.state;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LimbAnimator;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.PositionInterpolator;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mobs, items and players near you, the way your game drew them at a save. In a world that was just opened they're all new to it:
 * items start their spin anywhere, and everyone's legs and heads are straight. Render thread.
 */
final class Nearby {
    private static final int MOST = 100;
    private static final double FAR = 64;

    static List<Stance.Other> now(MinecraftClient client) {
        List<Entity> near = new ArrayList<>();
        for (Entity e : client.world.getEntities()) if (e != client.player && e.squaredDistanceTo(client.player) < FAR * FAR) near.add(e);
        near.sort(Comparator.comparingDouble(e -> e.squaredDistanceTo(client.player)));
        List<Stance.Other> all = new ArrayList<>();
        for (Entity e : near.subList(0, Math.min(MOST, near.size()))) {
            Stance.Other o = new Stance.Other();
            o.who = e.getUuidAsString();
            o.age = e.age;
            o.place = new double[]{e.getX(), e.getY(), e.getZ(), e.lastX, e.lastY, e.lastZ, e.getYaw(), e.getPitch(), e.lastYaw, e.lastPitch};
            if (e instanceof ItemEntity item) o.spin = item.uniqueOffset;
            if (e instanceof EndCrystalEntity crystal) o.spin = crystal.endCrystalAge;
            if (e instanceof LivingEntity mob) {
                LimbAnimator legs = mob.limbAnimator;
                o.body = new float[]{mob.bodyYaw, mob.lastBodyYaw, mob.headYaw, mob.lastHeadYaw, legs.speed, legs.lastSpeed, legs.animationProgress};
                o.hurt = mob.hurtTime;
                o.mostHurt = mob.maxHurtTime;
                o.dying = mob.deathTime;
            }
            if (written(o)) all.add(o);
        }
        return all;
    }

    /** The notes can only hold real numbers. Another mod may have made something else of one. */
    private static boolean written(Stance.Other o) {
        for (double d : o.place) if (!Double.isFinite(d)) return false;
        if (o.body != null) for (float f : o.body) if (!Float.isFinite(f)) return false;
        return Float.isFinite(o.spin);
    }

    /** @param steered what you're steering, which is only ever where your game says it is */
    static void take(MinecraftClient client, List<Stance.Other> all, Entity steered) {
        Map<String, Entity> here = new HashMap<>();
        for (Entity e : client.world.getEntities()) here.put(e.getUuidAsString(), e);
        List<Entity> moved = new ArrayList<>();
        for (Stance.Other o : all) {
            Entity e = here.get(o.who);
            if (e == null || e == client.player) continue;
            e.age = o.age;
            if (e instanceof ItemEntity item) item.uniqueOffset = o.spin;
            if (e instanceof EndCrystalEntity crystal) crystal.endCrystalAge = (int) o.spin;
            if (e instanceof LivingEntity mob && o.body != null) {
                mob.hurtTime = o.hurt;
                mob.maxHurtTime = o.mostHurt;
                mob.deathTime = o.dying;
            }
            if (!e.hasVehicle() && place(e, o.place, e == steered)) moved.add(e);
            if (e instanceof LivingEntity mob && o.body != null) {
                mob.bodyYaw = o.body[0];
                mob.lastBodyYaw = o.body[1];
                mob.headYaw = o.body[2];
                mob.lastHeadYaw = o.body[3];
                LimbAnimator legs = mob.limbAnimator;
                legs.speed = o.body[4];
                legs.lastSpeed = o.body[5];
                legs.animationProgress = o.body[6];
            }
        }
        for (Entity e : moved) for (Entity on : e.getPassengersDeep()) on.getVehicle().updatePassengerPosition(on);
    }

    private static boolean place(Entity e, double[] at, boolean steered) {
        PositionInterpolator glide = e.getInterpolator();
        // Whatever doesn't glide after the world is moved by your game itself, from where the world says it is.
        if (!steered && glide == null) return false;
        Vec3d then = new Vec3d(at[0], at[1], at[2]), now = glide == null ? e.getEntityPos() : glide.getLerpedPos();
        if (!now.isInRange(then, YourBody.MOST_AHEAD)) return false;
        float yaw = glide == null ? e.getYaw() : glide.getLerpedYaw(), pitch = glide == null ? e.getPitch() : glide.getLerpedPitch();
        if (glide != null) glide.clear();
        e.setPosition(then);
        e.setYaw((float) at[6]);
        e.setPitch((float) at[7]);
        e.lastX = e.lastRenderX = at[3];
        e.lastY = e.lastRenderY = at[4];
        e.lastZ = e.lastRenderZ = at[5];
        e.lastYaw = (float) at[8];
        e.lastPitch = (float) at[9];
        // It was still on its way there.
        if (!steered) e.updateTrackedPositionAndAngles(now, yaw, pitch);
        return true;
    }

    private Nearby() {
    }
}
