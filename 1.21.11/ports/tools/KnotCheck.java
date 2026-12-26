import java.io.*; import java.nio.file.*; import java.util.*; import java.util.jar.*; import java.util.stream.*;
import org.objectweb.asm.*; import org.objectweb.asm.tree.*;
/**
 * KnotCheck version mod.jar : attaches every hook of the mod to the real game code. No game is started, nothing opens.
 * On 1.21.11 -Dretake.start=class.method,class.method says what the two things a server starts with are called in there.
 * With -Dretake.server=list.txt it's the code of a server instead, which only has the classes in that list (see SideCheck).
 */
public class KnotCheck {
    public static void main(String[] a) throws Throwable {
        String list = System.getProperty("retake.server"); Set<String> there = list == null ? null : new TreeSet<>(Files.readAllLines(Path.of(list)));
        TreeMap<String, List<String>> targets = new TreeMap<>(); List<String> ours = new ArrayList<>(); Map<String,Integer> handlers = new TreeMap<>(); Set<String> others = new HashSet<>();
        try (JarFile j = new JarFile(a[1])) {
            for (JarEntry e : Collections.list(j.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                if (there != null && !there.contains(e.getName().substring(0, e.getName().length() - 6).replace('/', '.'))) continue;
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
        var knot = new net.fabricmc.loader.impl.launch.knot.Knot(there == null ? net.fabricmc.api.EnvType.CLIENT : net.fabricmc.api.EnvType.SERVER);
        ClassLoader cl = knot.init(there == null ? new String[]{"--version", a[0], "--gameDir", "."} : new String[]{"nogui"});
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
        if (there != null) try {
            // As far as a server gets without a world: everything is registered, and every class of ours is started up.
            for (String s : System.getProperty("retake.start", "net.minecraft.SharedConstants.tryDetectVersion,net.minecraft.server.Bootstrap.bootStrap").split(",")) { int dot = s.lastIndexOf('.'); Class.forName(s.substring(0, dot), true, cl).getMethod(s.substring(dot + 1)).invoke(null); }
            Class.forName("com.studiobing.retake.Retake", true, cl).getMethod("onInitialize").invoke(Class.forName("com.studiobing.retake.Retake", true, cl).getConstructor().newInstance());
            for (String o : ours) try { Class.forName(o, true, cl); } catch (Throwable e) { bad++; System.out.println("FAILED " + o); e.printStackTrace(System.out); }
        } catch (Throwable e) { bad++; System.out.println("FAILED to start"); e.printStackTrace(System.out); }
        System.out.println((there == null ? "RESULT " : "SERVER ") + targets.size() + " game classes, " + hooks + " hooks attached, " + ours.size() + " own classes, " + bad + " problems");
        if (a.length > 2) { Class<?> x = Class.forName(a[2], true, cl); x.getMethod("main", String[].class).invoke(null, (Object) Arrays.copyOfRange(a, 3, a.length)); }
        System.exit(bad);
    }
}
