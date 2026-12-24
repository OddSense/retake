import java.io.*; import java.nio.file.*; import java.util.*; import java.util.jar.*; import java.util.stream.*;
import org.objectweb.asm.*; import org.objectweb.asm.tree.*;
/** KnotCheck version mod.jar : attaches every hook of the mod to the real game code. No game is started, nothing opens. */
public class KnotCheck {
    public static void main(String[] a) throws Throwable {
        TreeMap<String, List<String>> targets = new TreeMap<>(); List<String> ours = new ArrayList<>(); Map<String,Integer> handlers = new TreeMap<>(); Set<String> others = new HashSet<>();
        try (JarFile j = new JarFile(a[1])) {
            for (JarEntry e : Collections.list(j.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                ClassNode n = new ClassNode(); new ClassReader(j.getInputStream(e).readAllBytes()).accept(n, 0);
                boolean mixin = false;
                List<AnnotationNode> notes = Optional.ofNullable(n.invisibleAnnotations).orElse(List.of());
                // Hooks into another mod only count if that one is there.
                boolean other = notes.stream().anyMatch(an -> an.desc.endsWith("/Pseudo;"));
                for (AnnotationNode an : notes) if (an.desc.endsWith("/Mixin;")) {
                    mixin = true;
                    for (int i = 0; i < an.values.size(); i += 2) for (Object v : an.values.get(i + 1) instanceof List<?> l ? l : List.of()) {
                        String t = v instanceof Type ty ? ty.getClassName() : v.toString().replace('/', '.');
                        if (other) others.add(t);
                        targets.computeIfAbsent(t, k -> new ArrayList<>()).add(n.name);
                        for (MethodNode m : n.methods) if (m.name.startsWith("retake$")) handlers.merge(t, 1, Integer::sum);
                    }
                }
                if (!mixin && !n.name.contains("/mixin/")) ours.add(n.name.replace('/', '.'));
            }
        }
        var knot = new net.fabricmc.loader.impl.launch.knot.Knot(net.fabricmc.api.EnvType.CLIENT);
        ClassLoader cl = knot.init(new String[]{"--version", a[0], "--gameDir", "."});
        Thread.currentThread().setContextClassLoader(cl);
        int bad = 0, hooks = 0;
        for (var t : targets.entrySet()) try {
            if (others.contains(t.getKey()) && cl.getResource(t.getKey().replace('.', '/') + ".class") == null) { System.out.println("not here: " + t.getKey()); continue; }
            Class<?> c = Class.forName(t.getKey(), false, cl);
            int got = 0; for (var m : c.getDeclaredMethods()) if (m.getName().contains("retake$")) got++;
            hooks += got;
            if (got < handlers.getOrDefault(t.getKey(), 0)) { bad++; System.out.println("MISSING in " + t.getKey() + ": " + got + " of " + handlers.get(t.getKey())); }
        } catch (Throwable e) { bad++; System.out.println("FAILED " + t); e.printStackTrace(System.out); }
        for (String o : ours) try { Class.forName(o, false, cl).getDeclaredMethods(); } catch (Throwable e) { bad++; System.out.println("FAILED " + o + " " + e); }
        System.out.println("RESULT " + targets.size() + " game classes, " + hooks + " hooks attached, " + ours.size() + " own classes, " + bad + " problems");
        if (a.length > 2) { Class<?> x = Class.forName(a[2], true, cl); x.getMethod("main", String[].class).invoke(null, (Object) Arrays.copyOfRange(a, 3, a.length)); }
        System.exit(bad);
    }
}
