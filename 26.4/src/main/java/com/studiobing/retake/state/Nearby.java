package com.studiobing.retake.state;

import net.minecraft.client.Minecraft;
import net.minecraft.core.PositionAndRotation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.WalkAnimationState;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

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

    static List<Stance.Other> now(Minecraft client) {
        List<Entity> near = new ArrayList<>();
        for (Entity e : client.level.entitiesForRendering()) if (e != client.player && e.distanceToSqr(client.player) < FAR * FAR) near.add(e);
        near.sort(Comparator.comparingDouble(e -> e.distanceToSqr(client.player)));
        List<Stance.Other> all = new ArrayList<>();
        for (Entity e : near.subList(0, Math.min(MOST, near.size()))) {
            Stance.Other o = new Stance.Other();
            o.who = e.getStringUUID();
            o.age = e.tickCount;
            o.place = new double[]{e.getX(), e.getY(), e.getZ(), e.xo, e.yo, e.zo, e.getYRot(), e.getXRot(), e.yRotO, e.xRotO};
            if (e instanceof ItemEntity item) o.spin = item.bobOffs;
            if (e instanceof EndCrystal crystal) o.spin = crystal.time;
            if (e instanceof LivingEntity mob) {
                WalkAnimationState legs = mob.walkAnimation;
                o.body = new float[]{mob.yBodyRot, mob.yBodyRotO, mob.yHeadRot, mob.yHeadRotO, legs.speed, legs.speedOld, legs.position};
                o.hurt = mob.hurtTime;
                o.mostHurt = mob.hurtDuration;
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
    static void take(Minecraft client, List<Stance.Other> all, Entity steered) {
        Map<String, Entity> here = new HashMap<>();
        for (Entity e : client.level.entitiesForRendering()) here.put(e.getStringUUID(), e);
        List<Entity> moved = new ArrayList<>();
        for (Stance.Other o : all) {
            Entity e = here.get(o.who);
            if (e == null || e == client.player) continue;
            e.tickCount = o.age;
            if (e instanceof ItemEntity item) item.bobOffs = o.spin;
            if (e instanceof EndCrystal crystal) crystal.time = (int) o.spin;
            if (e instanceof LivingEntity mob && o.body != null) {
                mob.hurtTime = o.hurt;
                mob.hurtDuration = o.mostHurt;
                mob.deathTime = o.dying;
            }
            if (!e.isPassenger() && place(e, o.place, e == steered)) moved.add(e);
            if (e instanceof LivingEntity mob && o.body != null) {
                mob.yBodyRot = o.body[0];
                mob.yBodyRotO = o.body[1];
                mob.yHeadRot = o.body[2];
                mob.yHeadRotO = o.body[3];
                WalkAnimationState legs = mob.walkAnimation;
                legs.speed = o.body[4];
                legs.speedOld = o.body[5];
                legs.position = o.body[6];
            }
        }
        for (Entity e : moved) for (Entity on : e.getIndirectPassengers()) on.getVehicle().positionRider(on);
    }

    private static boolean place(Entity e, double[] at, boolean steered) {
        InterpolationHandler glide = e.getInterpolation();
        // Whatever doesn't glide after the world is moved by your game itself, from where the world says it is.
        if (!steered && glide == InterpolationHandler.NO_OP) return false;
        PositionAndRotation next = glide.target();
        Vec3 then = new Vec3(at[0], at[1], at[2]), now = next == null ? e.position() : next.position();
        if (!now.closerThan(then, YourBody.MOST_AHEAD)) return false;
        float yaw = next == null ? e.getYRot() : next.yRot(), pitch = next == null ? e.getXRot() : next.xRot();
        glide.cancel();
        e.setPos(then);
        e.setYRot((float) at[6]);
        e.setXRot((float) at[7]);
        e.xo = e.xOld = at[3];
        e.yo = e.yOld = at[4];
        e.zo = e.zOld = at[5];
        e.yRotO = (float) at[8];
        e.xRotO = (float) at[9];
        // It was still on its way there.
        if (!steered) e.moveOrInterpolateTo(now, yaw, pitch);
        return true;
    }

    private Nearby() {
    }
}
