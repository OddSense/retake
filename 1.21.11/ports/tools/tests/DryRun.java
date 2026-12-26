import com.studiobing.retake.copy.Copier;
import java.lang.reflect.*; import java.nio.file.*; import java.util.*;
public class DryRun {
    static final sun.misc.Unsafe U; static { try { Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); U = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); } }
    static Random r = new Random(5);
    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap(); com.studiobing.retake.copy.ScreenRules.add();
        int ok = 0, skipped = 0, bad = 0;
        for (String l : Files.readAllLines(Path.of(a[0]))) {
            String[] p = l.split("\t"); if (!p[0].equals("OWNED") || !p[1].startsWith("net.minecraft")) continue;
            Class<?> c; try { c = Class.forName(p[1], true, DryRun.class.getClassLoader()); } catch (Throwable t) { skipped++; if (a.length > 1) System.out.println("SKIP " + p[1] + " " + t); continue; }
            if (c.isInterface() || Modifier.isAbstract(c.getModifiers()) || Collection.class.isAssignableFrom(c) || Map.class.isAssignableFrom(c) || c.isEnum()) { skipped++; continue; }
            try {
                Object o = U.allocateInstance(c); List<Object> sub = new ArrayList<>(); long[] before = fill(o); Map<Field, Object> refs = refs(o);
                Copier.Node n = new Copier.Capture().root(o); fill(o); for (Field f : refs.keySet()) if (Modifier.isFinal(f.getModifiers()) == false) set(o, f, null);
                new Copier.Restore().root(n);
                if (!Arrays.equals(before, read(o))) throw new Exception("values differ");
                for (var e : refs.entrySet()) if (get(o, e.getKey()) != e.getValue()) throw new Exception("lost " + e.getKey());
                ok++;
            } catch (Throwable t) { bad++; System.out.println("BAD " + c.getName() + " " + t); }
        }
        System.out.println("DRYRUN " + ok + " classes round trip, " + skipped + " skipped, " + bad + " bad");
    }
    static List<Field> fields(Object o) { List<Field> l = new ArrayList<>(); for (Class<?> c = o.getClass(); c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers())) l.add(f); return l; }
    static long[] read(Object o) { return fields(o).stream().filter(f -> f.getType().isPrimitive()).mapToLong(f -> { long at = U.objectFieldOffset(f); Class<?> t = f.getType(); return t == int.class || t == float.class ? U.getInt(o, at) : t == long.class || t == double.class ? U.getLong(o, at) : t == boolean.class || t == byte.class ? U.getByte(o, at) : U.getShort(o, at); }).toArray(); }
    static long[] fill(Object o) { for (Field f : fields(o)) if (f.getType().isPrimitive()) { long at = U.objectFieldOffset(f); Class<?> t = f.getType(); if (t == int.class) U.putInt(o, at, r.nextInt()); else if (t == float.class) U.putFloat(o, at, r.nextFloat()); else if (t == long.class) U.putLong(o, at, r.nextLong()); else if (t == double.class) U.putDouble(o, at, r.nextDouble()); else if (t == boolean.class) U.putBoolean(o, at, r.nextBoolean()); else if (t == byte.class) U.putByte(o, at, (byte) r.nextInt()); else U.putShort(o, at, (short) r.nextInt()); } return read(o); }
    static Object get(Object o, Field f) { return U.getObject(o, U.objectFieldOffset(f)); } static void set(Object o, Field f, Object v) { U.putObject(o, U.objectFieldOffset(f), v); }
    static Map<Field, Object> refs(Object o) { Map<Field, Object> m = new LinkedHashMap<>(); for (Field f : fields(o)) { if (f.getType().isPrimitive() || f.getType() == org.slf4j.Logger.class) continue; Object v = f.getType() == List.class || f.getType() == Collection.class ? new ArrayList<>(List.of("a")) : f.getType() == Map.class ? new HashMap<>(Map.of("a", 1)) : f.getType() == Set.class ? new HashSet<>(Set.of(3)) : f.getType() == String.class ? "s" + r.nextInt() : f.getType() == Object.class ? "o" : f.getType() == int[].class ? new int[]{1, 2} : f.getType() == net.minecraft.world.phys.Vec3.class ? new net.minecraft.world.phys.Vec3(1, 2, 3) : f.getType() == net.minecraft.world.item.ItemStack.class ? net.minecraft.world.item.ItemStack.EMPTY : null; if (v != null) { set(o, f, v); m.put(f, v); } } return m; }
}
