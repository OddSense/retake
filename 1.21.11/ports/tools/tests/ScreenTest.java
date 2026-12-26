import com.studiobing.retake.copy.Copier;
import it.unimi.dsi.fastutil.objects.*;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.gui.screens.inventory.*;

/**
 * Made up screens with everything on them that a screen can have, saved, changed all over, and put back. Whatever is still different then is
 * something the mod forgets. The made up ones are filled by looking at the fields the game has, so a new one can't be missed.
 */
public class ScreenTest {
    static final Random r = new Random(11);
    static final sun.misc.Unsafe U = DryRun.U;
    /** What a screen only points at, and what's worked out again before every frame or when the window changes. */
    static final Set<String> NOT = Set.of("net.minecraft.client.gui.layouts", "net.minecraft.client.gui.Font", "net.minecraft.client.gui.Gui", "net.minecraft.client.gui.Hud", "net.minecraft.client.gui.components.Tooltip", "net.minecraft.client.gui.components.IMEPreeditOverlay");
    /** These only point at something that's on the screen anyway. */
    static final Set<String> POINTS = Set.of("focused", "hoveredButton", "selectedTab", "opener", "hoveredTabButton", "input");
    /** The game never changes what's in these. It makes them once, or puts another list in their place. */
    static final Set<String> FIXED = Set.of("icons", "buttons", "formatters", "selectedEntries", "recipeCollections", "tabInfos", "tabs", "slots", "itemSlotMouseActions", "suggestionList");
    /** What the narrator is about to say, and Fabric's own way of looking at the lists. */
    static final Set<String> SOUNDLESS = Set.of("narrationState", "fabricButtons");
    static int wrong, checks, objects;

    static boolean ours(Class<?> c) {
        String n = c.getName();
        return (n.startsWith("net.minecraft.client.gui.") || n.contains("SignText$Mutable")) && NOT.stream().noneMatch(n::startsWith) && !c.isEnum() && !c.isRecord() && !Screen.class.isAssignableFrom(c) && !n.contains("RecipeCollection");
    }

    static List<Field> fields(Class<?> of) {
        List<Field> all = new ArrayList<>();
        for (Class<?> c = of; c != null && c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && !f.getName().startsWith("this$") && !SOUNDLESS.contains(f.getName())) all.add(f);
        return all;
    }

    static Object read(Object o, String name) {
        for (Field f : fields(o.getClass())) if (f.getName().equals(name)) return get(o, f);
        throw new IllegalArgumentException(o.getClass() + " has no " + name);
    }

    static Object get(Object o, Field f) { return f.getType().isPrimitive() ? null : U.getObject(o, U.objectFieldOffset(f)); }
    static void set(Object o, Field f, Object v) { U.putObject(o, U.objectFieldOffset(f), v); }

    static void number(Object o, Field f) {
        long at = U.objectFieldOffset(f); Class<?> t = f.getType();
        if (t == boolean.class) U.putBoolean(o, at, r.nextBoolean()); else if (t == int.class) U.putInt(o, at, r.nextInt(1000)); else if (t == long.class) U.putLong(o, at, r.nextInt(100000));
        else if (t == float.class) U.putFloat(o, at, r.nextFloat()); else if (t == double.class) U.putDouble(o, at, r.nextDouble()); else if (t == char.class) U.putChar(o, at, (char) r.nextInt(500)); else U.putByte(o, at, (byte) r.nextInt(100));
    }

    static Object number(Object o, Field f, boolean read) {
        long at = U.objectFieldOffset(f); Class<?> t = f.getType();
        return t == boolean.class ? (Object) U.getBoolean(o, at) : t == int.class ? (Object) U.getInt(o, at) : t == long.class ? (Object) U.getLong(o, at) : t == float.class ? (Object) U.getFloat(o, at) : t == double.class ? (Object) U.getDouble(o, at) : t == char.class ? (Object) U.getChar(o, at) : (Object) U.getByte(o, at);
    }

    static Class<?> raw(Type t) {
        return t instanceof Class<?> c ? c : t instanceof ParameterizedType p ? raw(p.getRawType()) : t instanceof WildcardType w ? raw(w.getUpperBounds()[0]) : t instanceof TypeVariable<?> v ? raw(v.getBounds()[0]) : Object.class;
    }

    static Object one(Class<?> c, int deep) throws Exception {
        if (c == String.class) return "s" + r.nextInt(100000);
        if (c == net.minecraft.network.chat.Component.class) return net.minecraft.network.chat.Component.literal("c" + r.nextInt(100000));
        Class<?> plain = net.minecraft.client.gui.components.Button.Plain.class;
        if (c != Object.class && c.getName().startsWith("net.minecraft.client.gui.components") && c.isAssignableFrom(plain) && (c.isInterface() || Modifier.isAbstract(c.getModifiers()))) return deep > 0 ? make(plain, deep - 1) : null;
        if (ours(c) && !c.isInterface() && !Modifier.isAbstract(c.getModifiers()) && deep > 0) return make(c, deep - 1);
        return null;
    }

    static Object make(Class<?> c, int deep) throws Exception {
        Object o = U.allocateInstance(c); fill(o, deep); return o;
    }

    static void fill(Object o, int deep) throws Exception {
        objects++;
        for (Field f : fields(o.getClass())) {
            Class<?> t = f.getType(); Type in = f.getGenericType() instanceof ParameterizedType p ? p.getActualTypeArguments()[0] : Object.class;
            if (t.isPrimitive()) number(o, f);
            else if (POINTS.contains(f.getName())) set(o, f, null);
            else if (Reference2ObjectMap.class.isAssignableFrom(t)) { var m = new Reference2ObjectArrayMap<Object, Object>(); for (int i = 0; i < 3; i++) m.put(new Object(), new Object()); set(o, f, m); }
            else if (t == com.google.common.collect.ImmutableList.class) { List<Object> l = new ArrayList<>(); for (int i = 0; i < 3; i++) { Object x = one(raw(in), deep); if (x != null) l.add(x); } set(o, f, com.google.common.collect.ImmutableList.copyOf(l)); }
            else if (t.isAssignableFrom(ArrayList.class) && Collection.class.isAssignableFrom(t) || t == Set.class) {
                Collection<Object> l = t == Set.class ? new HashSet<>() : new ArrayList<>();
                // What it's a list of only matters where it's something with fields of its own.
                for (int i = 0; i < 3; i++) { Object x = t == Set.class ? null : one(raw(in), deep); l.add(x != null ? x : new Object()); }
                set(o, f, FIXED.contains(f.getName()) && l instanceof List<?> ? List.copyOf(l) : l);
            } else if (t.isArray() && !t.getComponentType().isPrimitive()) { Object[] a = (Object[]) Array.newInstance(t.getComponentType(), 4); for (int i = 0; i < 4; i++) a[i] = one(t.getComponentType(), deep); set(o, f, a); }
            else set(o, f, t == net.minecraft.world.entity.player.StackedItemContents.class ? have() : one(t, deep));
        }
    }

    static Object have() {
        var h = new net.minecraft.world.entity.player.StackedItemContents(); change(h); return h;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void change(net.minecraft.world.entity.player.StackedItemContents h) {
        Reference2IntOpenHashMap m = (Reference2IntOpenHashMap) read(read(h, "raw"), "amounts"); m.clear(); for (int i = 0; i < 3; i++) m.put(new Object(), r.nextInt(64));
    }

    /** Everything there is on a screen, by looking and not by asking the mod. */
    static void walk(Object o, Map<Object, Object> seen, String path, Map<Object, String> paths) {
        if (o == null || seen.containsKey(o)) return;
        Map<Object, Object> is = new LinkedHashMap<>(); seen.put(o, is); paths.put(o, path);
        if (o instanceof Map<?, ?> m) { m.forEach((k, v) -> is.put(System.identityHashCode(k), v instanceof Integer ? v : System.identityHashCode(v))); return; }
        if (o instanceof Collection<?> || o instanceof Object[]) {
            int i = 0; for (Object x : o instanceof Collection<?> c ? c : Arrays.asList((Object[]) o)) { is.put(o instanceof Set<?> ? System.identityHashCode(x) : i, System.identityHashCode(x)); i++; if (x != null && (ours(x.getClass()))) walk(x, seen, path + "[" + x.getClass().getSimpleName() + "]", paths); }
            return;
        }
        for (Field f : fields(o.getClass())) {
            if (f.getType().isPrimitive()) { is.put(f, number(o, f, true)); continue; }
            Object v = get(o, f); is.put(f, System.identityHashCode(v));
            if (v == null) continue;
            if (v instanceof net.minecraft.world.entity.player.StackedItemContents) walk(read(read(v, "raw"), "amounts"), seen, path + "." + f.getName(), paths);
            else if (v instanceof Collection<?> || v instanceof Map<?, ?> || v instanceof Object[] || ours(v.getClass())) walk(v, seen, path + "." + f.getName(), paths);
        }
    }

    /** The way the game would: numbers and what isn't final anywhere, and whatever is in a list. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void scramble(Object o) {
        if (o instanceof Reference2IntOpenHashMap m) { m.clear(); m.put(new Object(), 1); return; }
        if (o instanceof Map m) { m.clear(); m.put(new Object(), new Object()); return; }
        if (o instanceof com.google.common.collect.ImmutableList || o instanceof List && o.getClass().getName().startsWith("java.util.Immutable")) return;
        if (o instanceof Collection c) { List<Object> l = new ArrayList<>(c); Collections.shuffle(l, r); c.clear(); c.addAll(l.subList(0, r.nextInt(l.size() + 1))); return; }
        if (o instanceof String[] a) { a[r.nextInt(a.length)] = "other"; return; }
        if (o instanceof net.minecraft.network.chat.Component[] a) { a[r.nextInt(a.length)] = net.minecraft.network.chat.Component.literal("other"); return; }
        if (o instanceof Object[]) return;
        for (Field f : fields(o.getClass())) {
            if (Modifier.isFinal(f.getModifiers())) continue;
            if (f.getType().isPrimitive()) number(o, f); else if (f.getType() == String.class) set(o, f, "other"); else if (r.nextBoolean()) set(o, f, null);
        }
    }

    /** What the armor stand on it wears is worked out again, so there has to be one, and something it can look at. */
    static void smithing(Screen s) throws Exception {
        var menu = (net.minecraft.world.inventory.SmithingMenu) U.allocateInstance(net.minecraft.world.inventory.SmithingMenu.class); var slots = net.minecraft.core.NonNullList.<net.minecraft.world.inventory.Slot>create();
        for (int i = 0; i < 4; i++) {
            Object slot = U.allocateInstance(net.minecraft.world.inventory.Slot.class); slots.add((net.minecraft.world.inventory.Slot) slot);
            for (Field f : fields(slot.getClass())) if (f.getName().equals("container")) set(slot, f, new net.minecraft.world.SimpleContainer(4));
        }
        for (Field f : fields(menu.getClass())) if (f.getName().equals("slots")) set(menu, f, slots);
        for (Field f : fields(s.getClass())) if (f.getName().equals("menu")) set(s, f, menu); else if (f.getName().equals("armorStandPreview")) set(s, f, new net.minecraft.client.renderer.entity.state.ArmorStandRenderState());
    }

    /** Lids, spawners and the like, written down and read again the way a save's notes are. */
    static void blocks() throws Exception {
        Class<?> moving = Class.forName("com.studiobing.retake.state.MovingBlocks"), block = Class.forName("com.studiobing.retake.state.Stance$Block");
        Class<?> be = net.minecraft.world.level.block.entity.BlockEntity.class;
        Method note = moving.getDeclaredMethod("note", be), show = moving.getDeclaredMethod("show", be, block), part = moving.getDeclaredMethod("part", be); for (Method m : new Method[]{note, show, part}) m.setAccessible(true);
        net.minecraft.world.level.block.Block[] all = {net.minecraft.world.level.block.Blocks.ENCHANTING_TABLE, net.minecraft.world.level.block.Blocks.CHEST, net.minecraft.world.level.block.Blocks.TRAPPED_CHEST, net.minecraft.world.level.block.Blocks.ENDER_CHEST, net.minecraft.world.level.block.Blocks.SHULKER_BOX,
                net.minecraft.world.level.block.Blocks.CONDUIT, net.minecraft.world.level.block.Blocks.SPAWNER, net.minecraft.world.level.block.Blocks.TRIAL_SPAWNER, net.minecraft.world.level.block.Blocks.VAULT, net.minecraft.world.level.block.Blocks.DRAGON_HEAD};
        for (int round = 0; round < 200; round++) for (var kind : all) {
            Object a = entity(kind), b = entity(kind), of = says(part.invoke(null, a), "of"), to = says(part.invoke(null, b), "of"); Class<?> as = (Class<?>) says(part.invoke(null, a), "as");
            for (Field f : fields(as)) if (f.getType().isPrimitive()) number(of, f);
            Object n = note.invoke(null, a); checks++;
            if (n == null) { if ((boolean) says(part.invoke(null, a), "moves")) { wrong++; System.out.println("WRONG no note about " + kind); } continue; }
            var gson = new com.google.gson.Gson(); show.invoke(null, b, gson.fromJson(gson.toJson(n), block));
            for (Field f : fields(as)) if (f.getType().isPrimitive() && !number(of, f, true).equals(number(to, f, true))) { wrong++; System.out.println("WRONG " + kind + " " + f.getName()); }
        }
    }
    /** What was in an open screen goes into somebody's file, and nothing that was in there already gets lost. */
    static void loose() throws Exception {
        Method put = Class.forName("com.studiobing.retake.LooseItems").getDeclaredMethod("put", net.minecraft.nbt.CompoundTag.class, List.class, com.mojang.serialization.DynamicOps.class); put.setAccessible(true);
        var ops = net.minecraft.data.registries.VanillaRegistries.createWorldLookup().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE); var codec = net.minecraft.world.ItemStackWithSlot.CODEC;
        var kinds = new net.minecraft.world.item.Item[]{net.minecraft.world.item.Items.DIAMOND, net.minecraft.world.item.Items.STICK, net.minecraft.world.item.Items.BREAD};
        for (int round = 0; round < 300; round++) {
            var player = new net.minecraft.nbt.CompoundTag(); int[] want = new int[3], got = new int[3]; int free = 0;
            for (String where : new String[]{"Inventory", "EnderItems"}) {
                int slots = where.equals("Inventory") ? 36 : 27, full = r.nextInt(4); var list = new net.minecraft.nbt.ListTag();
                for (int i = 0; i < slots; i++) if (full == 3 || r.nextInt(4) < full) { int k = r.nextInt(3), n = 1 + r.nextInt(64); want[k] += n; list.add(codec.encodeStart(ops, new net.minecraft.world.ItemStackWithSlot(i, new net.minecraft.world.item.ItemStack(kinds[k], n))).getOrThrow()); } else free++;
                if (r.nextInt(5) > 0 || !list.isEmpty()) player.put(where, list);
            }
            List<net.minecraft.world.item.ItemStack> items = new ArrayList<>(); int most = r.nextInt(12);
            for (int i = 0; i < most; i++) { int k = r.nextInt(3), n = 1 + r.nextInt(64); if (i < free) want[k] += n; items.add(new net.minecraft.world.item.ItemStack(kinds[k], n)); }
            int left = (int) put.invoke(null, player, items, ops); checks++; if (left != Math.max(0, most - free) || items.size() != most) { wrong++; System.out.println("WRONG " + left + " stacks left"); }
            Set<String> slots = new HashSet<>();
            for (String where : new String[]{"Inventory", "EnderItems"}) for (var tag : player.getListOrEmpty(where)) {
                var one = codec.parse(ops, tag).getOrThrow(); checks++;
                if (!slots.add(where + one.slot()) || !one.isValidInContainer(where.equals("Inventory") ? 36 : 27)) { wrong++; System.out.println("WRONG slot " + where + " " + one.slot()); }
                for (int k = 0; k < 3; k++) if (one.stack().is(kinds[k])) got[k] += one.stack().getCount();
            }
            if (!Arrays.equals(want, got)) { wrong++; System.out.println("WRONG items " + Arrays.toString(got) + " instead of " + Arrays.toString(want)); }
        }
    }
    /** What F3 shows is the same after it was written down and read again. */
    static void lines() throws Exception {
        Class<?> lines = Class.forName("com.studiobing.retake.state.DebugLines"); Constructor<?> make = lines.getDeclaredConstructors()[0]; make.setAccessible(true);
        Method written = lines.getDeclaredMethod("written"), read = lines.getDeclaredMethod("read", boolean.class, Map.class); written.setAccessible(true); read.setAccessible(true);
        var kinds = net.minecraft.client.gui.components.debug.DebugScreenEntryStatus.values(); Set<Object> known = new HashSet<>();
        for (var some : net.minecraft.client.gui.components.debug.DebugScreenEntries.PROFILES.values()) known.addAll(some.keySet());
        for (int round = 0; round < 300; round++) {
            Map<Object, Object> all = new HashMap<>(); for (Object one : known) if (r.nextBoolean()) all.put(one, kinds[r.nextInt(kinds.length)]);
            Object was = make.newInstance(r.nextBoolean(), all); var gson = new com.google.gson.Gson();
            Object now = read.invoke(null, says(was, "open"), gson.fromJson(gson.toJson(written.invoke(was)), Map.class)); checks += Math.max(1, all.size());
            if (!was.equals(now)) { wrong++; System.out.println("WRONG F3 " + now + " instead of " + was); }
        }
        if (known.isEmpty()) { wrong++; System.out.println("WRONG F3 has no lines"); }
    }
    /** A key that's set to toggle is on again after a rewind if it was, and one that has to be held is never touched. */
    static void toggles() throws Exception {
        Class<?> access = Class.forName("com.studiobing.retake.state.Access"); Method now = access.getDeclaredMethod("toggles", net.minecraft.client.Options.class), back = access.getDeclaredMethod("setToggles", net.minecraft.client.Options.class, int[].class); now.setAccessible(true); back.setAccessible(true);
        String[] names = {"keyShift", "keySprint", "keyUse", "keyAttack"}, parts = {"isDown", "releasedByScreenWhenDown"};
        for (int round = 0; round < 400; round++) {
            var options = (net.minecraft.client.Options) U.allocateInstance(net.minecraft.client.Options.class); boolean[] sticky = new boolean[4]; Object[] keys = new Object[4]; boolean[][] was = new boolean[4][2];
            for (int i = 0; i < 4; i++) {
                boolean on = sticky[i] = r.nextBoolean(); keys[i] = U.allocateInstance(net.minecraft.client.ToggleKeyMapping.class); set(keys[i], field(keys[i], "needsToggle"), (java.util.function.BooleanSupplier) () -> on); set(options, field(options, names[i]), keys[i]);
                for (int k = 0; k < 2; k++) U.putBoolean(keys[i], U.objectFieldOffset(field(keys[i], parts[k])), was[i][k] = r.nextBoolean());
            }
            Object saved = now.invoke(null, options); boolean[][] then = new boolean[4][2];
            for (int i = 0; i < 4; i++) for (int k = 0; k < 2; k++) U.putBoolean(keys[i], U.objectFieldOffset(field(keys[i], parts[k])), then[i][k] = r.nextBoolean());
            back.invoke(null, options, saved);
            for (int i = 0; i < 4; i++) for (int k = 0; k < 2; k++) { checks++; if (U.getBoolean(keys[i], U.objectFieldOffset(field(keys[i], parts[k]))) != (sticky[i] ? was : then)[i][k]) { wrong++; System.out.println("WRONG " + names[i] + "." + parts[k]); } }
        }
    }
    static Field field(Object of, String name) { for (Field f : fields(of.getClass())) if (f.getName().equals(name)) return f; throw new IllegalArgumentException(of.getClass() + " has no " + name); }
    /** The same luck shuffles a list the same way, and different luck another way. */
    static void shuffles() throws Exception {
        Class<?> luck = Class.forName("com.studiobing.retake.state.Luck"); Method from = luck.getDeclaredMethod("from", long.class, java.util.function.Supplier.class), shuffle = luck.getDeclaredMethod("shuffle", List.class), counted = luck.getDeclaredMethod("counted");
        List<Integer> start = java.util.stream.IntStream.range(0, 40).boxed().toList(); Set<Object> seen = new HashSet<>();
        for (long seed = 0; seed < 500; seed++) {
            List<List<Integer>> twice = new ArrayList<>();
            for (int i = 0; i < 2; i++) twice.add((List<Integer>) from.invoke(null, seed, (java.util.function.Supplier<Object>) () -> { try { List<Integer> l = new ArrayList<>(start); if (!(boolean) counted.invoke(null)) throw new IllegalStateException("dice aren't counted"); shuffle.invoke(null, l); return l; } catch (ReflectiveOperationException e) { throw new RuntimeException(e); } }));
            checks++; if (!twice.get(0).equals(twice.get(1)) || !new HashSet<>(twice.get(0)).equals(new HashSet<>(start)) || !seen.add(twice.get(0))) { wrong++; System.out.println("WRONG shuffle " + twice); }
        }
    }
    /** Of what's in an open screen, only what somebody can put there themselves is theirs. The rest is what they'd get for it. */
    static void slots() throws Exception {
        Class<?> open = Class.forName("com.studiobing.retake.OpenScreen"), place = Class.forName("com.studiobing.retake.OpenScreen$Where");
        Method only = open.getDeclaredMethod("onlyInScreen", net.minecraft.world.inventory.AbstractContainerMenu.class, net.minecraft.world.inventory.Slot.class, place); only.setAccessible(true);
        Constructor<?> somewhere = place.getDeclaredConstructor(); somewhere.setAccessible(true); Object where = somewhere.newInstance(); int theirs = 0, made = 0;
        Class<?>[] kinds = {net.minecraft.world.inventory.LoomMenu.class, net.minecraft.world.inventory.CartographyTableMenu.class, net.minecraft.world.inventory.GrindstoneMenu.class, net.minecraft.world.inventory.EnchantmentMenu.class, net.minecraft.world.inventory.AnvilMenu.class, net.minecraft.world.inventory.CraftingMenu.class};
        // Which items are dyes and so on comes with a world. Here every item is everything, so that something fits wherever anything can.
        List<Object> tags = new ArrayList<>(); for (Field f : net.minecraft.tags.ItemTags.class.getDeclaredFields()) if (f.get(null) instanceof net.minecraft.tags.TagKey<?> tag) tags.add(tag);
        Method bind = net.minecraft.core.Holder.Reference.class.getDeclaredMethod("bindTags", Collection.class); bind.setAccessible(true);
        for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) bind.invoke(net.minecraft.core.registries.BuiltInRegistries.ITEM.wrapAsHolder(item), tags);
        // A loom looks up its patterns in the world of whoever opens it.
        Object world = U.allocateInstance(net.minecraft.server.level.ServerLevel.class), someone = U.allocateInstance(net.minecraft.server.level.ServerPlayer.class);
        set(world, field(world, "registryAccess"), new net.minecraft.core.RegistryAccess.ImmutableRegistryAccess(List.of(new net.minecraft.core.MappedRegistry<>(net.minecraft.core.registries.Registries.BANNER_PATTERN, com.mojang.serialization.Lifecycle.stable())))); set(someone, field(someone, "level"), world);
        for (Class<?> kind : kinds) {
            var inventory = (net.minecraft.world.entity.player.Inventory) U.allocateInstance(net.minecraft.world.entity.player.Inventory.class); set(inventory, field(inventory, "player"), someone);
            var menu = (net.minecraft.world.inventory.AbstractContainerMenu) kind.getConstructor(int.class, net.minecraft.world.entity.player.Inventory.class).newInstance(1, inventory);
            for (var slot : menu.slots) {
                if (slot.container == inventory) continue;
                net.minecraft.world.item.ItemStack fits = null;
                for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) if (item != net.minecraft.world.item.Items.AIR && slot.mayPlace(new net.minecraft.world.item.ItemStack(item))) { fits = new net.minecraft.world.item.ItemStack(item); break; }
                var in = fits == null ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK) : fits;
                // Straight into the list, or the screen would start working with it.
                for (Field f : fields(slot.container.getClass())) if (get(slot.container, f) instanceof List<?> list && !list.isEmpty()) ((List<Object>) list).set(Math.min(slot.getContainerSlot(), list.size() - 1), in);
                if (!slot.hasItem()) throw new IllegalStateException("nothing in " + kind.getSimpleName() + " " + slot.index);
                boolean says = (boolean) only.invoke(null, menu, slot, where); checks++; if (fits == null) made++; else theirs++;
                if (says != (fits != null)) { wrong++; System.out.println("WRONG " + kind.getSimpleName() + " slot " + slot.index + (says ? " is what they'd get, but they'd get it for free" : " would be lost")); }
            }
        }
        if (theirs < 15 || made < 5) { wrong++; System.out.println("WRONG only " + theirs + " and " + made + " slots"); }
    }
    /** Messages your game hadn't read at a save come again after every rewind, and the item in one is the one you then use up. */
    static void messages() throws Exception {
        var all = net.minecraft.core.registries.BuiltInRegistries.ITEM.stream().filter(i -> i != net.minecraft.world.item.Items.AIR).limit(300).toList();
        for (int round = 0; round < 300; round++) {
            List<net.minecraft.world.item.ItemStack> stacks = new ArrayList<>(); List<net.minecraft.network.protocol.Packet<? super net.minecraft.network.protocol.game.ClientGamePacketListener>> packets = new ArrayList<>();
            java.util.function.Supplier<net.minecraft.world.item.ItemStack> next = () -> { net.minecraft.world.item.ItemStack s = new net.minecraft.world.item.ItemStack(all.get(r.nextInt(all.size())), 1 + r.nextInt(64)); stacks.add(s); return s; };
            for (int i = 1 + r.nextInt(4); i > 0; i--) packets.add(switch (r.nextInt(6)) {
                case 0 -> { var p = new net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket(0, 1, 36, next.get()); stacks.removeLast(); stacks.add(p.getItem()); yield p; }
                case 1 -> new net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket(0, 1, List.of(next.get(), next.get()), next.get());
                case 2 -> new net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket(next.get());
                case 3 -> new net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket(3, next.get());
                case 4 -> new net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket(7, List.of(com.mojang.datafixers.util.Pair.of(net.minecraft.world.entity.EquipmentSlot.HEAD, next.get())));
                default -> new net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket(7, List.of(new net.minecraft.network.syncher.SynchedEntityData.DataValue<>(8, net.minecraft.network.syncher.EntityDataSerializers.ITEM_STACK, next.get())));
            });
            if (r.nextBoolean()) { var one = new net.minecraft.network.protocol.game.ClientboundBundlePacket(List.copyOf(packets)); packets.clear(); packets.add(one); }
            List<com.studiobing.retake.Save.Pending> waiting = new ArrayList<>(); for (var p : packets) waiting.add(new com.studiobing.retake.Save.Pending(null, p));
            int[] counts = stacks.stream().mapToInt(net.minecraft.world.item.ItemStack::getCount).toArray();
            Object[] carried = com.studiobing.retake.state.Carried.in(waiting); Copier.Node copy = new Copier.Capture().root(carried);
            for (int take = 0; take < 3; take++) {
                for (net.minecraft.world.item.ItemStack s : stacks) if (r.nextInt(4) > 0) s.shrink(1 + r.nextInt(3));
                new Copier.Restore().root(copy);
                for (int i = 0; i < counts.length; i++) { checks++; if (stacks.get(i).getCount() != counts[i]) { wrong++; System.out.println("WRONG message " + stacks.get(i) + " instead of " + counts[i]); } }
            }
        }
    }
    static class Offer extends net.minecraft.client.gui.components.AbstractWidget {
        Offer() { super(0, 0, 80, 20, net.minecraft.network.chat.Component.literal("offer")); }
        // One of the two, depending on the version.
        public void extractWidgetRenderState(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, float t) { }
        public void extractWidgetRenderState(net.minecraft.client.gui.GuiGraphicsExtractor g) { }
        @Override public void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput n) { }
    }
    /** A list that scrolls moves its buttons. After a rewind they're where they were, and the next turn of the wheel moves them on from there. */
    static void lists() throws Exception {
        Class<?> parts = Class.forName("com.studiobing.retake.state.ScreenParts"); Constructor<?> make = parts.getDeclaredConstructor(); Method add = parts.getDeclaredMethod("add", Object.class), first = parts.getDeclaredMethod("scrollBack"), back = parts.getDeclaredMethod("putBack");
        make.setAccessible(true); add.setAccessible(true); first.setAccessible(true); back.setAccessible(true);
        for (int round = 0; round < 500; round++) {
            var column = net.minecraft.client.gui.layouts.LinearLayout.vertical(); List<Offer> offers = new ArrayList<>(); for (int i = 8 + r.nextInt(20); i > 0; i--) offers.add(column.addChild(new Offer()));
            var area = new net.minecraft.client.gui.components.ScrollableLayout(null, column, 140); area.setPosition(5, r.nextInt(50)); area.arrangeElements();
            var box = (net.minecraft.client.gui.components.AbstractScrollArea) read(area, "container"); List<Object> on = (List<Object>) read(box, "children"), were = List.copyOf(on);
            box.setScrollAmount(r.nextInt(100)); double at = box.scrollAmount(); int[] y = offers.stream().mapToInt(Offer::getY).toArray();
            Object all = make.newInstance(); add.invoke(all, box); Copier.Capture cap = new Copier.Capture(); List<Copier.Node> nodes = new ArrayList<>(); for (Object part : (Set<?>) read(all, "all")) nodes.add(cap.shallow(part));
            for (int take = 0; take < 3; take++) {
                box.setScrollAmount(r.nextInt(150)); if (r.nextInt(3) == 0) on.clear();
                first.invoke(all); Copier.Restore res = new Copier.Restore(); for (Copier.Node n : nodes) res.root(n); back.invoke(all); checks += 2;
                if (box.scrollAmount() != at || !on.equals(were) || !Arrays.equals(y, offers.stream().mapToInt(Offer::getY).toArray())) { wrong++; System.out.println("WRONG list at " + box.scrollAmount() + " instead of " + at + ", first one at " + offers.getFirst().getY() + " instead of " + y[0]); }
                box.setScrollAmount(0); if (offers.getFirst().getY() != box.getY()) { wrong++; System.out.println("WRONG list's top at " + offers.getFirst().getY() + " instead of " + box.getY()); }
            }
        }
    }
    static class Row extends net.minecraft.client.gui.components.AbstractSelectionList.Entry<Row> {
        // One of the two, depending on the version.
        public void extractContent(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, boolean on, float t) { }
        public void extractContent(net.minecraft.client.gui.GuiGraphicsExtractor g, boolean on) { }
    }
    static class Rows extends net.minecraft.client.gui.components.AbstractSelectionList<Row> {
        Rows(int y) { super(null, 200, 100, y, 18); for (int i = 8 + r.nextInt(20); i > 0; i--) addEntry(new Row()); }
        @Override public void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput n) { }
    }
    /** The same for a list with rows, like the one with your statistics. */
    static void rows() throws Exception {
        Class<?> parts = Class.forName("com.studiobing.retake.state.ScreenParts"); Constructor<?> make = parts.getDeclaredConstructor(); Method add = parts.getDeclaredMethod("add", Object.class), back = parts.getDeclaredMethod("putBack"); make.setAccessible(true); add.setAccessible(true); back.setAccessible(true);
        for (int round = 0; round < 500; round++) {
            // One of the game's own, because the mod keeps away from what others put on a screen.
            Rows mine = new Rows(r.nextInt(50)); var box = (net.minecraft.client.gui.components.AbstractSelectionList<Row>) U.allocateInstance(net.minecraft.client.gui.components.OptionsList.class);
            for (Field f : fields(net.minecraft.client.gui.components.AbstractSelectionList.class)) if (f.getType().isPrimitive()) { long o = U.objectFieldOffset(f); if (f.getType() == int.class) U.putInt(box, o, U.getInt(mine, o)); else if (f.getType() == float.class) U.putFloat(box, o, U.getFloat(mine, o)); else if (f.getType() == boolean.class) U.putBoolean(box, o, U.getBoolean(mine, o)); } else set(box, f, get(mine, f));
            box.setScrollAmount(r.nextInt(120)); List<Row> were = List.copyOf(box.children()); double at = box.scrollAmount(); int[] y = were.stream().mapToInt(Row::getY).toArray();
            Object all = make.newInstance(); add.invoke(all, box); Copier.Node copy = new Copier.Capture().shallow(box);
            for (int take = 0; take < 3; take++) {
                box.setScrollAmount(r.nextInt(150)); if (r.nextInt(3) == 0) ((List<?>) read(box, "children")).clear();
                new Copier.Restore().root(copy); back.invoke(all); checks++;
                if (box.scrollAmount() != at || !box.children().equals(were) || !Arrays.equals(y, were.stream().mapToInt(Row::getY).toArray())) { wrong++; System.out.println("WRONG rows at " + box.scrollAmount() + " instead of " + at + ", first one at " + were.getFirst().getY() + " instead of " + y[0]); }
            }
        }
    }
    /** Every crossbow there is shares what was heard of it being loaded. */
    static void crossbows() throws Exception {
        Class<?> access = Class.forName("com.studiobing.retake.state.WorldAccess"); Method now = access.getDeclaredMethod("crossbows"), back = access.getDeclaredMethod("setCrossbows", boolean[].class); now.setAccessible(true); back.setAccessible(true);
        Object bow = net.minecraft.world.item.Items.CROSSBOW; long[] heard = {U.objectFieldOffset(field(bow, "startSoundPlayed")), U.objectFieldOffset(field(bow, "midLoadSoundPlayed"))};
        for (int i = 0; i < 16; i++) {
            for (int k = 0; k < 2; k++) U.putBoolean(bow, heard[k], (i >> k & 1) == 1); Object was = now.invoke(null);
            for (int k = 0; k < 2; k++) U.putBoolean(bow, heard[k], (i >> k + 2 & 1) == 1); back.invoke(null, was);
            for (int k = 0; k < 2; k++) { checks++; if (U.getBoolean(bow, heard[k]) != ((i >> k & 1) == 1)) { wrong++; System.out.println("WRONG crossbow " + i); } U.putBoolean(bow, heard[k], false); }
        }
    }
    /** The dragon's head, wings and tail go back with it, and the name of the song goes on sliding from where it was. */
    static void odds() throws Exception {
        var dragon = (net.minecraft.world.entity.boss.enderdragon.EnderDragon) U.allocateInstance(net.minecraft.world.entity.boss.enderdragon.EnderDragon.class); var pieces = new net.minecraft.world.entity.boss.enderdragon.EnderDragonPart[8];
        for (int i = 0; i < pieces.length; i++) { pieces[i] = (net.minecraft.world.entity.boss.enderdragon.EnderDragonPart) U.allocateInstance(net.minecraft.world.entity.boss.enderdragon.EnderDragonPart.class); set(pieces[i], field(pieces[i], "parentMob"), dragon); set(pieces[i], field(pieces[i], "position"), new net.minecraft.world.phys.Vec3(i, 80, 0)); }
        set(dragon, field(dragon, "head"), pieces[0]); for (Field f : fields(dragon.getClass())) if (f.getType() == pieces.getClass()) set(dragon, f, pieces);
        Copier.Node copy = new Copier.Capture().root(dragon); for (var piece : pieces) set(piece, field(piece, "position"), new net.minecraft.world.phys.Vec3(50, 90, 9)); new Copier.Restore().root(copy);
        for (int i = 0; i < pieces.length; i++) { checks++; var is = (net.minecraft.world.phys.Vec3) get(pieces[i], field(pieces[i], "position")); if (is.x != i || get(pieces[i], field(pieces[i], "parentMob")) != dragon) { wrong++; System.out.println("WRONG dragon's part " + i + " at " + is); } }
        var toasts = (net.minecraft.client.gui.components.toasts.ToastManager) U.allocateInstance(net.minecraft.client.gui.components.toasts.ToastManager.class); Object song = U.allocateInstance(Class.forName("net.minecraft.client.gui.components.toasts.ToastManager$ToastInstance"));
        set(toasts, field(toasts, "visibleToasts"), new ArrayList<>()); set(toasts, field(toasts, "nowPlayingToast"), song); String[] times = {"animationStartTime", "becameFullyVisibleAt"}; U.putLong(song, U.objectFieldOffset(field(song, times[0])), 500); U.putLong(song, U.objectFieldOffset(field(song, times[1])), -1);
        com.studiobing.retake.state.Access.shiftToasts(toasts, 7000); checks++;
        if (U.getLong(song, U.objectFieldOffset(field(song, times[0]))) != 7500 || U.getLong(song, U.objectFieldOffset(field(song, times[1]))) != -1) { wrong++; System.out.println("WRONG song's name"); }
    }
    static class Chatting { net.minecraft.network.chat.SignedMessageChain.Encoder signs; net.minecraft.network.chat.SignedMessageChain.Decoder reads; }
    /** Messages are signed and numbered. If the player's game and the server don't go back to the same number, nobody believes the next one. */
    static void chat() throws Exception {
        var maker = java.security.KeyPairGenerator.getInstance("RSA"); maker.initialize(2048); var keys = maker.generateKeyPair();
        var known = new net.minecraft.world.entity.player.ProfilePublicKey(new net.minecraft.world.entity.player.ProfilePublicKey.Data(java.time.Instant.now().plusSeconds(9999), keys.getPublic(), new byte[0]));
        for (int round = 0; round < 40; round++) {
            UUID who = UUID.randomUUID(), session = UUID.randomUUID(); Chatting game = new Chatting(), server = new Chatting();
            game.signs = new net.minecraft.network.chat.SignedMessageChain(who, session).encoder(net.minecraft.util.Signer.from(keys.getPrivate(), "SHA256withRSA")); server.reads = new net.minecraft.network.chat.SignedMessageChain(who, session).decoder(known);
            for (int i = r.nextInt(3); i > 0; i--) say(game, server);
            Copier.Node a = new Copier.Capture().root(game), b = new Copier.Capture().root(server);
            for (int i = r.nextInt(4); i > 0; i--) say(game, server);
            new Copier.Restore().root(b); new Copier.Restore().root(a);
            for (int i = 0; i < 2; i++) say(game, server);
        }
    }
    static void say(Chatting game, Chatting server) {
        var body = new net.minecraft.network.chat.SignedMessageBody("hi", java.time.Instant.now(), 1, net.minecraft.network.chat.LastSeenMessages.EMPTY); checks++;
        try { if (!server.reads.unpack(game.signs.pack(body), body).hasSignature()) throw new IllegalStateException("not signed"); } catch (Exception e) { wrong++; System.out.println("WRONG chat " + e); }
    }
    static Object entity(net.minecraft.world.level.block.Block kind) { return ((net.minecraft.world.level.block.EntityBlock) kind).newBlockEntity(net.minecraft.core.BlockPos.ZERO, kind.defaultBlockState()); }
    static Object says(Object part, String what) throws Exception { Method m = part.getClass().getDeclaredMethod(what); m.setAccessible(true); return m.invoke(part); }

    public static void run() throws Exception {
        // What items are like is only known once a world's data is there, and some screens ask right away.
        net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(net.minecraft.data.registries.VanillaRegistries.createWorldLookup()).forEach(x -> x.apply());
        Class<?> parts = Class.forName("com.studiobing.retake.state.ScreenParts");
        Method of = parts.getDeclaredMethod("of", Screen.class), back = parts.getDeclaredMethod("putBack"); of.setAccessible(true); back.setAccessible(true);
        Class<?>[] kinds = {ChatScreen.class, CommandBlockEditScreen.class, AdvancementsScreen.class, BookEditScreen.class, SignEditScreen.class, HangingSignEditScreen.class, AnvilScreen.class, CraftingScreen.class, InventoryScreen.class, FurnaceScreen.class, SmithingScreen.class};
        Set<String> missed = new TreeSet<>(); int screens = 0;
        for (int round = 0; round < 60; round++) for (Class<?> kind : kinds) {
            Screen s = (Screen) make(kind, 4); screens++;
            if (s instanceof SmithingScreen) smithing(s);
            for (String list : new String[]{"renderables", "children", "narratables"}) {
                List<Object> l = new ArrayList<>();
                l.add(make(net.minecraft.client.gui.components.EditBox.class, 3)); l.add(make(net.minecraft.client.gui.components.MultiLineEditBox.class, 3)); l.add(make(net.minecraft.client.gui.components.Button.Plain.class, 3));
                l.add(make(net.minecraft.client.gui.screens.recipebook.CraftingRecipeBookComponent.class, 4)); l.add(make(net.minecraft.client.gui.screens.recipebook.FurnaceRecipeBookComponent.class, 4));
                // Whatever a screen has a name for is on it, too.
                for (Field f : fields(kind)) if (get(s, f) instanceof net.minecraft.client.gui.components.events.GuiEventListener own && !f.getName().equals("focused")) l.add(own);
                for (Field f : fields(kind)) if (f.getName().equals(list)) set(s, f, l);
            }
            Map<Object, Object> before = new IdentityHashMap<>(), after = new IdentityHashMap<>(); Map<Object, String> paths = new IdentityHashMap<>();
            walk(s, before, kind.getSimpleName(), paths);
            Copier.Capture cap = new Copier.Capture(); List<Copier.Node> nodes = new ArrayList<>(); nodes.add(cap.shallow(s)); Object p = of.invoke(null, s);
            for (Object part : (Set<?>) read(p, "all")) nodes.add(cap.shallow(part));
            for (Object o : before.keySet()) scramble(o);
            Copier.Restore res = new Copier.Restore(); for (Copier.Node n : nodes) res.root(n); back.invoke(p);
            walk(s, after, kind.getSimpleName(), new IdentityHashMap<>());
            for (var e : before.entrySet()) {
                checks++;
                if (e.getValue().equals(after.get(e.getKey()))) continue;
                wrong++; Map<?, ?> was = (Map<?, ?>) e.getValue(), now = (Map<?, ?>) after.get(e.getKey());
                String what = paths.get(e.getKey()).replaceFirst("^[A-Za-z]+", "screen");
                if (now == null) missed.add(what + " isn't there anymore"); else for (Object k : was.keySet()) if (!Objects.equals(was.get(k), now.get(k))) missed.add(what + (k instanceof Field f ? "." + f.getName() : " (list)"));
            }
        }
        blocks(); loose(); lines(); toggles(); shuffles(); slots(); chat(); messages(); lists(); rows(); crossbows(); odds();
        missed.stream().limit(40).forEach(m -> System.out.println("WRONG " + m));
        // How you stood is written down with the save, even if another mod made a number of it that can't be.
        Class<?> stance = Class.forName("com.studiobing.retake.state.Stance"); Constructor<?> make = stance.getDeclaredConstructor(); make.setAccessible(true); Method written = stance.getDeclaredMethod("written"); written.setAccessible(true);
        for (int i = 0; i < 2000; i++) {
            Object st = make.newInstance(); int odd = 0;
            for (Field f : fields(stance)) if (f.getType().isPrimitive()) { number(st, f); if (f.getType() == float.class && r.nextInt(8) == 0) { U.putFloat(st, U.objectFieldOffset(f), Float.NaN); odd++; } else if (f.getType() == double.class && r.nextInt(8) == 0) { U.putDouble(st, U.objectFieldOffset(f), Double.POSITIVE_INFINITY); odd++; } }
            String json = new com.google.gson.Gson().toJson(written.invoke(st)); checks++;
            if (!json.equals(new com.google.gson.Gson().toJson(new com.google.gson.Gson().fromJson(json, stance)))) { wrong++; System.out.println("WRONG stance " + json); }
        }
        System.out.println("DRYSCREEN " + wrong + " wrong of " + checks + " things on " + screens + " screens");
    }
}
