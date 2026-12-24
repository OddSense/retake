import com.studiobing.retake.copy.Copier; import com.studiobing.retake.state.*;
import java.lang.reflect.*; import java.util.*;
import net.minecraft.core.*; import net.minecraft.server.level.*; import net.minecraft.world.entity.*; import net.minecraft.world.entity.ai.*; import net.minecraft.world.entity.ai.behavior.*; import net.minecraft.world.entity.ai.memory.*; import net.minecraft.world.entity.schedule.Activity; import net.minecraft.world.item.*;
/** What a mob is doing, and the timers and lists the game and Lithium keep out of sight. */
public class DryMobs {
    static final sun.misc.Unsafe U = DryRun.U;
    static int bad; static void check(String what, boolean ok) { if (!ok) bad++; System.out.println((ok ? "ok   " : "WRONG ") + what); }
    static Object f(Class<?> c, Object o, String n) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); return f.get(o); }
    static void set(Class<?> c, Object o, String n, Object v) throws Exception { Field f = c.getDeclaredField(n); U.putObject(o, U.objectFieldOffset(f), v); }
    static boolean lithium() { return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("lithium"); }
    static ServerLevel level; static Mob mob;

    /** Walks for ten ticks, like a piglin brute on its way somewhere. */
    static class Walk extends Behavior<LivingEntity> {
        int steps, started; Walk() { super(Map.of(MemoryModuleType.WALK_TARGET, MemoryStatus.VALUE_PRESENT), 200); }
        public boolean canStillUse(ServerLevel l, LivingEntity b, long t) { return b.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET) && steps < 10; }
        public void start(ServerLevel l, LivingEntity b, long t) { steps = 0; started++; }
        public void tick(ServerLevel l, LivingEntity b, long t) { steps++; }
        public void stop(ServerLevel l, LivingEntity b, long t) { b.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET); }
    }
    static void go() { mob.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new BlockPos(9, 64, 9), 1F, 1)); }
    static void ticks(int n) { for (int i = 0; i < n; i++) ((Brain) mob.getBrain()).tick(level, mob); }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap(); System.out.println("with Lithium: " + lithium());
        level = (ServerLevel) U.allocateInstance(ServerLevel.class);
        set(net.minecraft.world.level.Level.class, level, "random", net.minecraft.util.RandomSource.create(4));
        for (Field f : net.minecraft.world.level.Level.class.getDeclaredFields()) if (f.getType() == net.minecraft.world.level.storage.WritableLevelData.class) U.putObject(level, U.objectFieldOffset(f), Proxy.newProxyInstance(DryMobs.class.getClassLoader(), new Class[]{net.minecraft.world.level.storage.ServerLevelData.class, net.minecraft.world.level.storage.WritableLevelData.class}, (p, m, x) -> m.getReturnType() == long.class ? (Object) 1000L : m.getReturnType() == int.class ? (Object) 0 : m.getReturnType() == boolean.class ? (Object) false : null));
        mob = (Mob) U.allocateInstance(net.minecraft.world.entity.monster.piglin.PiglinBrute.class); set(Entity.class, mob, "level", level);
        brute(); timers(); if (lithium()) { lists(); chest(); }
        System.out.println("DRYMOBS " + bad + " wrong");
    }

    static void brute() throws Exception {
        Brain<LivingEntity> brain = new Brain<>(); ((Map) f(Brain.class, brain, "memories")).put(MemoryModuleType.WALK_TARGET, MemorySlot.create()); ((Map) f(Brain.class, brain, "memories")).put(MemoryModuleType.ATTACK_COOLING_DOWN, MemorySlot.create());
        Walk walk = new Walk(); brain.addActivity(Activity.CORE, com.google.common.collect.ImmutableList.of(com.mojang.datafixers.util.Pair.of(0, walk)), Set.of(), Set.of()); brain.setCoreActivities(Set.of(Activity.CORE)); brain.useDefaultActivity(); set(LivingEntity.class, mob, "brain", brain);
        go(); ticks(4); int at = walk.steps; check("walks (" + at + " steps)", at >= 3 && brain.getRunningBehaviors().size() == 1);
        brain.setMemoryWithExpiry(MemoryModuleType.ATTACK_COOLING_DOWN, true, 30);
        Copier.Node save = new Copier.Capture().root(brain);
        for (int r = 0; r < 3; r++) {
            ticks(40); check("round " + r + ": got there and stands still", brain.getRunningBehaviors().isEmpty() && walk.steps == 10 && !brain.hasMemoryValue(MemoryModuleType.ATTACK_COOLING_DOWN));
            new Copier.Restore().root(save); check("  back mid-walk", walk.steps == at && brain.getRunningBehaviors().contains(walk) && brain.getTimeUntilExpiry(MemoryModuleType.ATTACK_COOLING_DOWN) == 30);
            ticks(3); check("  walks on after the rewind (" + walk.steps + " steps)", walk.steps == at + 3);
            ticks(20); int started = walk.started; go(); ticks(3); check("  and can start another walk", walk.started == started + 1 && walk.steps > 0 && walk.steps < 10);
            new Copier.Restore().root(save);
        }
        // The other way around: standing at the save, walking at the rewind.
        ticks(40); save = new Copier.Capture().root(brain); go(); ticks(3); new Copier.Restore().root(save); int s = walk.steps; ticks(3); check("standing at the save stays standing", brain.getRunningBehaviors().isEmpty() && walk.steps == s);
        go(); ticks(3); check("  and can walk after that", walk.steps > 0 && brain.getRunningBehaviors().size() == 1);
    }

    /** Everything of this type inside, also what code took along. */
    static <T> void find(Object o, Class<T> type, List<T> out, Set<Object> seen) throws Exception {
        if (o == null || !seen.add(o)) return; if (type.isInstance(o)) { out.add((T) o); return; } String n = o.getClass().getName(); if (o instanceof Class || !n.startsWith("net.minecraft.world.entity.ai") && !n.contains("$$Lambda")) return;
        if (o instanceof Enum) return; for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && !f.getType().isPrimitive()) { f.setAccessible(true); find(f.get(o), type, out, seen); }
    }
    static <T> List<T> find(Object o, Class<T> type) throws Exception { List<T> l = new ArrayList<>(); find(o, type, l, Collections.newSetFromMap(new IdentityHashMap<>())); return l; }

    static void timers() throws Exception {
        Object home = SetClosestHomeAsWalkTarget.create(1F); var time = find(home, org.apache.commons.lang3.mutable.MutableLong.class).get(0); var tried = find(home, it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap.class).get(0);
        time.setValue(500); tried.put(7, 70); Copier.Node n = new Copier.Capture().root(home);
        for (int r = 0; r < 2; r++) { time.setValue(9000 + r); tried.clear(); tried.put(8, 80); new Copier.Restore().root(n); check("looking for a bed: its timer and what was tried are back", time.longValue() == 500 && tried.size() == 1 && tried.get(7) == 70); }
        Copier.Diff d = new Copier.Diff(10); d.compare("home", n, new Copier.Capture().root(home)); check("  the check agrees " + d.lines, d.lines.isEmpty()); time.setValue(1); d = new Copier.Diff(10); d.compare("home", n, new Copier.Capture().root(home)); check("  and would notice a difference " + d.lines, d.lines.size() == 1);
        Object look = SetEntityLookTargetSometimes.create(8F, net.minecraft.util.valueproviders.UniformInt.of(30, 60)); Object ticker = find(look, SetEntityLookTargetSometimes.Ticker.class).get(0); Field left = ticker.getClass().getDeclaredField("ticksUntilNextStart"); left.setAccessible(true); left.setInt(ticker, 44);
        n = new Copier.Capture().root(look); left.setInt(ticker, 2); new Copier.Restore().root(n); check("looking around: its timer is back", left.getInt(ticker) == 44);
        // A task that picks one of a few others in turn.
        Walk one = new Walk(), two = new Walk(); Object gate = new RunOne<LivingEntity>(List.of(com.mojang.datafixers.util.Pair.of(one, 1), com.mojang.datafixers.util.Pair.of(two, 1))); one.steps = 3; n = new Copier.Capture().root(gate); one.steps = 9; two.steps = 9; new Copier.Restore().root(n); check("tasks inside of a task are back", one.steps == 3 && two.steps == 0);
        Object picky = BehaviorTriggers(one2 = SetEntityLookTargetSometimes.create(8F, net.minecraft.util.valueproviders.UniformInt.of(30, 60))); ticker = find(one2, SetEntityLookTargetSometimes.Ticker.class).get(0); left.setInt(ticker, 12); n = new Copier.Capture().root(picky); left.setInt(ticker, 1); new Copier.Restore().root(n); check("also when they're inside of code", left.getInt(ticker) == 12);
    }
    static Object one2; static Object BehaviorTriggers(Object o) throws Exception { return TriggerGate.triggerOneShuffled(List.of(com.mojang.datafixers.util.Pair.of((OneShot) o, 1))); }

    /** Lithium's own list of who is walking, which blocks changing are told to. */
    static void lists() throws Exception {
        Class<?> data = Class.forName("net.caffeinemc.mods.lithium.common.world.LithiumData"), data2 = Class.forName("net.caffeinemc.mods.lithium.common.world.LithiumData$Data");
        Object d = U.allocateInstance(data2); it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<Object> walking = new it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<>(); Field w = data2.getDeclaredField("activeNavigations");
        w.setAccessible(true); d = data2.getDeclaredConstructors()[0].getParameterCount() > 1 ? make(data2, walking) : make2(data2, walking);
        for (Field f : net.minecraft.world.level.Level.class.getDeclaredFields()) if (f.getType() == data2) U.putObject(level, U.objectFieldOffset(f), d);
        check("found Lithium's list", data.getMethod("lithium$getData").invoke(level) == d);
        var nav = (net.minecraft.world.entity.ai.navigation.GroundPathNavigation) U.allocateInstance(net.minecraft.world.entity.ai.navigation.GroundPathNavigation.class); var nav2 = (net.minecraft.world.entity.ai.navigation.GroundPathNavigation) U.allocateInstance(net.minecraft.world.entity.ai.navigation.GroundPathNavigation.class);
        set(net.minecraft.world.entity.ai.navigation.PathNavigation.class, nav, "path", new net.minecraft.world.level.pathfinder.Path(List.of(), BlockPos.ZERO, true)); set(Mob.class, mob, "navigation", nav);
        Mob still = (Mob) U.allocateInstance(net.minecraft.world.entity.monster.piglin.PiglinBrute.class); set(Mob.class, still, "navigation", nav2); mob.setId(5); still.setId(6);
        for (Field f : Mob.class.getDeclaredFields()) if (f.getName().contains("registeredNavigation")) { U.putObject(mob, U.objectFieldOffset(f), nav); U.putObject(still, U.objectFieldOffset(f), nav2); }
        set(ServerLevel.class, level, "navigatingMobs", new HashSet<>(List.of(mob, still)));
        var manager = (net.minecraft.world.level.entity.PersistentEntitySectionManager) U.allocateInstance(net.minecraft.world.level.entity.PersistentEntitySectionManager.class); var storage = new net.minecraft.world.level.entity.EntitySectionStorage<Entity>(Entity.class, p -> net.minecraft.world.level.entity.Visibility.TICKING); set(net.minecraft.world.level.entity.PersistentEntitySectionManager.class, manager, "sectionStorage", storage); set(ServerLevel.class, level, "entityManager", manager);
        var section = storage.getOrCreateSection(SectionPos.asLong(1, 4, 1)); Field crowd = null; for (Field f : section.getClass().getDeclaredFields()) if (f.getType().getSimpleName().equals("ReferenceMaskedList")) crowd = f; check("found Lithium's crowd list", crowd != null); crowd.setAccessible(true); crowd.set(section, crowd.getType().getDeclaredConstructor().newInstance());
        walking.add(nav2); Method m = Class.forName("com.studiobing.retake.state.LithiumLists").getDeclaredMethod("refresh", ServerLevel.class); m.setAccessible(true); m.invoke(null, level);
        check("only the one that's walking is in it", walking.size() == 1 && walking.contains(nav)); check("the crowd list starts over", crowd.get(section) == null);
    }
    static Object make(Class<?> c, Object walking) throws Exception { Constructor<?> k = null; for (Constructor<?> x : c.getDeclaredConstructors()) if (k == null || x.getParameterCount() > k.getParameterCount()) k = x; Object[] args = new Object[k.getParameterCount()]; for (int i = 0; i < args.length; i++) if (k.getParameterTypes()[i].isInstance(walking)) args[i] = walking; k.setAccessible(true); return k.newInstance(args); }
    static Object make2(Class<?> c, Object walking) throws Exception { return make(c, walking); }

    /** A chest that a hopper has touched keeps its things in a list of Lithium's. */
    static void chest() throws Exception {
        Items.DIAMOND.toString(); ItemStack one, two; try { one = new ItemStack(Items.DIAMOND, 5); two = new ItemStack(Items.DIRT, 64); one.isEmpty(); } catch (Throwable t) { System.out.println("skip items: " + t); return; }
        NonNullList<ItemStack> plain = NonNullList.withSize(27, ItemStack.EMPTY); plain.set(0, one); plain.set(5, two); Constructor<?> k = Class.forName("net.caffeinemc.mods.lithium.common.hopper.LithiumStackList").getConstructor(NonNullList.class, int.class);
        NonNullList<ItemStack> list; try { list = (NonNullList<ItemStack>) k.newInstance(plain, 64); } catch (InvocationTargetException e) { System.out.println("skip items: " + e.getCause()); return; }
        Object[] chest = {list}; Copier.Node n = new Copier.Capture().root(chest); long[] numbers = DryRun.read(list);
        for (int r = 0; r < 2; r++) { list.set(0, ItemStack.EMPTY); two.shrink(10); list.set(7, new ItemStack(Items.STICK, 3)); new Copier.Restore().root(n); check("a chest with a hopper has the same things again", list.get(0) == one && one.getCount() == 5 && list.get(5) == two && two.getCount() == 64 && list.get(7).isEmpty() && Arrays.equals(numbers, DryRun.read(list))); }
    }
}
