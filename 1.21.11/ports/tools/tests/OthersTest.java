import com.mojang.blaze3d.platform.NativeImage;
import com.studiobing.retake.copy.Copier;
import java.lang.invoke.MethodHandles;
import java.util.*;
import java.util.function.Supplier;
import org.objectweb.asm.*;

/**
 * Things other mods hang on the game's own. What's in memory goes back with a rewind. What's on the graphics card stays as it is, because the
 * one from the save may be thrown away by now, and drawing with it crashes the game. And a save gets past things nobody can look into.
 */
public class OthersTest {
    static int wrong, checks;
    static final sun.misc.Unsafe U = DryRun.U;

    /** As a mod does it: something that draws, somewhere below something that counts. */
    static class Painter { NativeImage picture; int size; }
    static class Album { List<NativeImage> pictures = new ArrayList<>(); int page; }
    static class Frames { NativeImage[] all = new NativeImage[1]; int next; }
    static class Late { Supplier<String> name; Painter[] painters; Map<String, Painter> byName = new HashMap<>(); }
    interface Shown { }
    static class Hidden extends Painter implements Shown { }
    static class Mod { int kills; List<String> notes = new ArrayList<>(); Painter painter; Painter none; Shown shown; Album album; Frames frames; Late late; NativeImage own; Object broken; Object map; int[] counts = {1, 2, 3}; }

    static void is(String what, Object got, Object want) { checks++; if (!Objects.equals(got, want)) { wrong++; System.out.println("WRONG " + what + ": " + got + " instead of " + want); } }
    static NativeImage picture() throws Exception { return (NativeImage) U.allocateInstance(NativeImage.class); }
    static Painter painter(Painter p, int size) throws Exception { p.picture = picture(); p.size = size; return p; }

    /** A class with a field of a kind that isn't there, as if it was made for another mod. */
    static Object broken(String name) throws Exception {
        ClassWriter w = new ClassWriter(0); w.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null); w.visitField(Opcodes.ACC_PUBLIC, "api", "Lnot/there/Api;", null, null).visitEnd(); w.visitField(Opcodes.ACC_PUBLIC, "n", "I", null, null).visitEnd(); w.visitEnd();
        return U.allocateInstance(MethodHandles.lookup().defineClass(w.toByteArray()));
    }

    /** Files and devices of another mod, some of them hanging on something that does go back. */
    static class Pad { java.io.InputStream in; java.nio.ByteBuffer buttons; int pressed; }
    static class Walk { Pad pad; java.io.OutputStream log; int steps; java.util.List<Pad> pads = new ArrayList<>(); }

    static void openThings() throws Exception {
        Walk w = new Walk(); w.steps = 3; w.pad = new Pad(); w.pad.in = new java.io.ByteArrayInputStream(new byte[4]); w.pad.pressed = 1; w.log = new java.io.ByteArrayOutputStream(); w.pads.add(w.pad); Pad first = w.pad;
        Copier.Node save = new Copier.Capture().root(w);
        w.steps = 8; first.pressed = 5; Pad second = new Pad(); w.pad = second; java.io.OutputStream log = new java.io.ByteArrayOutputStream(); w.log = log;
        new Copier.Restore().root(save);
        is("steps", w.steps, 3); is("a device", w.pad, second); is("what's pressed on the old one", first.pressed, 5); is("a file it writes to", w.log, log);
    }

    /** A program outside of Java, and what hangs on a player because of it. */
    static class Engine { long at; native void draw(); }
    static class Outfit { Engine engine; int worn; }
    static class Scene { java.lang.ref.Cleaner.Cleanable gone; long at; }
    static class Player { Outfit outfit; Object scene; Engine engine; int health; }

    static void programsOutside() throws Exception {
        Player p = new Player(); p.health = 20; p.outfit = new Outfit(); p.outfit.engine = new Engine(); p.outfit.engine.at = 111; p.outfit.worn = 1; p.engine = new Engine(); p.engine.at = 5; Scene scene = new Scene(); scene.at = 7; p.scene = scene; Engine first = p.outfit.engine;
        Copier.Node save = new Copier.Capture().root(p);
        p.health = 4; first.at = 0; Engine second = new Engine(); second.at = 222; p.outfit.engine = second; p.outfit.worn = 2; p.engine.at = 6; scene.at = 8;
        new Copier.Restore().root(save);
        is("health", p.health, 20); is("where a thrown away one was", first.at, 0L); is("the one that draws", p.outfit.engine, second); is("where it is", second.at, 222L); is("what's worn", p.outfit.worn, 2); is("one right on the player", p.engine.at, 6L); is("one that's cleaned up later", scene.at, 8L);
        // There's no OpenGL here, as with mods that draw with Vulkan. If this goes wrong, Java is gone and nothing below is ever printed.
        try { com.studiobing.retake.state.Access.finishDrawing(); } catch (IllegalStateException e) { System.out.println("no graphics card to ask: " + e.getMessage()); } checks++;
    }

    static class Link { Link next; List<Link> list; Map<String, Link> map; Object[] row; int n; }

    /** A chain of 60,000 things, each in the one before, on a thread with little room. Not every computer gives as much as this one. */
    static void deep() throws Exception {
        Link start = new Link(), at = start; int length = 60_000; Link[] all = new Link[length]; all[0] = start;
        for (int i = 1; i < length; i++) { Link l = new Link(); l.n = i; all[i] = l; switch (i % 4) { case 0 -> at.next = l; case 1 -> at.list = new ArrayList<>(List.of(l)); case 2 -> at.map = new HashMap<>(Map.of("x", l)); default -> at.row = new Object[]{l}; } at = l; }
        Throwable[] failed = new Throwable[1];
        Thread t = new Thread(null, () -> { try {
            Copier.Node save = new Copier.Capture().root(start);
            for (Link l : all) { l.n = -1; l.next = null; if (l.list != null) l.list.clear(); l.map = null; if (l.row != null) l.row[0] = null; }
            new Copier.Restore().root(save);
        } catch (Throwable e) { failed[0] = e; } }, "little room", 256 << 10); t.start(); t.join();
        is("a long chain", failed[0], null);
        int far = 0; Link l = start; while (l != null && l.n == far) { far++; l = l.next != null ? l.next : l.list != null ? l.list.isEmpty() ? null : l.list.getFirst() : l.map != null ? l.map.get("x") : l.row == null ? null : (Link) l.row[0]; }
        is("how much of the chain is back", far, length);
    }

    static void run() throws Exception {
        Mod m = new Mod(); m.kills = 3; m.notes.add("a"); m.painter = painter(new Painter(), 10); Hidden first = (Hidden) painter(new Hidden(), 20); m.shown = first; m.album = new Album(); m.album.pictures.add(picture()); m.album.page = 1; m.frames = new Frames(); m.frames.next = 1; m.own = picture();
        m.late = new Late(); m.late.painters = new Painter[]{painter(new Painter(), 1)}; m.late.byName.put("x", m.late.painters[0]); m.broken = broken("OthersBroken"); Painter inList = m.late.painters[0], before = m.painter;
        Copier.Node save = new Copier.Capture().root(m);
        // The mod goes on: more on the map, so bigger pictures, and the old ones are thrown away.
        m.kills = 9; m.notes.add("b"); m.counts[1] = 7; NativeImage big = picture(); m.painter.picture = big; m.painter.size = 99; NativeImage own = picture(); m.own = own; m.album.pictures.clear(); NativeImage page = picture(); m.album.pictures.add(page); m.album.page = 5; NativeImage frame = picture(); m.frames.all[0] = frame; m.frames.next = 7;
        Hidden second = (Hidden) painter(new Hidden(), 21); m.shown = second; Painter made = painter(new Painter(), 5); m.none = made; NativeImage inListNow = picture(); inList.picture = inListNow; m.late.byName.clear();
        new Copier.Restore().root(save);
        is("a number", m.kills, 3); is("a list", m.notes, List.of("a")); is("numbers in a row", m.counts[1], 2);
        is("a picture", m.painter.picture, big); is("what it knows of that picture", m.painter.size, 99); is("who draws", m.painter, before); is("its own picture", m.own, own);
        is("a list of pictures", m.album.pictures, List.of(page)); is("the page they're at", m.album.page, 5); is("a row of pictures", m.frames.all[0], frame);
        is("something that draws, by another name", m.shown, second); is("something that draws, made after the save", m.none, made);
        is("a map with something that draws", m.late.byName.get("x"), inList); is("a picture in there", inList.picture, inListNow);
        // Nobody can look into this one, not even when the save starts with it.
        Object alone = broken("OthersAlone"); new Copier.Restore().root(new Copier.Capture().root(alone)); checks++;
        // Some mods have all they are on the game's things. Any class from there stays as it is, whatever is in it.
        ClassWriter w = new ClassWriter(0); w.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "dev/engine_room/flywheel/Dry", null, "java/lang/Object", null); w.visitField(Opcodes.ACC_PUBLIC, "n", "I", null, null).visitEnd(); w.visitEnd(); byte[] code = w.toByteArray();
        Class<?> map = new ClassLoader(OthersTest.class.getClassLoader()) { Class<?> make() { return defineClass("dev.engine_room.flywheel.Dry", code, 0, code.length); } }.make();
        Object there = U.allocateInstance(map), next = U.allocateInstance(map); m.map = there; map.getField("n").setInt(there, 1); save = new Copier.Capture().root(m); map.getField("n").setInt(there, 2); new Copier.Restore().root(save); is("a number of a map", map.getField("n").getInt(there), 2);
        m.map = next; new Copier.Restore().root(save); is("another map", m.map, next);
        openThings(); programsOutside(); deep();
        System.out.println("DRYOTHERS " + wrong + " wrong of " + checks);
    }
}
