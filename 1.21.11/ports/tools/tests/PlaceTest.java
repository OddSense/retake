package com.studiobing.retake;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.client.*;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.client.player.*;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.*;
import net.minecraft.stats.StatsCounter;
import net.minecraft.util.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.flag.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.*;

/**
 * You, standing on a stone floor, clicking all over it. The clicks go in where the game's mouse code puts them, and what
 * your game tells the world is done again by a second player in a second world, which has to end up the same.
 */
public class PlaceTest {
    static final sun.misc.Unsafe U; static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static int wrong, checks;
    static void check(boolean good, String what) { checks++; if (!good) { wrong++; if (wrong < 12) System.out.println("WRONG " + what); } }
    static <T> T blank(Class<T> c) throws Exception { return (T) U.allocateInstance(c); }
    /** Every field of that type, wherever this version of the game has it. */
    static int fill(Object o, Class<?> c, Class<?> type, Object v) { int n = 0; for (Field f : c.getDeclaredFields()) if (f.getType() == type && !Modifier.isStatic(f.getModifiers())) { U.putObject(o, U.objectFieldOffset(f), v); n++; } return n; }
    static void set(Object o, Class<?> c, String name, Object v) throws Exception { U.putObject(o, U.objectFieldOffset(c.getDeclaredField(name)), v); }
    static Method method(Class<?> c, String name, Class<?>... t) throws Exception { Method m = c.getDeclaredMethod(name, t); m.setAccessible(true); return m; }

    /** A world that's just a list of blocks, and whoever is in it. */
    static class Place extends ClientLevel {
        Map<BlockPos, BlockState> blocks; Entity who; WorldBorder border;
        @Override public BlockState getBlockState(BlockPos p) { BlockState s = blocks.get(p); return s != null ? s : p.getY() < 64 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(); }
        @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
        @Override public boolean setBlock(BlockPos p, BlockState s, int flags, int limit) { blocks.put(p.immutable(), s); return true; }
        @Override public BlockEntity getBlockEntity(BlockPos p) { return null; }
        @Override public BlockGetter getChunkForCollisions(int x, int z) { return this; }
        @Override public boolean hasChunk(int x, int z) { return true; }
        @Override public boolean isLoaded(BlockPos p) { return true; }
        @Override public List<Entity> getEntities(Entity but, AABB box, Predicate<? super Entity> which) { return who != null && who != but && who.getBoundingBox().intersects(box) && which.test(who) ? List.of(who) : List.of(); }
        @Override public void playSeededSound(Entity e, double x, double y, double z, Holder<SoundEvent> s, SoundSource c, float v, float p, long seed) { }
        @Override public void playSeededSound(Entity e, Entity at, Holder<SoundEvent> s, SoundSource c, float v, float p, long seed) { }
        @Override public void playSound(Entity e, BlockPos p, SoundEvent s, SoundSource c, float v, float q) { }
        @Override public void gameEvent(Holder<GameEvent> e, Vec3 p, GameEvent.Context c) { }
        @Override public void addParticle(net.minecraft.core.particles.ParticleOptions o, double x, double y, double z, double a, double b, double c) { }
        @Override public WorldBorder getWorldBorder() { return border; }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.DEFAULT_FLAGS; }
        @Override public RegistryAccess registryAccess() { return RegistryAccess.EMPTY; }
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public long getGameTime() { return 1000; }
        int placed() { return (int) blocks.values().stream().filter(s -> !s.isAir()).count(); }
    }

    static Place world() throws Exception {
        Place p = blank(Place.class); p.blocks = new HashMap<>(); p.border = new WorldBorder(); set(p, Level.class, "random", RandomSource.create(3)); U.putBoolean(p, U.objectFieldOffset(Level.class.getDeclaredField("isClientSide")), true);
        set(p, ClientLevel.class, "blockStatePredictionHandler", new BlockStatePredictionHandler()); set(p, ClientLevel.class, "tickRateManager", new net.minecraft.world.TickRateManager()); return p;
    }

    static final List<Packet<?>> SENT = new ArrayList<>();
    static class Wire extends Connection { Wire() { super(PacketFlow.CLIENTBOUND); } @Override public void send(Packet<?> p) { SENT.add(p); } }

    static Minecraft client; static Options keys; static LocalPlayer you, twin; static Place here, there; static InputConstants.Key use, attack; static Method handleKeys, tellPosition; static Field slowed, quick, delay, count, carried;
    static Random dice = new Random(11);

    static LocalPlayer player(Place in, ClientPacketListener net) throws Exception { LocalPlayer p = new LocalPlayer(client, in, net, new StatsCounter(), null, Input.EMPTY, false, null, null); in.who = p; fill(p, LocalPlayer.class, FirstPersonHandsAndItems.class, hands()); return p; }
    static Object hands() throws Exception { return blank(FirstPersonHandsAndItems.class); }
    static KeyMapping key(String name, InputConstants.Type type, int code) { return new KeyMapping("dry." + name, type, code, KeyMapping.Category.MISC); }

    static void prepare() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup()).forEach(p -> p.apply());
        BuiltInRegistries.BLOCK.listElements().forEach(PlaceTest::noTags); BuiltInRegistries.ITEM.listElements().forEach(PlaceTest::noTags); BuiltInRegistries.FLUID.listElements().forEach(PlaceTest::noTags); BuiltInRegistries.ENTITY_TYPE.listElements().forEach(PlaceTest::noTags);
        client = blank(Minecraft.class); for (Field f : Minecraft.class.getDeclaredFields()) if (f.getType() == Minecraft.class && Modifier.isStatic(f.getModifiers())) U.putObject(U.staticFieldBase(f), U.staticFieldOffset(f), client);
        keys = blank(Options.class); set(client, Minecraft.class, "options", keys); int code = 300;
        for (Field f : Options.class.getDeclaredFields()) if (f.getType() == KeyMapping.class) U.putObject(keys, U.objectFieldOffset(f), key(f.getName(), InputConstants.Type.KEYBOARD, code++));
        OptionInstance<?> no = blank(OptionInstance.class); set(no, OptionInstance.class, "value", false); set(keys, Options.class, "autoJump", no);
        KeyMapping[] slots = new KeyMapping[9]; for (int i = 0; i < 9; i++) slots[i] = key("slot" + i, InputConstants.Type.KEYBOARD, code++); set(keys, Options.class, "keyHotbarSlots", slots);
        KeyMapping u = key("use", InputConstants.Type.MOUSE, 1), hit = key("hit", InputConstants.Type.MOUSE, 0); set(keys, Options.class, "keyUse", u); set(keys, Options.class, "keyAttack", hit); use = InputConstants.Type.MOUSE.getOrCreate(1); attack = InputConstants.Type.MOUSE.getOrCreate(0);
        Gui gui = blank(Gui.class); fill(gui, Gui.class, Minecraft.class, client); set(client, Minecraft.class, "gui", gui); fill(client, Minecraft.class, MouseHandler.class, blank(MouseHandler.class));
        set(client, Minecraft.class, "singleplayerServer", blank(net.minecraft.client.server.IntegratedServer.class)); set(client, Minecraft.class, "deltaTracker", new DeltaTracker.Timer(20, 0, f -> f));
        ClientPacketListener net = blank(ClientPacketListener.class); set(net, ClientPacketListener.class, "localGameProfile", new GameProfile(new UUID(1, 2), "You")); set(net, ClientPacketListener.class, "enabledFeatures", FeatureFlags.DEFAULT_FLAGS); set(net, ClientPacketListener.class, "playerInfoMap", new HashMap<>()); fill(net, ClientCommonPacketListenerImpl.class, Connection.class, new Wire());
        here = world(); there = world(); set(client, Minecraft.class, "level", here); you = player(here, net); twin = player(there, net); set(client, Minecraft.class, "player", you);
        MultiPlayerGameMode mode = new MultiPlayerGameMode(client, net); set(client, Minecraft.class, "gameMode", mode);
        GameRenderer renderer = blank(GameRenderer.class); Camera camera = blank(Camera.class); fill(camera, Camera.class, Entity.class, you); check(fill(renderer, GameRenderer.class, Camera.class, camera) == 1, "the game has one camera"); set(client, Minecraft.class, "gameRenderer", renderer);
        handleKeys = method(Minecraft.class, "handleKeybinds"); tellPosition = method(LocalPlayer.class, "sendPosition"); slowed = SlowMotion.class.getDeclaredField("slowed"); slowed.setAccessible(true); quick = Settings.class.getDeclaredField("quickPlace"); quick.setAccessible(true);
        delay = Minecraft.class.getDeclaredField("rightClickDelay"); delay.setAccessible(true); count = KeyMapping.class.getDeclaredField("clickCount"); count.setAccessible(true); carried = MultiPlayerGameMode.class.getDeclaredField("carriedIndex"); carried.setAccessible(true);
    }
    static void noTags(Holder.Reference<?> h) { try { for (Method m : Holder.Reference.class.getDeclaredMethods()) if (m.getName().equals("bindTags")) { m.setAccessible(true); m.invoke(h, h.value() == net.minecraft.world.level.material.Fluids.WATER ? List.of(net.minecraft.tags.FluidTags.WATER, net.minecraft.tags.FluidTags.SUPPORTS_LILY_PAD) : List.of()); } } catch (Exception e) { throw new RuntimeException(e); } }

    static void start(boolean on, boolean slow, Item... hotbar) throws Exception {
        here.blocks.clear(); there.blocks.clear(); SENT.clear(); quick.setBoolean(null, on); slowed.setBoolean(null, slow); delay.setInt(client, 0); KeyMapping.releaseAll();
        for (LocalPlayer p : List.of(you, twin)) { p.getInventory().clearContent(); for (int i = 0; i < hotbar.length; i++) p.getInventory().setItem(i, new ItemStack(hotbar[i], 64)); p.getInventory().setSelectedSlot(0); p.setPos(0.5, 64, 0.5); p.setOldPosAndRot(); look(p, 0, 0); p.setOnGround(true); }
        // The world has the first slot too.
        carried.setInt(client.gameMode, 0); tellPosition.invoke(you); SENT.clear(); frame();
    }
    static void look(LocalPlayer p, float yaw, float pitch) { p.setYRot(yaw); p.setXRot(pitch); p.yRotO = yaw; p.xRotO = pitch; }
    static void aim(double x, double y, double z) { Vec3 d = new Vec3(x, y, z).subtract(you.getEyePosition()); look(you, (float) (Mth.atan2(d.z, d.x) * 180 / Math.PI) - 90, (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * 180 / Math.PI)); frame(); }
    static void frame() { client.pick(client.getDeltaTracker().getGameTimeDeltaPartialTick(false)); }
    static void down(InputConstants.Key k) { KeyMapping.set(k, true); KeyMapping.click(k); }
    static void click(InputConstants.Key k) { down(k); KeyMapping.set(k, false); }
    static void press(KeyMapping k) { click(InputConstants.getKey(k.saveString())); }
    static void tick() throws Exception { if (delay.getInt(client) > 0) delay.setInt(client, delay.getInt(client) - 1); client.pick(1); handleKeys.invoke(client); tellPosition.invoke(you); }

    /** The same as in the world's ServerPlayerGameMode. */
    static void useOn(InteractionHand hand, BlockHitResult hit) {
        ItemStack s = twin.getItemInHand(hand); BlockState at = there.getBlockState(hit.getBlockPos()); var did = at.useItemOn(s, there, twin, hand, hit); if (did.consumesAction()) return;
        if (did instanceof net.minecraft.world.InteractionResult.TryEmptyHandInteraction && hand == InteractionHand.MAIN_HAND && at.useWithoutItem(there, twin, hit).consumesAction()) return;
        if (!s.isEmpty()) s.useOn(new UseOnContext(twin, hand, hit));
    }

    /** What the world makes of what your game told it. */
    static void replay() {
        for (Packet<?> p : SENT) {
            if (p instanceof ServerboundMovePlayerPacket m) look(twin, m.getYRot(twin.getYRot()), m.getXRot(twin.getXRot()));
            else if (p instanceof ServerboundSetCarriedItemPacket s) twin.getInventory().setSelectedSlot(s.getSlot());
            else if (p instanceof ServerboundUseItemOnPacket o) { useOn(o.hand(), o.hitResult()); }
            else if (p instanceof ServerboundUseItemPacket i) { look(twin, i.yRot(), i.xRot()); ItemStack s = twin.getItemInHand(i.hand()); if (!s.isEmpty()) s.use(there, twin, i.hand()); }
        }
        SENT.clear();
    }
    static final double[][] SPOTS = {{2.5, 64, .5}, {2.5, 64, 2.5}, {.5, 64, 2.5}, {-1.5, 64, 2.5}, {-1.5, 64, .5}};
    static int clicks() { for (double[] s : SPOTS) { aim(s[0], s[1], s[2]); click(use); } return SPOTS.length; }

    public static void main(String[] a) throws Exception {
        prepare();
        start(false, false, Items.STONE); clicks(); check(here.placed() == 0, "the game waits for the tick"); tick(); int normal = here.placed(); check(normal == 1, "the game places one a tick: " + normal);
        int most = 0;
        for (boolean slow : new boolean[]{false, true}) {
            String when = slow ? "slow motion: " : "full speed: ";
            start(true, slow, Items.STONE); int n = clicks(); check(here.placed() == n, when + "every click is done before the tick: " + here.placed()); most = Math.max(most, here.placed()); tick(); tick(); check(here.placed() == n, when + "the tick adds nothing: " + here.placed());
            for (double[] s : SPOTS) check(here.blocks.containsKey(BlockPos.containing(s[0], s[1], s[2])), when + "right where it was aimed at"); check(you.getMainHandItem().getCount() == 64 - n, when + "one off the stack for each"); replay(); check(here.blocks.equals(there.blocks), when + "the world has the same ones");

            // On top of each other and next to each other, each one on the one before.
            start(true, slow, Items.STONE); aim(2.5, 64, .5); click(use); aim(2.5, 65, .5); click(use); aim(2.001, 64.5, .5); click(use); check(here.placed() == 3, when + "a block on one that's just been placed: " + here.placed()); replay(); check(here.blocks.equals(there.blocks), when + "the world has those too");
            // Without a new frame in between, the second one goes on the first.
            start(true, slow, Items.STONE); aim(3.5, 64, .5); click(use); click(use); check(here.placed() == 2, when + "two clicks in one frame: " + here.placed()); replay(); check(here.blocks.equals(there.blocks), when + "the world has both");

            start(true, slow, Items.OAK_STAIRS); clicks(); Set<Object> ways = new HashSet<>(here.blocks.values()); check(ways.size() >= 3, when + "stairs face you: " + ways.size() + " ways"); replay(); check(here.blocks.equals(there.blocks), when + "stairs face the same way in the world");
            start(true, slow, Items.TORCH); clicks(); aim(2.5, 64, .5); replay(); check(here.placed() == 5 && here.blocks.equals(there.blocks), when + "torches: " + here.placed());

            // Clicks that hit nothing.
            start(true, slow, Items.STONE); aim(5, 90, 5); click(use); aim(2.5, 64, .5); tick(); check(here.placed() == (slow ? 0 : 1), when + "a click a moment too early: " + here.placed());
            start(true, slow, Items.STONE); aim(5, 90, 5); click(use); aim(2.5, 64, .5); click(use); aim(-1.5, 64, .5); tick(); check(here.placed() == 1, when + "a miss and a hit are one block: " + here.placed());
            start(true, slow, Items.STONE); aim(.5, 64, .5); click(use); check(here.placed() == 0, when + "not inside of you");

            // The slot that was picked right before the click.
            start(true, slow, Items.STONE, Items.DIRT); aim(2.5, 64, .5); click(use); press(keys.keyHotbarSlots[1]); aim(-1.5, 64, .5); click(use); check(here.getBlockState(new BlockPos(2, 64, 0)).is(Blocks.STONE) && here.getBlockState(new BlockPos(-2, 64, 0)).is(Blocks.DIRT), when + "number keys count for the clicks after them"); tick(); replay(); check(here.blocks.equals(there.blocks), when + "also in the world");
            start(true, slow, Items.STONE, Items.DIAMOND_SWORD); press(keys.keyHotbarSlots[1]); aim(2.5, 64, .5); click(use); check(here.placed() == 0 && count.getInt(keys.keyUse) == 1, when + "without a block it's the game's own business");

            // Keys that come first.
            start(true, slow, Items.STONE); press(keys.keyInventory); aim(2.5, 64, .5); click(use); check(here.placed() == 0 && count.getInt(keys.keyUse) == 1, when + "waits behind the inventory key"); KeyMapping.releaseAll();
            start(true, slow, Items.STONE); aim(2.5, 64, .5); click(attack); click(use); check(here.placed() == (slow ? 1 : 0), when + "a hit before it: " + here.placed()); KeyMapping.releaseAll();

            // Held down: the next one comes when it always did.
            List<List<Integer>> pace = new ArrayList<>();
            for (boolean on : new boolean[]{false, true}) { start(on, slow, Items.STONE); aim(4.5, 64, .5); down(use); List<Integer> l = new ArrayList<>(); for (int t = 0; t < 12; t++) { int before = here.placed(); tick(); if (here.placed() > before || t == 0) l.add(t); } pace.add(l); check(here.placed() == 3, when + "held down for 12 ticks: " + here.placed()); KeyMapping.releaseAll(); }
            check(pace.get(0).equals(pace.get(1)), when + "holding goes at the usual pace " + pace);

            // An offhand full of blocks.
            start(true, slow, Items.DIAMOND_PICKAXE); for (LocalPlayer p : List.of(you, twin)) p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.STONE, 64)); clicks(); check(here.placed() == 5, when + "from the offhand: " + here.placed()); replay(); check(here.blocks.equals(there.blocks), when + "from the offhand in the world");
            for (LocalPlayer p : List.of(you, twin)) p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            // Lily pads go by the water.
            start(true, slow, Items.LILY_PAD); for (Place w : List.of(here, there)) for (int x = -3; x < 4; x++) for (int z = -3; z < 4; z++) if (x != 0 || z != 0) w.blocks.put(new BlockPos(x, 63, z), Blocks.WATER.defaultBlockState()); int before = here.placed(); clicks(); check(here.placed() - before == 5, when + "lily pads: " + (here.placed() - before)); replay(); check(here.blocks.equals(there.blocks), when + "lily pads in the world");
        }

        // Anything goes, for a while.
        // The one thing the game gets wrong by itself: a click it does in the tick goes by where you look, and the world still has last tick's view then.
        Field yaw = LocalPlayer.class.getDeclaredField("yRotLast"), pitch = LocalPlayer.class.getDeclaredField("xRotLast"); yaw.setAccessible(true); pitch.setAccessible(true); int own = 0, compared = 0;
        Item[] all = {Items.STONE, Items.OAK_STAIRS, Items.TORCH, Items.OAK_SLAB, Items.OAK_LOG, Items.LADDER, Items.OAK_FENCE, Items.LEVER, Items.FURNACE}; long done = 0, ticks = 0, best = 0; int rounds = 3000;
        for (int r = 0; r < rounds; r++) {
            boolean slow = r % 2 == 0, late = false; start(true, slow, all);
            for (int t = 0; t < 12; t++) {
                int before = here.placed(), now = 0;
                for (int c = dice.nextInt(6); c > 0; c--) { if (dice.nextInt(4) == 0) { press(keys.keyHotbarSlots[dice.nextInt(9)]); } aim(dice.nextDouble() * 8 - 4, 64 + dice.nextDouble() * 3, dice.nextDouble() * 8 - 4); int was = here.placed(); click(use); int plus = here.placed() - was; check(plus >= 0 && plus <= 1, "one click, " + plus + " blocks"); now += plus; }
                best = Math.max(best, now); done += now; if (dice.nextInt(3) == 0) aim(dice.nextDouble() * 8 - 4, 64, dice.nextDouble() * 8 - 4); late |= count.getInt(keys.keyUse) > 0 && (yaw.getFloat(you) != you.getYRot() || pitch.getFloat(you) != you.getXRot()); tick(); ticks++; if (slow) check(here.placed() - before == now, "in slow motion nothing shows up later");
            }
            replay(); if (late) { check(!slow, "round " + r + ": nothing is left for the tick in slow motion"); if (!here.blocks.equals(there.blocks)) own++; continue; }
            compared++; check(here.blocks.equals(there.blocks), "round " + r + ": the world differs");
            for (int i = 0; i < 9; i++) check(ItemStack.matches(you.getInventory().getItem(i), twin.getInventory().getItem(i)), "round " + r + ": the hotbar differs");
        }
        System.out.println("DRYPLACE " + wrong + " wrong of " + checks + ", 5 clicks in a tick: " + normal + " block without Quick Place, " + most + " with it. " + done + " blocks in " + ticks + " made up ticks, up to " + best + " in one. " + compared + " rounds the same in the world, " + (rounds - compared) + " with a click done by the game itself, " + own + " of them different");
    }
}
