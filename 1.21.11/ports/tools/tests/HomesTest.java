package com.studiobing.retake.state;

import java.util.*;

/**
 * Friends come and go, move things between their bags and a chest, and ride horses, while the host saves and rewinds all over
 * the place. After a rewind everything has to be exactly where it was at the save: nothing twice, nothing gone.
 *
 * <p>The world here is a very small one, but it goes through the same steps as the real one, and {@link Homes} is the real one.
 */
public class HomesTest {
    static int wrong, checks;
    static String now = "";
    static void check(boolean good, String what) { checks++; if (!good && wrong++ < 12) System.out.println("WRONG " + now + ": " + what); }

    /** What someone has. {@code horse} is the one they sit on, or 0. */
    record Has(UUID who, int items, int horse) { }
    /** Like the game's own copies, every one of these is something else, even if it says the same. */
    static final class Snap { final Has has; Snap(Has has) { this.has = has; } }

    static final class World {
        final Map<UUID, Has> in = new LinkedHashMap<>(), files = new HashMap<>();
        final Set<Integer> horses = new TreeSet<>();
        int chest = 1000;
        Has of(UUID who) { return in.getOrDefault(who, files.get(who)); }
    }
    /** @param truth what everyone had, whether the save knows it or not */
    record Save(Homes.Then<Snap> then, Set<Integer> horses, int chest, Map<UUID, Has> truth, Map<UUID, Has> in) { }

    static int rewinds, written;

    static void session(long seed) {
        now = "session " + seed; Random r = new Random(seed);
        World w = new World(); Homes<Snap> homes = new Homes<>(); List<Save> saves = new ArrayList<>();
        UUID host = new UUID(0, 0); List<UUID> friends = new ArrayList<>();
        for (int i = 1; i <= 4; i++) { UUID f = new UUID(0, i); friends.add(f); w.files.put(f, new Has(f, r.nextInt(50), r.nextInt(3) == 0 ? i : 0)); if (w.files.get(f).horse == 0) w.horses.add(i); }
        w.in.put(host, new Has(host, 100, 0));
        for (int step = 0; step < 400; step++) {
            now = "session " + seed + " step " + step;
            UUID f = friends.get(r.nextInt(friends.size())); Has has = w.in.get(f);
            switch (r.nextInt(9)) {
                case 0, 1 -> { // comes or leaves
                    if (has == null) {
                        Has file = w.files.remove(f); w.in.put(f, file); if (file.horse != 0) w.horses.add(file.horse);
                        homes.came(f, new Snap(file), then(saves));
                    } else {
                        homes.left(f, new Snap(has), then(saves));
                        w.files.put(f, has); w.in.remove(f); w.horses.remove(has.horse);
                    }
                }
                case 2, 3, 4 -> { // moves things
                    UUID who = r.nextInt(3) == 0 ? host : f; Has h = w.in.get(who); if (h == null) break;
                    int n = Math.min(r.nextInt(30), r.nextBoolean() ? h.items : 0); if (n == 0) n = -Math.min(w.chest, r.nextInt(30));
                    w.chest += n; w.in.put(who, new Has(who, h.items - n, h.horse));
                }
                case 5 -> { // gets on or off
                    if (has == null) break;
                    if (has.horse != 0) w.in.put(f, new Has(f, has.items, 0));
                    else for (int horse : w.horses) if (w.in.values().stream().noneMatch(h -> h.horse == horse)) { w.in.put(f, new Has(f, has.items, horse)); break; }
                }
                case 6, 7 -> {
                    if (saves.size() > 6) saves.remove(r.nextInt(saves.size()));
                    Map<UUID, Snap> here = new HashMap<>(); w.in.forEach((k, v) -> here.put(k, new Snap(v)));
                    Map<UUID, Has> truth = new HashMap<>(w.files); truth.putAll(w.in);
                    saves.add(new Save(homes.save(here), new TreeSet<>(w.horses), w.chest, truth, new LinkedHashMap<>(w.in)));
                }
                case 8 -> {
                    if (saves.isEmpty()) break;
                    rewind(w, homes, saves.get(r.nextInt(saves.size())), friends);
                    if (r.nextInt(3) == 0) rewind(w, homes, saves.get(r.nextInt(saves.size())), friends);
                }
            }
            int items = w.chest; Map<Integer, Integer> horses = new TreeMap<>(); for (int h : w.horses) horses.merge(h, 1, Integer::sum);
            for (Has h : w.in.values()) { items += h.items; if (h.horse != 0) check(w.horses.contains(h.horse), "someone rides a horse that isn't there"); }
            for (Has h : w.files.values()) { items += h.items; if (h.horse != 0) horses.merge(h.horse, 1, Integer::sum); }
            check(horses.size() == 4 && horses.values().stream().allMatch(n -> n == 1), "horses: " + horses);
            check(items == total(seed), "there are " + items + " things and not " + total(seed));
        }
    }
    static int total(long seed) { Random r = new Random(seed); int all = 1100; for (int i = 0; i < 4; i++) { all += r.nextInt(50); r.nextInt(3); } return all; }
    static List<Homes.Then<Snap>> then(List<Save> saves) { return saves.stream().map(Save::then).toList(); }

    /** The same steps as ServerState.restore. */
    static void rewind(World w, Homes<Snap> homes, Save save, List<UUID> friends) {
        rewinds++;
        List<Snap> here = homes.goBack(save.then, List.copyOf(w.in.keySet()), away -> { written++; w.files.put(away.has.who, away.has); });
        w.chest = save.chest; w.horses.clear(); w.horses.addAll(save.horses);
        for (Snap s : here) { w.in.put(s.has.who, s.has); if (s.has.horse != 0) w.horses.add(s.has.horse); }
        for (Snap s : save.then.all()) if (!w.in.containsKey(s.has.who) && s.has.horse != 0) w.horses.remove(s.has.horse);
        for (UUID f : friends) check(w.of(f).equals(save.truth.get(f)), (w.in.containsKey(f) ? "someone here has " : "someone away has ") + w.of(f) + " instead of " + save.truth.get(f));
        check(w.of(new UUID(0, 0)).equals(save.truth.get(new UUID(0, 0))), "the host has something else");
    }

    public static void main(String[] a) {
        for (int i = 0; i < 4000 && wrong < 100; i++) session(i);
        System.out.println("DRYHOMES " + wrong + " wrong of " + checks + " checks, " + rewinds + " rewinds, " + written + " files put back");
    }
}
