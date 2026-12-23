import java.io.*; import java.nio.file.*; import java.util.*; import java.util.jar.*; import java.util.stream.*;
import org.objectweb.asm.*; import org.objectweb.asm.tree.*;
/** AwGen game.jar classesDir ns : which game members our classes touch that the game keeps to itself. */
public class AwGen {
    static Map<String, ClassNode> game = new HashMap<>(), ours = new HashMap<>();
    static TreeSet<String> out = new TreeSet<>();
    public static void main(String[] a) throws Exception {
        try (JarFile j = new JarFile(a[0])) { for (JarEntry e : Collections.list(j.entries())) if (e.getName().endsWith(".class")) { ClassNode n = read(j.getInputStream(e).readAllBytes()); game.put(n.name, n); } }
        try (Stream<Path> s = Files.walk(Path.of(a[1]))) { for (Path p : s.filter(p -> p.toString().endsWith(".class")).toList()) { ClassNode n = read(Files.readAllBytes(p)); ours.put(n.name, n); } }
        for (ClassNode c : ours.values()) {
            for (FieldNode f : c.fields) type(Type.getType(f.desc), c);
            for (MethodNode m : c.methods) {
                boolean shadow = false;
                for (Type t : Type.getArgumentTypes(m.desc)) type(t, c); type(Type.getReturnType(m.desc), c);
                if (m.localVariables != null) for (LocalVariableNode v : m.localVariables) type(Type.getType(v.desc), c);
                for (AbstractInsnNode i : m.instructions) {
                    if (i instanceof FieldInsnNode f) member(c, f.owner, f.name, f.desc, true, f.getOpcode() == Opcodes.PUTFIELD || f.getOpcode() == Opcodes.PUTSTATIC);
                    if (i instanceof MethodInsnNode f) member(c, f.owner, f.name, f.desc, false, false);
                    if (i instanceof TypeInsnNode t) type(Type.getObjectType(t.desc), c);
                    if (i instanceof LdcInsnNode l && l.cst instanceof Type t && t.getSort() != Type.METHOD) type(t, c);
                    if (i instanceof InvokeDynamicInsnNode d) for (Object o : d.bsmArgs) { if (o instanceof Handle h) member(c, h.getOwner(), h.getName(), h.getDesc(), h.getTag() <= 4, false); if (o instanceof Type t && t.getSort() < Type.METHOD) type(t, c); }
                }
            }
        }
        System.out.println("accessWidener\tv2\t" + a[2]);
        out.forEach(System.out::println);
    }
    static ClassNode read(byte[] b) { ClassNode n = new ClassNode(); new ClassReader(b).accept(n, ClassReader.SKIP_FRAMES); return n; }
    static void type(Type t, ClassNode from) {
        while (t.getSort() == Type.ARRAY) t = t.getElementType();
        if (t.getSort() == Type.OBJECT) cls(t.getInternalName(), from);
    }
    static void cls(String name, ClassNode from) {
        ClassNode n = game.get(name); if (n == null) return;
        int acc = n.access; String outer = null;
        for (InnerClassNode i : n.innerClasses) if (i.name.equals(name)) { acc = i.access; outer = i.outerName; }
        if ((acc & Opcodes.ACC_PUBLIC) == 0 && !((acc & Opcodes.ACC_PROTECTED) != 0 && outer != null && sub(from.name, outer))) out.add("accessible\tclass\t" + name);
        if (outer != null) cls(outer, from);
    }
    static boolean sub(String c, String of) {
        for (String n = c; n != null; ) { if (n.equals(of)) return true; ClassNode k = ours.containsKey(n) ? ours.get(n) : game.get(n); n = k == null ? null : k.superName; } return false;
    }
    static void member(ClassNode c, String owner, String name, String desc, boolean field, boolean put) {
        if (owner.startsWith("[")) return;
        String start = ours.containsKey(owner) ? ours.get(owner).superName : owner;
        if (ours.containsKey(owner)) { ClassNode o = ours.get(owner); if (field ? o.fields.stream().anyMatch(f -> f.name.equals(name)) : o.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc))) return; }
        Object[] r = find(start, name, desc, field);
        if (r == null) { if (game.containsKey(start)) System.err.println("?? " + owner + "." + name + desc + " in " + c.name); return; }
        ClassNode in = (ClassNode) r[0]; int acc = (int) r[1];
        cls(in.name, c); if (game.containsKey(owner)) cls(owner, c);
        boolean ok = (acc & Opcodes.ACC_PUBLIC) != 0 || (acc & Opcodes.ACC_PROTECTED) != 0 && sub(c.name, in.name);
        if (!ok) out.add("accessible\t" + (field ? "field" : "method") + "\t" + in.name + "\t" + name + "\t" + desc);
        if (put && (acc & Opcodes.ACC_FINAL) != 0) out.add("mutable\tfield\t" + in.name + "\t" + name + "\t" + desc);
    }
    static Object[] find(String cls, String name, String desc, boolean field) {
        ClassNode n = game.get(cls); if (n == null) return null;
        if (field) { for (FieldNode f : n.fields) if (f.name.equals(name) && f.desc.equals(desc)) return new Object[]{n, f.access}; }
        else for (MethodNode m : n.methods) if (m.name.equals(name) && m.desc.equals(desc)) return new Object[]{n, m.access};
        List<String> up = new ArrayList<>(n.interfaces); if (n.superName != null) up.add(0, n.superName);
        for (String u : up) { Object[] r = find(u, name, desc, field); if (r != null) return r; }
        return null;
    }
}
