import java.io.*; import java.lang.reflect.*; import java.nio.file.*; import java.util.*; import java.util.jar.*;
/** Reach game.jar : from the things a save copies, every class the copier can get to, by the types of the fields. */
public class Reach {
    static List<Class<?>> all = new ArrayList<>(); static Method classify; static Map<Class<?>, List<Class<?>>> subs = new HashMap<>();
    static TreeMap<String, String> owned = new TreeMap<>(), boundary = new TreeMap<>(), value = new TreeMap<>();
    static ArrayDeque<Class<?>> todo = new ArrayDeque<>(); static Set<Class<?>> done = new HashSet<>();
    public static void main(String[] a) throws Exception {
        List<java.net.URL> u = new ArrayList<>(); for (String s : a[3].split(":")) if (!s.isEmpty()) u.add(Path.of(s).toUri().toURL());
        ClassLoader cl = new java.net.URLClassLoader(u.toArray(java.net.URL[]::new), ClassLoader.getPlatformClassLoader()) {
            protected Class<?> findClass(String n) throws ClassNotFoundException { try { return super.findClass(n); } catch (ClassNotFoundException e) { if (!n.startsWith("net.fabricmc.")) throw e;
                var w = new org.objectweb.asm.ClassWriter(0); w.visit(52, 0x601, n.replace('.', '/'), null, "java/lang/Object", null); w.visitEnd(); byte[] b = w.toByteArray(); return defineClass(n, b, 0, b.length); } }
        };
        try (JarFile j = new JarFile(a[0])) { for (JarEntry e : Collections.list(j.entries())) { String n = e.getName(); if (!n.endsWith(".class") || !(n.startsWith("net/minecraft") || n.startsWith("com/mojang"))) continue;
            try { all.add(Class.forName(n.substring(0, n.length() - 6).replace('/', '.'), false, cl)); } catch (Throwable t) { } } }
        Class.forName("com.studiobing.retake.copy.ScreenRules", true, cl).getMethod("add").invoke(null);
        classify = Class.forName("com.studiobing.retake.copy.Rules", true, cl).getDeclaredMethod("classify", Class.class); classify.setAccessible(true);
        for (String r : a[1].split(",")) for (String o : r.split("\\|")) { try { Class<?> c = Class.forName(o, false, cl); for (Class<?> s : below(c)) { owned.putIfAbsent(s.getName(), "ROOT"); push(s); } if (!Modifier.isAbstract(c.getModifiers())) push(c); break; } catch (ClassNotFoundException e) { } }
        while (!todo.isEmpty()) walk(todo.poll());
        try (PrintWriter w = new PrintWriter(a[2])) { owned.forEach((k, v) -> w.println("OWNED\t" + k + "\t" + v)); boundary.forEach((k, v) -> w.println("BOUNDARY\t" + k + "\t" + v)); value.forEach((k, v) -> w.println("VALUE\t" + k + "\t" + v)); }
        System.out.println(a[0] + " " + all.size() + " classes, owned " + owned.size() + ", boundary " + boundary.size() + ", value " + value.size());
    }
    static final Set<String> SKIP = Set.of("PlayerAdvancements.tree", "PlayerAdvancements.activeTriggers", "ClientLevel.tintCaches", "Level.blockEntityTickers", "Level.pendingBlockEntityTickers");
    static void push(Class<?> c) { if (done.add(c)) todo.add(c); }
    static List<Class<?>> below(Class<?> t) { return subs.computeIfAbsent(t, k -> { List<Class<?>> l = new ArrayList<>(); for (Class<?> c : all) if (k.isAssignableFrom(c) && !c.isInterface() && !Modifier.isAbstract(c.getModifiers())) l.add(c); return l; }); }
    static void walk(Class<?> c) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            Field[] fs; try { fs = k.getDeclaredFields(); } catch (Throwable t) { System.err.println("fields? " + k + " " + t); continue; }
            for (Field f : fs) { if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic() && !f.getName().startsWith("this$")) continue; String via = k.getName() + "." + f.getName(); if (SKIP.contains(k.getSimpleName() + "." + f.getName())) continue; Set<Type> seen = new HashSet<>(); try { type(f.getGenericType(), via, seen); } catch (Throwable t) { try { type(f.getType(), via, seen); } catch (Throwable u) { System.err.println("type? " + via + " " + u); } } }
        }
    }
    static void type(Type t, String via, Set<Type> seen) throws Exception {
        if (!seen.add(t)) return;
        if (t instanceof ParameterizedType p) { type(p.getRawType(), via, seen); if (kind((Class<?>) p.getRawType()).equals("OWNED") || ((Class<?>) p.getRawType()).getName().startsWith("java.util.Optional")) for (Type x : p.getActualTypeArguments()) type(x, via, seen); return; }
        if (t instanceof WildcardType w) { for (Type x : w.getUpperBounds()) type(x, via, seen); return; }
        if (t instanceof TypeVariable<?> v) { for (Type x : v.getBounds()) type(x, via, seen); return; }
        if (t instanceof GenericArrayType g) { type(g.getGenericComponentType(), via, seen); return; }
        Class<?> c = (Class<?>) t; while (c.isArray()) c = c.getComponentType(); if (c.isPrimitive() || c == Object.class) return;
        List<Class<?>> can = c.getName().startsWith("net.minecraft") || c.getName().startsWith("com.mojang") ? below(c) : List.of(c);
        if (c.getName().startsWith("java.lang.Comparable") || c.getName().startsWith("java.util.function") ) return;
        for (Class<?> s : can) { String k = kind(s); (k.equals("OWNED") ? owned : k.equals("BOUNDARY") || k.equals("LIVE") ? boundary : value).putIfAbsent(s.getName(), via); if (k.equals("OWNED")) push(s); }
    }
    static String kind(Class<?> c) throws Exception { return classify.invoke(null, c).toString(); }
}
