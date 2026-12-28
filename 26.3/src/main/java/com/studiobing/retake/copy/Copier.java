package com.studiobing.retake.copy;

import com.studiobing.retake.Retake;
import org.jspecify.annotations.Nullable;
import sun.misc.Unsafe;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Copies every value a live object holds, and later writes those values back into the same object.
 *
 * <p>Why copy fields instead of saving with the game's own save code: most of what makes a rewind look seamless is never
 * saved by the game at all (a mob's path, an animation timer, the item name fading out, a particle's age). Walking the
 * fields catches all of it without a hand-made list, so nothing small gets forgotten. {@link Rules} decides which
 * objects are "owned" (copied deeply) and which are shared game structures that are only remembered by reference.
 *
 * <p>Restoring keeps object identity: a mob's goal list is refilled, not replaced, so everything else that points at it
 * stays connected. If the object itself had to be made anew, like the list of who can see a mob, fields declared
 * {@code final} are restored into what they hold now.
 */
public final class Copier {
    static final Unsafe U;

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- captured data

    /** One captured object. Subtypes hold that object's values. */
    public abstract static sealed class Node permits Obj, Coll, MapN, Arr, Atom, Thru {
        public final Object target;
        /** Which copy {@link Thrift} kept for this one: itself, or the same one from an earlier save. */
        @Nullable Node kept;

        Node(Object target) {
            this.target = target;
        }
    }

    public static final class Obj extends Node {
        final Layout layout;
        long[] prims;
        Object[] refs;

        Obj(Object target, Layout layout) {
            super(target);
            this.layout = layout;
            this.prims = new long[layout.prims.length];
            this.refs = new Object[layout.refs.length];
        }
    }

    public static final class Coll extends Node {
        Object[] elems;

        Coll(Object target) {
            super(target);
        }
    }

    public static final class MapN extends Node {
        Object[] keys;
        Object[] vals;

        MapN(Object target) {
            super(target);
        }
    }

    public static final class Arr extends Node {
        Object data;

        Arr(Object target) {
            super(target);
        }
    }

    public static final class Atom extends Node {
        long prim;
        Object ref;

        Atom(Object target) {
            super(target);
        }
    }

    /** Something that can't change itself, with copies of the things inside it that can. */
    public static final class Thru extends Node {
        final Node[] inside;

        Thru(Object target, Node[] inside) {
            super(target);
            this.inside = inside;
        }
    }

    // ---------------------------------------------------------------- class layouts

    static final class FieldInfo {
        final Field field;
        final long offset;
        final char kind; // Z B C S I J F D for primitives, L for references
        final boolean isFinal;
        final boolean keepCurrent;

        FieldInfo(Field field, char kind, boolean keepCurrent) {
            this.field = field;
            this.offset = U.objectFieldOffset(field);
            this.kind = kind;
            this.isFinal = Modifier.isFinal(field.getModifiers());
            this.keepCurrent = keepCurrent;
        }
    }

    static final class Layout {
        final FieldInfo[] prims;
        final FieldInfo[] refs;

        Layout(FieldInfo[] prims, FieldInfo[] refs) {
            this.prims = prims;
            this.refs = refs;
        }
    }

    private static final ClassValue<Layout> LAYOUTS = new ClassValue<>() {
        @Override
        protected Layout computeValue(Class<?> type) {
            List<FieldInfo> prims = new ArrayList<>();
            List<FieldInfo> refs = new ArrayList<>();
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                Field[] fields = Rules.fields(c);
                if (fields == null) {
                    Retake.LOG.warn("{} works with a mod that isn't there, so it can't be saved", c.getName());
                    continue;
                }
                for (Field f : fields) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    if (Rules.skipField(f)) continue;
                    Class<?> t = f.getType();
                    if (t.isPrimitive()) prims.add(new FieldInfo(f, kindOf(t), false));
                    else refs.add(new FieldInfo(f, 'L', Rules.keepCurrent(f)));
                }
            }
            return new Layout(prims.toArray(FieldInfo[]::new), refs.toArray(FieldInfo[]::new));
        }
    };

    static Layout layout(Class<?> type) {
        return LAYOUTS.get(type);
    }

    private static char kindOf(Class<?> t) {
        if (t == boolean.class) return 'Z';
        if (t == byte.class) return 'B';
        if (t == char.class) return 'C';
        if (t == short.class) return 'S';
        if (t == int.class) return 'I';
        if (t == long.class) return 'J';
        if (t == float.class) return 'F';
        return 'D';
    }

    static long readPrim(Object o, FieldInfo f) {
        return switch (f.kind) {
            case 'Z' -> U.getBoolean(o, f.offset) ? 1 : 0;
            case 'B' -> U.getByte(o, f.offset);
            case 'C' -> U.getChar(o, f.offset);
            case 'S' -> U.getShort(o, f.offset);
            case 'I' -> U.getInt(o, f.offset);
            case 'J' -> U.getLong(o, f.offset);
            case 'F' -> Float.floatToRawIntBits(U.getFloat(o, f.offset));
            default -> Double.doubleToRawLongBits(U.getDouble(o, f.offset));
        };
    }

    static void writePrim(Object o, FieldInfo f, long v) {
        switch (f.kind) {
            case 'Z' -> U.putBoolean(o, f.offset, v != 0);
            case 'B' -> U.putByte(o, f.offset, (byte) v);
            case 'C' -> U.putChar(o, f.offset, (char) v);
            case 'S' -> U.putShort(o, f.offset, (short) v);
            case 'I' -> U.putInt(o, f.offset, (int) v);
            case 'J' -> U.putLong(o, f.offset, v);
            case 'F' -> U.putFloat(o, f.offset, Float.intBitsToFloat((int) v));
            default -> U.putDouble(o, f.offset, Double.longBitsToDouble(v));
        }
    }

    /** Every number in {@code o} that {@code as}, its class or one above it, knows about. For the notes of a save. */
    public static long[] numbers(Object o, Class<?> as) {
        FieldInfo[] fields = layout(as).prims;
        long[] out = new long[fields.length];
        for (int i = 0; i < out.length; i++) out[i] = readPrim(o, fields[i]);
        return out;
    }

    /** The first thing of this type that {@code o} points at, other than {@code but}. */
    public static <T> @Nullable T firstOf(Object o, Class<T> type, @Nullable Object but) {
        for (FieldInfo f : layout(o.getClass()).refs) {
            Object v = U.getObject(o, f.offset);
            if (v != but && type.isInstance(v)) return type.cast(v);
        }
        return null;
    }

    /** Puts them back into another object. Returns false if they came from a version that had other ones. */
    public static boolean setNumbers(Object o, Class<?> as, long[] numbers) {
        FieldInfo[] fields = layout(as).prims;
        if (numbers == null || fields.length != numbers.length) return false;
        for (int i = 0; i < numbers.length; i++) writePrim(o, fields[i], numbers[i]);
        return true;
    }

    /** How many things a copy is made of, and which other mods they came from. */
    public static String count(Collection<Node> roots) {
        Set<Node> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        java.util.ArrayDeque<Object> next = new java.util.ArrayDeque<>(roots);
        Map<String, Integer> mods = new java.util.TreeMap<>();
        while (!next.isEmpty()) {
            if (!(next.poll() instanceof Node node) || !seen.add(node)) continue;
            String[] name = node.target.getClass().getName().split("\\.");
            String from = name.length < 3 ? "" : name[0] + "." + name[1];
            if (!from.isEmpty() && !name[0].startsWith("java") && !from.equals("net.minecraft") && !from.equals("it.unimi") && !from.equals("com.google")
                    && !from.equals("com.mojang")) mods.merge(from, 1, Integer::sum);
            Object[][] inside = switch (node) {
                case Obj o -> new Object[][]{o.refs};
                case Coll l -> new Object[][]{l.elems};
                case MapN m -> new Object[][]{m.keys, m.vals};
                case Arr a -> new Object[][]{a.data instanceof Object[] all ? all : null};
                case Atom a -> new Object[][]{{a.ref}};
                case Thru t -> new Object[][]{t.inside};
            };
            for (Object[] all : inside) if (all != null) for (Object o : all) if (o instanceof Node) next.add(o);
        }
        return seen.size() + " things" + (mods.isEmpty() ? "" : ", of other mods " + mods);
    }

    // ---------------------------------------------------------------- capture

    /** Stored in place of a field the capture was told to leave alone; restoring leaves that field as it is. */
    static final Object KEEP = new Object();

    /** One capture pass. Objects seen twice share one node, so aliasing and cycles survive the round trip. */
    public static final class Capture {
        private final IdentityHashMap<Object, Node> seen;
        private final Set<Object> skip = Collections.newSetFromMap(new IdentityHashMap<>());
        private int nodes, level;

        public Capture() {
            this(32);
        }

        /** With room for {@code expected} objects from the start: growing the table over and over is slow. */
        public Capture(int expected) {
            seen = new IdentityHashMap<>(expected);
        }

        /** Copies {@code root} deeply even when the rules would normally only remember it by reference. */
        public Node root(Object root) {
            Node existing = seen.get(root);
            if (existing != null) return existing;
            return build(root);
        }

        /** Like {@link #root(Object)}, but fields holding any of {@code skips} are left alone on restore. */
        public Node root(Object root, Set<Object> skips) {
            skip.addAll(skips);
            try {
                return root(root);
            } finally {
                skip.removeAll(skips);
            }
        }

        /**
         * Copies only {@code root}'s own fields: numbers as values, references as references (or left alone if they
         * point at shared structures). Used for renderer objects whose children belong to the graphics card.
         * Fields holding one of {@code deep} are copied deeply instead.
         */
        public Node shallow(Object root, Object... deep) {
            Node existing = seen.get(root);
            if (existing != null) return existing;
            Set<Object> deepSet = Collections.newSetFromMap(new IdentityHashMap<>());
            Collections.addAll(deepSet, deep);
            nodes++;
            Layout l = layout(root.getClass());
            Obj n = new Obj(root, l);
            seen.put(root, n);
            for (int i = 0; i < l.prims.length; i++) n.prims[i] = readPrim(root, l.prims[i]);
            for (int i = 0; i < l.refs.length; i++) {
                Object v = U.getObject(root, l.refs[i].offset);
                if (v == null) n.refs[i] = null;
                else if (deepSet.contains(v)) n.refs[i] = root(v);
                else if (l.refs[i].isFinal) n.refs[i] = KEEP;
                else n.refs[i] = switch (Rules.kind(v)) {
                    case BOUNDARY, LIVE -> KEEP;
                    default -> v;
                };
            }
            return n;
        }

        public int nodeCount() {
            return nodes;
        }

        Object value(Object v) {
            if (v == null) return null;
            Rules.Kind kind = Rules.kind(v);
            // Something shared, like the mob a goal belongs to, is always put back on its own. Only pointing at it is
            // what lets Thrift see that the goal is still the same when the mob isn't.
            if (kind == Rules.Kind.BOUNDARY) return v;
            if (kind == Rules.Kind.LIVE) return KEEP;
            Node existing = seen.get(v);
            if (existing != null) return existing;
            return switch (kind) {
                case OWNED -> build(v);
                case THROUGH -> through(v);
                default -> v;
            };
        }

        /** For lists and the like, which are filled again as a whole, so they can't leave a place as it is. */
        private Object listed(Object v) {
            Object copy = value(v);
            return copy == KEEP ? v : copy;
        }

        /** The thing itself if nothing inside it can change, which is most of them. */
        private Object through(Object v) {
            if (v instanceof Optional<?> o) {
                if (!(value(o.get()) instanceof Node in)) return v;
                Thru t = new Thru(v, new Node[]{in});
                seen.put(v, t);
                return t;
            }
            Node[] inside = null;
            int n = 0;
            Field[] fields = Rules.lambdaFields(v.getClass());
            for (int i = 0; i < fields.length; i++) {
                Object in;
                try {
                    // The fast way in doesn't work on these classes.
                    in = fields[i].get(v);
                } catch (IllegalAccessException e) {
                    continue;
                }
                if (in == null || !Rules.insideLambda(in) || !(value(in) instanceof Node child)) continue;
                if (inside == null) inside = new Node[fields.length];
                inside[n++] = child;
            }
            if (n == 0) return v;
            Thru t = new Thru(v, n == inside.length ? inside : java.util.Arrays.copyOf(inside, n));
            seen.put(v, t);
            return t;
        }

        /** Another thread may be changing it at this very moment. Then it's looked at once more. */
        private static Object[] all(Collection<?> from) {
            for (int tries = 0; tries < 100; tries++) {
                try {
                    return from.toArray();
                } catch (RuntimeException e) {
                    Thread.onSpinWait();
                }
            }
            return new Object[0];
        }

        private Node build(Object o) {
            level++;
            try {
                return level == Deep.FAR ? Deep.go(o, () -> copy(o)) : copy(o);
            } finally {
                level--;
            }
        }

        private Node copy(Object o) {
            nodes++;
            Class<?> c = o.getClass();
            if (c.isArray()) {
                Arr a = new Arr(o);
                seen.put(o, a);
                if (c.getComponentType().isPrimitive()) {
                    int n = Array.getLength(o);
                    Object copy = Array.newInstance(c.getComponentType(), n);
                    System.arraycopy(o, 0, copy, 0, n);
                    a.data = copy;
                } else {
                    Object[] src = (Object[]) o;
                    Object[] out = new Object[src.length];
                    for (int i = 0; i < src.length; i++) out[i] = listed(src[i]);
                    a.data = out;
                }
                return a;
            }
            if (o instanceof AtomicLong al) return atom(o, al.get(), null);
            if (o instanceof AtomicInteger ai) return atom(o, ai.get(), null);
            if (o instanceof AtomicBoolean ab) return atom(o, ab.get() ? 1 : 0, null);
            if (o instanceof AtomicReference<?> ar) {
                Atom a = new Atom(o);
                seen.put(o, a);
                a.ref = listed(ar.get());
                return a;
            }
            if (o instanceof Map<?, ?> m && Rules.isPlainContainer(c)) {
                MapN n = new MapN(o);
                seen.put(o, n);
                Object[] entries = all(m.entrySet());
                n.keys = new Object[entries.length];
                n.vals = new Object[entries.length];
                for (int i = 0; i < entries.length; i++) {
                    Map.Entry<?, ?> e = (Map.Entry<?, ?>) entries[i];
                    n.keys[i] = listed(e.getKey());
                    n.vals[i] = listed(e.getValue());
                }
                return n;
            }
            if (o instanceof Collection<?> col && Rules.isPlainContainer(c)) {
                Coll n = new Coll(o);
                seen.put(o, n);
                Object[] src = all(col);
                Object[] out = new Object[src.length];
                for (int i = 0; i < src.length; i++) out[i] = listed(src[i]);
                n.elems = out;
                return n;
            }
            Layout l = layout(c);
            Obj n = new Obj(o, l);
            seen.put(o, n);
            for (int i = 0; i < l.prims.length; i++) n.prims[i] = readPrim(o, l.prims[i]);
            for (int i = 0; i < l.refs.length; i++) {
                Object v = U.getObject(o, l.refs[i].offset);
                n.refs[i] = v != null && !skip.isEmpty() && skip.contains(v) ? KEEP : value(v);
            }
            return n;
        }

        private Atom atom(Object o, long prim, Object ref) {
            Atom a = new Atom(o);
            a.prim = prim;
            a.ref = ref;
            seen.put(o, a);
            return a;
        }
    }

    // ---------------------------------------------------------------- sharing

    /**
     * Two saves made right after each other are nearly the same. This goes through a new copy and swaps every part that
     * hasn't changed for the one from the save before, so a whole row of saves takes little more room than one. More
     * than the room it's about the stutters: Java stops the game to move around whatever is new in memory.
     *
     * <p>Nothing in the game is looked at here, only copies. So this can be done by any thread, as long as it's always
     * the same one and nobody puts a copy back meanwhile.
     */
    public static final class Thrift {
        /** Stands in for something that's being looked at right now, further up. */
        private static final Node BUSY = new Atom(null);
        private static final Map<Object, Node> EMPTY = Map.of();
        /** Every so often the list starts over, to forget things that are gone from the game. */
        private static final int START_OVER = 20;
        /**
         * The newest copy of everything. The same list all the time, because it's as long as the game has things, and a new
         * one for every save would keep Java's clean-up busier than the copies themselves.
         */
        private Map<Object, Node> now = new IdentityHashMap<>(), before = EMPTY;
        private int times;

        public void next(Collection<? extends Node> copies) {
            if (++times % START_OVER == 0) {
                before = now;
                now = new IdentityHashMap<>(Math.max(32, before.size()));
            }
            for (Node n : copies) {
                // The save itself holds on to this one, so it can only take over what's in it.
                if (keep(n) instanceof Obj same && same != n) {
                    ((Obj) n).prims = same.prims;
                    ((Obj) n).refs = same.refs;
                }
            }
            before = EMPTY;
        }

        /** The copy to go on with, or null if that isn't known yet because this is a part of itself. */
        private @Nullable Node keep(Node n) {
            if (n.kept != null) return n.kept == BUSY ? null : n.kept;
            n.kept = BUSY;
            Node old = now.get(n.target);
            if (old == null) old = before.get(n.target);
            if (old != null && old.getClass() != n.getClass()) old = null;
            boolean same = switch (n) {
                case Obj o -> {
                    Obj p = (Obj) old;
                    boolean refs = same(o.refs, p == null ? null : p.refs);
                    yield refs && p.layout == o.layout && java.util.Arrays.equals(o.prims, p.prims);
                }
                case Coll c -> same(c.elems, old == null ? null : ((Coll) old).elems);
                case MapN m -> {
                    MapN p = (MapN) old;
                    boolean keys = same(m.keys, p == null ? null : p.keys);
                    yield same(m.vals, p == null ? null : p.vals) && keys;
                }
                case Arr a -> {
                    Object p = old == null ? null : ((Arr) old).data;
                    yield a.data instanceof Object[] all ? same(all, p instanceof Object[] them ? them : null)
                            : p != null && Objects.deepEquals(a.data, p);
                }
                case Atom a -> {
                    Object[] ref = {a.ref};
                    boolean refs = same(ref, old == null ? null : new Object[]{((Atom) old).ref});
                    a.ref = ref[0];
                    yield refs && a.prim == ((Atom) old).prim;
                }
                case Thru t -> same(t.inside, old == null ? null : ((Thru) old).inside);
            };
            n.kept = same ? old : n;
            if (!same || before != EMPTY) now.put(n.target, n.kept);
            return n.kept;
        }

        /** Swaps what's in {@code mine}, all of it even once something is different, and says whether it's now the same as {@code old}. */
        private boolean same(Object[] mine, Object @Nullable [] old) {
            boolean same = old != null && old.length == mine.length;
            for (int i = 0; i < mine.length; i++) {
                if (mine[i] instanceof Node child) {
                    Node kept = keep(child);
                    if (kept == null) {
                        same = false;
                        continue;
                    }
                    mine[i] = kept;
                }
                same = same && mine[i] == old[i];
            }
            return same;
        }
    }

    // ---------------------------------------------------------------- restore

    /** One restore pass. */
    public static final class Restore {
        private final IdentityHashMap<Object, Boolean> done = new IdentityHashMap<>();
        private int level;

        /** Writes the node back into the object it was taken from. */
        public void root(Node n) {
            into(n, n.target);
        }

        /** Writes the node's values into {@code dest}, which may be a different object of the same class. */
        public void into(Node n, Object dest) {
            if (dest == null || done.put(dest, Boolean.TRUE) != null) return;
            level++;
            try {
                if (level != Deep.FAR) write(n, dest);
                else Deep.go(dest, () -> {
                    write(n, dest);
                    return dest;
                });
            } finally {
                level--;
            }
        }

        private void write(Node n, Object dest) {
            switch (n) {
                case Obj o -> obj(o, dest);
                case Coll c -> coll(c, dest);
                case MapN m -> map(m, dest);
                case Arr a -> arr(a, dest);
                case Atom a -> atom(a, dest);
                case Thru t -> {
                    for (Node in : t.inside) into(in, in.target);
                }
            }
        }

        private Object materialize(Object v) {
            if (v instanceof Node n) {
                into(n, n.target);
                return n.target;
            }
            return v;
        }

        private void obj(Obj n, Object dest) {
            if (dest.getClass() != n.target.getClass()) return;
            Layout l = n.layout;
            for (int i = 0; i < l.prims.length; i++) writePrim(dest, l.prims[i], n.prims[i]);
            for (int i = 0; i < l.refs.length; i++) {
                FieldInfo f = l.refs[i];
                if (f.keepCurrent) continue;
                Object v = n.refs[i];
                if (v == KEEP) continue;
                Object cur = U.getObject(dest, f.offset);
                if (v instanceof Node child) {
                    // What's inside a Thru is written back into itself, so the wrapper has to be the one it was taken from.
                    Object use = f.isFinal && cur != null && cur.getClass() == child.target.getClass()
                            && !(child instanceof Thru) ? cur : child.target;
                    into(child, use);
                    if (cur != use) U.putObject(dest, f.offset, use);
                } else if (cur != v) {
                    U.putObject(dest, f.offset, v);
                }
            }
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private void coll(Coll n, Object dest) {
            Collection c = (Collection) dest;
            Object[] want = new Object[n.elems.length];
            for (int i = 0; i < want.length; i++) want[i] = materialize(n.elems[i]);
            if (sameContents(c, want)) return;
            try {
                c.clear();
                for (Object o : want) c.add(o);
            } catch (RuntimeException e) {
                Rules.warnOnce(dest.getClass(), e);
            }
        }

        private static boolean sameContents(Collection<?> c, Object[] want) {
            if (c.size() != want.length) return false;
            int i = 0;
            for (Object o : c) if (o != want[i++]) return false;
            return true;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private void map(MapN n, Object dest) {
            Map m = (Map) dest;
            Object[] ks = new Object[n.keys.length];
            Object[] vs = new Object[n.vals.length];
            for (int i = 0; i < ks.length; i++) {
                ks[i] = materialize(n.keys[i]);
                vs[i] = materialize(n.vals[i]);
            }
            try {
                m.clear();
                for (int i = 0; i < ks.length; i++) m.put(ks[i], vs[i]);
            } catch (RuntimeException e) {
                Rules.warnOnce(dest.getClass(), e);
            }
        }

        private void arr(Arr n, Object dest) {
            if (dest.getClass() != n.target.getClass()) return;
            int len = Array.getLength(dest);
            if (n.data instanceof Object[] src) {
                if (src.length != len) return;
                Object[] d = (Object[]) dest;
                for (int i = 0; i < len; i++) {
                    Object v = materialize(src[i]);
                    if (d[i] != v) d[i] = v;
                }
            } else {
                if (Array.getLength(n.data) != len) return;
                System.arraycopy(n.data, 0, dest, 0, len);
            }
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private void atom(Atom n, Object dest) {
            switch (dest) {
                case AtomicLong al -> al.set(n.prim);
                case AtomicInteger ai -> ai.set((int) n.prim);
                case AtomicBoolean ab -> ab.set(n.prim != 0);
                case AtomicReference ar -> ar.set(materialize(n.ref));
                default -> { }
            }
        }
    }

    // ---------------------------------------------------------------- compare (for the checker)

    /**
     * Lists every value that differs between two captures of the same objects: {@code saved} from the save, {@code now}
     * taken right after a rewind. Each line names the path of fields leading to the difference.
     */
    public static final class Diff {
        public final java.util.List<String> lines = new ArrayList<>();
        private final int max;
        private final IdentityHashMap<Node, Node> visited = new IdentityHashMap<>();
        public int compared;

        public Diff(int max) {
            this.max = max;
        }

        public boolean full() {
            return lines.size() >= max;
        }

        public void compare(String path, Node a, Node b) {
            if (full() || a == null || b == null) return;
            if (visited.put(a, b) != null) return;
            compared++;
            if (a.getClass() != b.getClass()) {
                lines.add(path + ": changed shape");
                return;
            }
            switch (a) {
                case Obj x -> {
                    Obj y = (Obj) b;
                    if (x.layout != y.layout) {
                        lines.add(path + ": " + x.target.getClass().getSimpleName() + " became " + y.target.getClass().getSimpleName());
                        return;
                    }
                    for (int i = 0; i < x.prims.length && !full(); i++) {
                        if (x.prims[i] != y.prims[i]) {
                            FieldInfo f = x.layout.prims[i];
                            lines.add(path + "." + f.field.getName() + ": " + show(f, x.prims[i]) + " -> " + show(f, y.prims[i]));
                        }
                    }
                    for (int i = 0; i < x.refs.length && !full(); i++) {
                        if (x.layout.refs[i].keepCurrent) continue;
                        ref(path + "." + x.layout.refs[i].field.getName(), x.refs[i], y.refs[i]);
                    }
                }
                case Coll x -> {
                    Coll y = (Coll) b;
                    if (x.elems.length != y.elems.length) {
                        lines.add(path + ": " + x.elems.length + " entries -> " + y.elems.length);
                        return;
                    }
                    for (int i = 0; i < x.elems.length && !full(); i++) ref(path + "[" + i + "]", x.elems[i], y.elems[i]);
                }
                case MapN x -> {
                    MapN y = (MapN) b;
                    if (x.keys.length != y.keys.length) {
                        lines.add(path + ": " + x.keys.length + " entries -> " + y.keys.length);
                        return;
                    }
                    for (int i = 0; i < x.keys.length && !full(); i++) {
                        ref(path + "{key " + i + "}", x.keys[i], y.keys[i]);
                        ref(path + "{" + i + "}", x.vals[i], y.vals[i]);
                    }
                }
                case Arr x -> {
                    Arr y = (Arr) b;
                    if (x.data instanceof Object[] xa && y.data instanceof Object[] ya) {
                        if (xa.length != ya.length) {
                            lines.add(path + ": length " + xa.length + " -> " + ya.length);
                            return;
                        }
                        for (int i = 0; i < xa.length && !full(); i++) ref(path + "[" + i + "]", xa[i], ya[i]);
                    } else if (!java.util.Objects.deepEquals(new Object[]{x.data}, new Object[]{y.data})) {
                        lines.add(path + ": array contents differ");
                    }
                }
                case Atom x -> {
                    Atom y = (Atom) b;
                    if (x.prim != y.prim) lines.add(path + ": " + x.prim + " -> " + y.prim);
                    ref(path + ".get()", x.ref, y.ref);
                }
                case Thru x -> {
                    Thru y = (Thru) b;
                    if (x.inside.length != y.inside.length) {
                        lines.add(path + ": changed shape");
                        return;
                    }
                    for (int i = 0; i < x.inside.length && !full(); i++) ref(path + "(" + i + ")", x.inside[i], y.inside[i]);
                }
            }
        }

        private void ref(String path, Object a, Object b) {
            if (a == KEEP || b == KEEP) return;
            // Whether something was copied or only pointed at depends on what the same pass had already copied.
            if (a instanceof Node na && na.target == b || b instanceof Node nb && nb.target == a) return;
            if (a instanceof Node na && b instanceof Node nb) {
                if (na.target != nb.target && !(na.target.getClass() == nb.target.getClass())) {
                    lines.add(path + ": now a different object");
                    return;
                }
                compare(path, na, nb);
            } else if (a instanceof Node || b instanceof Node) {
                lines.add(path + ": now a different object");
            } else if (a != b && !Objects.equals(a, b)) {
                lines.add(path + ": " + brief(a) + " -> " + brief(b));
            }
        }

        private static String brief(Object o) {
            if (o == null) return "null";
            String s = String.valueOf(o);
            return s.length() > 60 ? s.substring(0, 57) + "..." : s;
        }

        private static String show(FieldInfo f, long v) {
            return switch (f.kind) {
                case 'Z' -> v != 0 ? "true" : "false";
                case 'F' -> Float.toString(Float.intBitsToFloat((int) v));
                case 'D' -> Double.toString(Double.longBitsToDouble(v));
                default -> Long.toString(v);
            };
        }
    }

    private Copier() {
    }
}
