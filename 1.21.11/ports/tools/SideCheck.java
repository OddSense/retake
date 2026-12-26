import org.objectweb.asm.*; import java.io.*; import java.nio.file.*; import java.util.*; import java.util.zip.*;
/**
 * SideCheck classes merged-game.jar retake.mixins.json [server.jar [list.txt]]: everything a server can get to in this mod, starting at its
 * entrypoint and the hooks both sides have. None of it may name a class or a member that only a game has. The list is all of it.
 */
public class SideCheck {
    static final String OURS = "com/studiobing/retake/";
    static final Set<String> clientOnly = new HashSet<>(), members = new HashSet<>(), known = new HashSet<>();
    static final Map<String, String> supers = new HashMap<>();
    static Path classes; static final Map<String, String> from = new LinkedHashMap<>(); static final ArrayDeque<String> todo = new ArrayDeque<>();
    static int wrong;
    public static void main(String[] a) throws Exception {
        classes = Path.of(a[0]);
        try (ZipFile game = new ZipFile(a[1])) { for (ZipEntry e : Collections.list(game.entries())) if (e.getName().endsWith(".class")) look(game.getInputStream(e).readAllBytes()); }
        if (a.length > 3 && !a[3].equals("-")) { Set<String> there = new HashSet<>(); try (ZipFile server = new ZipFile(a[3])) { for (ZipEntry e : Collections.list(server.entries())) if (e.getName().endsWith(".class")) there.add(e.getName().substring(0, e.getName().length() - 6)); }
            for (String k : known) if (!there.contains(k)) clientOnly.add(k); }
        String json = Files.readString(Path.of(a[2])); String common = json.substring(json.indexOf("\"mixins\""), json.indexOf(']', json.indexOf("\"mixins\"")));
        push(OURS + "Retake", "entrypoint"); push(OURS + "OnServer", "Side.here");
        for (String s : common.split("\"")) if (s.endsWith("Mixin")) push(OURS + "mixin/" + s.replace('.', '/'), "mixins.json");
        while (!todo.isEmpty()) walk(todo.poll());
        System.out.println("side check: " + from.size() + " of our classes on a server, " + clientOnly.size() + " classes only a game has, " + wrong + " wrong");
        if (a.length > 4) Files.write(Path.of(a[4]), from.keySet().stream().map(c -> c.replace('/', '.')).sorted().toList());
        if (wrong > 0) System.exit(1);
    }
    static void look(byte[] b) { ClassReader r = new ClassReader(b); String n = r.getClassName(); known.add(n); if (r.getSuperName() != null) supers.put(n, r.getSuperName());
        r.accept(new ClassVisitor(Opcodes.ASM9) {
            public AnnotationVisitor visitAnnotation(String d, boolean v) { return env(d, () -> clientOnly.add(n)); }
            public FieldVisitor visitField(int x, String f, String d, String s, Object v) { return new FieldVisitor(Opcodes.ASM9) { public AnnotationVisitor visitAnnotation(String ad, boolean vv) { return env(ad, () -> members.add(n + "." + f)); } }; }
            public MethodVisitor visitMethod(int x, String m, String d, String s, String[] ex) { return new MethodVisitor(Opcodes.ASM9) { public AnnotationVisitor visitAnnotation(String ad, boolean vv) { return env(ad, () -> members.add(n + "." + m + d)); } }; }
        }, ClassReader.SKIP_CODE); }
    static AnnotationVisitor env(String d, Runnable client) { if (!d.equals("Lnet/fabricmc/api/Environment;")) return null;
        return new AnnotationVisitor(Opcodes.ASM9) { public void visitEnum(String k, String t, String v) { if (v.equals("CLIENT")) client.run(); } }; }
    static void push(String c, String by) { if (from.putIfAbsent(c, by) == null) todo.add(c); }
    static void walk(String c) throws IOException {
        Path f = classes.resolve(c + ".class"); if (!Files.exists(f)) { wrong++; System.out.println("  no such class: " + c + " (from " + from.get(c) + ")"); return; }
        ClassReader r = new ClassReader(Files.readAllBytes(f));
        type(r.getSuperName(), c, "extends"); for (String i : r.getInterfaces()) type(i, c, "implements");
        r.accept(new ClassVisitor(Opcodes.ASM9) { public MethodVisitor visitMethod(int x, String m, String d, String s, String[] ex) { String at = c + "." + m;
            for (Type t : Type.getArgumentTypes(d)) if (m.equals("<init>") || true) sig(t, c, m);
            return new MethodVisitor(Opcodes.ASM9) {
                public void visitTypeInsn(int o, String t) { type(t, c, m); }
                public void visitFieldInsn(int o, String w, String n, String fd) { type(w, c, m); member(w, n, c, m); }
                public void visitMethodInsn(int o, String w, String n, String md, boolean i) { type(w, c, m); member(w, n + md, c, m); }
                public void visitInvokeDynamicInsn(String n, String id, Handle h, Object... args) { for (Object g : args) { if (g instanceof Handle x) { type(x.getOwner(), c, m); member(x.getOwner(), x.getName() + x.getDesc(), c, m); } if (g instanceof Type t && t.getSort() == Type.METHOD) { for (Type p : t.getArgumentTypes()) sig(p, c, m); } } }
                public void visitLdcInsn(Object v) { if (v instanceof Type t && t.getSort() <= Type.OBJECT) type(t.getSort() == Type.ARRAY ? t.getElementType().getDescriptor() : t.getInternalName(), c, m); }
                public void visitTryCatchBlock(Label s, Label e, Label h, String t) { if (t != null) type(t, c, m); }
            }; } }, 0);
    }
    /** Reading a method's own description never loads what's in it. A lambda does it for real though, and reflection reads all of them. */
    static void sig(Type t, String c, String m) { while (t.getSort() == Type.ARRAY) t = t.getElementType(); if (t.getSort() == Type.OBJECT && t.getInternalName().startsWith("net/minecraft") ) type(t.getInternalName(), c, m); }
    static void type(String t, String c, String m) { if (t == null) return; while (t.startsWith("[")) t = t.substring(1); if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
        if (t.startsWith(OURS)) { push(t, c); return; }
        if (clientOnly.contains(t) || t.startsWith("com/mojang/blaze3d") || t.startsWith("org/lwjgl") || t.startsWith("net/fabricmc/fabric/api/client")) bad(t, c, m); }
    static void member(String w, String n, String c, String m) { for (String k = w; k != null; k = supers.get(k)) if (members.contains(k + "." + n)) { bad(k + "." + n, c, m); return; } }
    static final Set<String> told = new HashSet<>();
    static void bad(String what, String c, String m) { if (!told.add(what + c + m)) return; wrong++;
        StringBuilder path = new StringBuilder(); for (String k = c; k != null && k.startsWith(OURS); k = from.get(k)) path.append(path.isEmpty() ? "" : " < ").append(k.substring(OURS.length()));
        System.out.println("  " + c.substring(OURS.length()) + "." + m + " -> " + what + "   (" + path + ")"); }
}
