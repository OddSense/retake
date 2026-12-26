package com.studiobing.retake.state;

import com.studiobing.retake.Retake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A world that was just read from its files doesn't know everything yet. How much your armor is worth, how hungry you are, that
 * something burns, who's on the locator bar, how much health a boss has left: the game works that out over its first few ticks
 * and only then tells the players' games. Without it all of that would be missing at first, after every single rewind to a save
 * from an earlier session.
 *
 * <p>But those ticks would also move everyone, and burn down a fuse. So the world still stands still for them, behind the
 * picture. What the game would find out is found out here, and the ticks only carry it to the players.
 */
public final class FirstTicks {
    /** The game tells most things only every third tick. The bars of bosses take that long to glide to where they should be, too. */
    public static final int COUNT = 3;
    /** This many ticks after a hit or picking an item, the next hit is a full one, whatever you hold. */
    static final int RESTED = 100;
    /** A beacon looks up its beam ten blocks at a time. */
    private static final int MOST_STEPS = 64;

    /** Where everyone was looking. */
    private static final Map<UUID, float[]> LOOKS = new HashMap<>();

    /** Server thread: someone is about to be put into a world that's held still. */
    public static void comes(ServerPlayer player) {
        LOOKS.put(player.getUUID(), new float[]{player.getYRot(), player.getXRot()});
    }

    /**
     * Rain takes five seconds to start or stop, and the files only know whether it rains. How far it was, for every world where
     * it was in between. Server thread, at a save.
     */
    public static Map<String, float[]> sky(MinecraftServer server) {
        Map<String, float[]> out = new HashMap<>();
        for (ServerLevel world : server.getAllLevels()) {
            float rain = world.getRainLevel(1), thunder = world.thunderLevel;
            if (rain > 0 && rain < 1 || thunder > 0 && thunder < 1) out.put(name(world), new float[]{rain, thunder});
        }
        return out;
    }

    private static String name(ServerLevel world) {
        return world.dimension().identifier().toString();
    }

    private static void rain(ServerLevel world, float[] sky) {
        world.setRainLevel(sky[0]);
        world.setThunderLevel(sky[1]);
        for (ServerPlayer player : world.players()) {
            player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, sky[0]));
            player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, sky[1]));
        }
    }

    /** Something of another mod's may not like being asked before its first tick. The rest still has to be right. */
    private static void attempt(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            Retake.LOG.warn("Couldn't work out {}", what, e);
        }
    }

    /** Server thread, before those ticks. */
    public static void begin(MinecraftServer server, @Nullable Map<String, float[]> sky, List<Place> places) {
        for (Place place : places) attempt("where someone was", () -> place.back(server));
        for (ServerLevel world : server.getAllLevels()) {
            float[] was = sky == null ? null : sky.get(name(world));
            if (was != null && was.length == 2) attempt("the rain", () -> rain(world, was));
            List<Entity> all = new ArrayList<>();
            world.getAllEntities().forEach(all::add);
            for (Entity e : all) attempt("how something looks", () -> show(e));
            EnderDragonFight fight = world.getDragonFight();
            if (fight != null) attempt("the dragon fight", () -> {
                fight.dragonEvent.setVisible(!fight.dragonKilled);
                fight.updatePlayers();
                for (EnderDragon dragon : world.getDragons()) fight.updateDragon(dragon);
            });
            for (Raid raid : world.getRaids().raidMap.values()) attempt("a raid", () -> bar(world, raid));
            attempt("the beacons", () -> wake(world));
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) attempt("what a player knows", () -> tell(player));
    }

    /** What the bar of a raid says, before anyone sees it. Normally it takes up to a second. */
    private static void bar(ServerLevel world, Raid raid) {
        if (!raid.isActive()) return;
        int left = raid.getTotalRaidersAlive();
        if (raid.isVictory() || raid.isLoss()) {
            if (raid.isVictory()) raid.raidEvent.setProgress(0);
            raid.raidEvent.setName(raid.isVictory() ? Raid.RAID_BAR_VICTORY_COMPONENT : Raid.RAID_BAR_DEFEAT_COMPONENT);
        } else {
            // It fills up until the next wave comes.
            if (left == 0 && raid.raidCooldownTicks > 0) raid.raidEvent.setProgress(Math.clamp((300 - raid.raidCooldownTicks) / 300F, 0, 1));
            else if (raid.totalHealth > 0) raid.updateBossbar();
            raid.raidEvent.setName(left > 0 && left <= 2
                    ? Raid.RAID_NAME_COMPONENT.copy().append(" - ").append(Component.translatable("event.minecraft.raid.raiders_remaining", left)) : Raid.RAID_NAME_COMPONENT);
        }
        raid.updatePlayers(world);
    }

    /** What the first tick of something works out about it, for everyone who sees it. */
    private static void show(Entity e) {
        e.setSharedFlagOnFire(e.getRemainingFireTicks() > 0 && !e.fireImmune());
        if (e instanceof LivingEntity mob) {
            // Invisible and glowing, and what armor and weapons add.
            mob.updateDirtyEffects();
            mob.detectEquipmentUpdates();
        }
        if (e instanceof Player player && !player.isSleeping()) player.updatePlayerPose();
        if (e instanceof WitherBoss wither) {
            int growing = wither.getInvulnerableTicks();
            wither.bossEvent.setProgress(growing > 0 ? 1 - growing / 220F : wither.getHealth() / wither.getMaxHealth());
        }
        if (e instanceof Leashable) leash((Entity & Leashable) e);
    }

    /** The file only says who holds the other end. */
    private static <E extends Entity & Leashable> void leash(E e) {
        Leashable.LeashData leash = e.getLeashData();
        if (leash != null) Leashable.restoreLeashFromSave(e, leash);
    }

    /** What the game tells players about themselves, which it otherwise only does while they're not held still. */
    private static void tell(ServerPlayer player) {
        FoodData food = player.getFoodData();
        player.connection.send(new ClientboundSetHealthPacket(player.getHealth(), food.getFoodLevel(), food.getSaturationLevel()));
        player.connection.send(new ClientboundSetExperiencePacket(player.experienceProgress, player.totalExperience, player.experienceLevel));
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            MapItemSavedData map = stack.isEmpty() ? null : MapItem.getSavedData(stack, player.level());
            if (map == null) continue;
            map.tickCarriedBy(player, stack, null);
            player.synchronizeSpecialItemUpdates(stack);
        }
    }

    /** Server thread, after those ticks: whatever would still take a while, or wait until somebody moves. */
    public static void finish(MinecraftServer server) {
        for (ServerLevel world : server.getAllLevels()) {
            attempt("the locator bar", () -> {
                for (ServerPlayer player : world.players()) world.getWaypointManager().updatePlayer(player);
            });
            attempt("the beacons", () -> wake(world));
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // To the world they've only just picked up what they hold, so their first hit would be a weak one.
            player.attackStrengthTicker = player.itemSwapTicker = RESTED;
            player.lastItemInMainHand = player.getMainHandItem().copy();
            float[] look = LOOKS.get(player.getUUID());
            // Your game turns you to face the way a boat does when you get in, and that's what coming back looks like to it.
            if (look == null || !player.isPassenger()) continue;
            player.setYRot(look[0]);
            player.setYHeadRot(look[0]);
            player.setXRot(look[1]);
            player.connection.send(new ClientboundPlayerRotationPacket(look[0], false, look[1], false));
        }
        // Or your game's sky would be up to a second off.
        server.getPlayerList().broadcastAll(server.clockManager().createFullSyncPacket());
        LOOKS.clear();
    }

    /**
     * Beacons and conduits only check every few seconds whether they work, and until then a world that was just read has them all
     * turned off. They'd come on again after every rewind, with their sound. Either side, on its own thread.
     */
    static void wake(Level world) {
        List<TickingBlockEntity> all = new ArrayList<>(world.blockEntityTickers);
        all.addAll(world.pendingBlockEntityTickers);
        for (TickingBlockEntity one : all) {
            if (one.isRemoved()) continue;
            BlockPos pos = one.getPos();
            BlockEntity be = world.getBlockEntity(pos);
            if (be instanceof BeaconBlockEntity beacon && beacon.levels == 0) {
                // Nothing ticks yet that would find the beam. On a full four seconds it would also hum.
                for (int i = 0; (world.isClientSide() || world.getGameTime() % 80 != 0) && i < MOST_STEPS && beacon.beamSections.isEmpty(); i++) BeaconBlockEntity.tick(world, pos, world.getBlockState(pos), beacon);
                beacon.levels = BeaconBlockEntity.updateBase(world, pos.getX(), pos.getY(), pos.getZ());
            } else if (be instanceof ConduitBlockEntity conduit && !conduit.isActive) {
                conduit.isActive = ConduitBlockEntity.updateShape(world, pos, conduit.effectBlocks);
                ConduitBlockEntity.updateHunting(conduit, conduit.effectBlocks);
            }
        }
    }

    private FirstTicks() {
    }
}
