import org.objectweb.asm.*; import java.io.*; import java.util.zip.*;
public class Open { static int open(int a){ return a & ~(Opcodes.ACC_PRIVATE|Opcodes.ACC_PROTECTED) | Opcodes.ACC_PUBLIC; }
 public static void main(String[] x) throws Exception { try (ZipInputStream in=new ZipInputStream(new BufferedInputStream(new FileInputStream(x[0]))); ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(x[1])))) { out.setLevel(1);
  for (ZipEntry e; (e=in.getNextEntry())!=null;) { byte[] b=in.readAllBytes(); if(!e.getName().endsWith(".class")) continue; ClassReader r=new ClassReader(b); ClassWriter w=new ClassWriter(0);
   r.accept(new ClassVisitor(Opcodes.ASM9,w){ public void visit(int v,int a,String n,String s,String p,String[] i){ super.visit(v,open(a)&~Opcodes.ACC_FINAL,n,s,p,i);} 
    public void visitInnerClass(String n,String o,String i,int a){ super.visitInnerClass(n,o,i,open(a)); }
    public FieldVisitor visitField(int a,String n,String d,String s,Object v){ return super.visitField((a&Opcodes.ACC_STATIC)!=0?open(a):open(a)&~Opcodes.ACC_FINAL,n,d,s,v);} 
    public MethodVisitor visitMethod(int a,String n,String d,String s,String[] ex){ return super.visitMethod(open(a),n,d,s,ex);}
    // The tests have a world of their own that's never really constructed, and every version wants something else for one.
    public void visitEnd(){ if (r.getClassName().equals("net/minecraft/client/multiplayer/ClientLevel")) { MethodVisitor m=super.visitMethod(Opcodes.ACC_PUBLIC,"<init>","()V",null,null); m.visitCode(); m.visitInsn(Opcodes.RETURN); m.visitMaxs(0,1); m.visitEnd(); } super.visitEnd(); } },0);
   out.putNextEntry(new ZipEntry(e.getName())); out.write(w.toByteArray()); out.closeEntry(); } } } }
