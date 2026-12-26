import com.studiobing.retake.copy.Copier; import com.studiobing.retake.state.*;
import java.lang.reflect.*; import java.nio.file.*; import java.util.*; import java.util.stream.*;
import net.minecraft.core.*; import net.minecraft.resources.*; import net.minecraft.server.*; import net.minecraft.util.*; import net.minecraft.world.*; import net.minecraft.world.level.gamerules.*; import net.minecraft.world.level.saveddata.*; import net.minecraft.world.level.storage.*; import net.minecraft.world.level.timers.*; import net.minecraft.world.flag.*; import net.minecraft.network.chat.*;
public class DryWorld {
    static int bad; static void check(String what, boolean ok) { if (!ok) bad++; System.out.println((ok ? "ok   " : "WRONG ") + what); }
    static Object f(Class<?> c, Object o, String n) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); return f.get(o); }
    static void set(Class<?> c, Object o, String n, Object v) throws Exception { Field f = c.getDeclaredField(n); DryRun.U.putObject(o, DryRun.U.objectFieldOffset(f), v); }
    static Object call(Class<?> c, Object o, String n, Class<?>[] t, Object... a) throws Exception { Method m = c.getDeclaredMethod(n, t); m.setAccessible(true); return m.invoke(o, a); }
    public static void main(String[] a) throws Exception {
        SharedConstants(); luck(); shared(); lists(); saves();
        System.out.println("DRYWORLD " + bad + " wrong");
    }
    static void SharedConstants() { net.minecraft.SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    static List<Object> dice() { List<Object> l = new ArrayList<>(); RandomSource r = RandomSource.create(); l.add(r.nextLong()); l.add(RandomSource.createThreadLocalInstance().nextInt()); l.add(RandomSource.createThreadSafe().nextLong()); l.add(RandomSource.createThreadLocalInstance().nextLong()); l.add(Mth.createInsecureUUID(RandomSource.create())); return l; }
    static void luck() throws Exception {
        List<Object> x = dice(), y = dice(); check("other threads keep the game's own dice", !x.equals(y));
        Luck.onServerThread(); long at = (long) call(Luck.class, null, "server", new Class[0]);
        x = dice(); List<Object> more = dice(); call(Luck.class, null, "setServer", new Class[]{long.class}, at); y = dice(); List<Object> more2 = dice();
        check("server luck repeats after a rewind", x.equals(y) && more.equals(more2) && !x.equals(more));
        Thread t = new Thread(() -> {}); Field st = Luck.class.getDeclaredField("serverThread"); st.setAccessible(true); st.set(null, t);
        Luck.onRenderThread(); at = (long) call(Luck.class, null, "client", new Class[0]); x = dice(); call(Luck.class, null, "setClient", new Class[]{long.class}, at); check("your game's luck repeats after a rewind", x.equals(dice()));
        Field rt = Luck.class.getDeclaredField("renderThread"); rt.setAccessible(true); rt.set(null, null);
        List<Object> p = Luck.from(42, DryWorld::dice), q = Luck.from(42, DryWorld::dice); check("a mob read from disk always gets the same luck", p.equals(q));
    }

    static void shared() throws Exception {
        Path dir = Files.createTempDirectory("dry"); MinecraftServer server = (MinecraftServer) DryRun.U.allocateInstance(net.minecraft.client.server.IntegratedServer.class);
        SavedDataStorage st = new SavedDataStorage(dir, net.minecraft.util.datafix.DataFixers.getDataFixer(), RegistryAccess.EMPTY); set(MinecraftServer.class, server, "savedDataStorage", st);
        WeatherData w = st.computeIfAbsent(WeatherData.TYPE); w.setRaining(true); w.setRainTime(777); w.setThunderTime(5);
        RandomSequences seq = st.computeIfAbsent(RandomSequences.TYPE); Identifier zombie = Identifier.withDefaultNamespace("entities/zombie"); seq.get(zombie, 9).nextLong();
        TimerQueue<MinecraftServer> timers = st.computeIfAbsent(TimerQueue.TYPE); timers.schedule("a", 100, new FunctionCallback(Identifier.withDefaultNamespace("a"))); timers.schedule("b", 50, new FunctionCallback(Identifier.withDefaultNamespace("b")));
        GameRuleMap map = st.computeIfAbsent(GameRuleMap.TYPE); GameRules rules = new GameRules(FeatureFlags.DEFAULT_FLAGS, map); rules.set(GameRules.KEEP_INVENTORY, true, null);
        net.minecraft.server.bossevents.CustomBossEvents bars = st.computeIfAbsent(net.minecraft.server.bossevents.CustomBossEvents.TYPE);
        Stopwatches watches = st.computeIfAbsent(Stopwatches.TYPE); set(MinecraftServer.class, server, "stopwatches", watches); Identifier run = Identifier.withDefaultNamespace("run"), other = Identifier.withDefaultNamespace("other"); watches.add(run, new Stopwatch(Stopwatches.currentTime() - 5000, 1000));
        List<SavedData> states = Access.persistentStates(st); check("finds the shared data (" + states.size() + ")", states.size() == 6);
        Constructor<SharedStates> k = SharedStates.class.getDeclaredConstructor(MinecraftServer.class); k.setAccessible(true); SharedStates memory = k.newInstance(server);
        Method read = SharedStates.class.getDeclaredMethod("onStateRead", SavedDataStorage.class, SavedDataType.class, SavedData.class, Object.class); read.setAccessible(true);
        Method back = SharedStates.class.getDeclaredMethod("restore", Copier.Restore.class); back.setAccessible(true);
        Copier.Capture cap = new Copier.Capture(); List<Copier.Node> nodes = states.stream().map(cap::root).toList(); long savedAt = Stopwatches.currentTime(), ran = watches.get(run).elapsedMilliseconds(savedAt);
        for (int round = 0; round < 3; round++) {
            List<Long> rolls = new ArrayList<>(); 
            w.setRaining(false); w.setRainTime(1); rolls.add(seq.get(zombie, 9).nextLong()); rolls.add(seq.get(Identifier.withDefaultNamespace("new"), 9).nextLong()); timers.remove("a"); timers.schedule("c", 3, new FunctionCallback(Identifier.withDefaultNamespace("c"))); rules.set(GameRules.KEEP_INVENTORY, false, null);
            Thread.sleep(25); watches.update(run, x -> new Stopwatch(Stopwatches.currentTime())); if (round == 1) watches.remove(run); watches.add(other, new Stopwatch(0));
            read.invoke(memory, st, WanderingTraderData.TYPE, null, null); st.computeIfAbsent(WanderingTraderData.TYPE);
            Copier.Restore r = new Copier.Restore(); back.invoke(memory, r); for (Copier.Node n : nodes) r.root(n);
            Copier.Diff d = new Copier.Diff(50); Copier.Capture now = new Copier.Capture(); for (int i = 0; i < nodes.size(); i++) d.compare(states.get(i).getClass().getSimpleName(), nodes.get(i), now.root(states.get(i)));
            check("round " + round + ": everything the same again " + d.lines, d.lines.isEmpty() && d.compared > 5);
            check("  weather, rules, timers", w.isRaining() && w.getRainTime() == 777 && rules.get(GameRules.KEEP_INVENTORY) && timers.getEventsIds().equals(Set.of("a", "b")));
            long later = Stopwatches.currentTime(); Access.shiftStopwatches(server, later - savedAt); check("  a stopwatch reads what it did at the save (" + (later - savedAt) + " ms later)", watches.get(run).elapsedMilliseconds(later) == ran && watches.get(run).elapsedMilliseconds(later + 70) == ran + 70 && watches.ids().equals(List.of(run)));
            check("  a list made after the save is gone", st.get(WanderingTraderData.TYPE) == null);
            List<Long> again = List.of(seq.get(zombie, 9).nextLong(), seq.get(Identifier.withDefaultNamespace("new"), 9).nextLong()); check("  loot dice repeat", again.equals(rolls));
            r = new Copier.Restore(); back.invoke(memory, r); for (Copier.Node n : nodes) r.root(n);
        }
        Access.shiftStopwatches(server, -9000); long from = Stopwatches.currentTime(); Access.startStopwatches(server); long to = Stopwatches.currentTime(), since = watches.get(run).elapsedMilliseconds(to) - 1000;
        check("  stopwatches of a reopened world start at what the files say (" + since + " ms after, in " + (to - from) + ")", since <= to - from + 1);
        st.saveAndJoin(); check("  still saves to disk", Files.walk(dir).filter(Files::isRegularFile).count() >= 3);
        try (Stream<Path> s = Files.walk(dir)) { for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); }
    }

    /** The queues of block updates of one chunk and one world. */
    static void lists() throws Exception {
        var ticks = new net.minecraft.world.ticks.LevelTicks<net.minecraft.world.level.block.Block>(p -> true); var pos = new net.minecraft.world.level.ChunkPos(0, 0); var chunk = new net.minecraft.world.ticks.LevelChunkTicks<net.minecraft.world.level.block.Block>(); ticks.addContainer(pos, chunk);
        for (int i = 0; i < 20; i++) ticks.schedule(new net.minecraft.world.ticks.ScheduledTick<>(net.minecraft.world.level.block.Blocks.STONE, new BlockPos(i % 16, 3, i / 2), 10 + i % 5, i));
        Copier.Capture c = new Copier.Capture(); Copier.Node n = c.root(chunk); List<String> a = run(ticks);
        new Copier.Restore().root(n); ticks.removeContainer(pos); ticks.addContainer(pos, chunk); List<String> b = run(ticks); check("block updates run again in the same order (" + a.size() + ")", a.size() == 20 && a.equals(b));
    }
    static List<String> run(net.minecraft.world.ticks.LevelTicks<net.minecraft.world.level.block.Block> t) { List<String> l = new ArrayList<>(); for (long g = 0; g < 30; g++) { long at = g; t.tick(g, 100, (p, b) -> l.add(at + " " + p)); } return l; }

    /** Which saves get deleted on their own, and what's written down about them. */
    static void saves() throws Exception {
        Class<?> c = com.studiobing.retake.Saves.class, k = com.studiobing.retake.Save.class; List<com.studiobing.retake.Save> all = new ArrayList<>(); com.studiobing.retake.Save first = (com.studiobing.retake.Save) call(c, null, "createInitial", new Class[0]);
        check("Initial Join is number 0, first, and called that " + first.title(), first.number == 0 && first.title().equals("retake.saves.initial") && ((List<?>) f(c, null, "all")).getFirst() == first);
        all.add(first); for (int i = 1; i <= 27; i++) all.add(new com.studiobing.retake.Save(i)); all.get(2).name = "Boss fight"; List<Integer> gone = ((List<?>) call(c, null, "tooMany", new Class[]{List.class, k, int.class, java.util.function.Predicate.class}, all, all.get(4), 20, (java.util.function.Predicate<String>) name -> false)).stream().map(x -> ((com.studiobing.retake.Save) x).number).toList();
        check("too many saves: the oldest go, Initial Join, named and starred stay " + gone, gone.equals(List.of(1, 3, 5, 6, 7)));
        Path dir = Files.createTempDirectory("dry"); Class<?> stored = Class.forName("com.studiobing.retake.StoredSaves"); for (com.studiobing.retake.Save x : List.of(first, all.get(1))) { call(stored, null, "writeNotes", new Class[]{k, Path.class}, x, dir); Object notes = ((com.google.gson.Gson) f(stored, null, "GSON")).fromJson(Files.readString(dir.resolve("save.json")), Class.forName("com.studiobing.retake.StoredSaves$Notes")); check("  its notes know whether it's Initial Join", (boolean) f(notes.getClass(), notes, "initial") == (x == first)); }
        Files.delete(dir.resolve("save.json")); Files.delete(dir); ((List<?>) f(c, null, "all")).clear();
    }
}
