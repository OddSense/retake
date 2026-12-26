package com.studiobing.retake.state;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * What every friend had at every save, whether they were in the world or not.
 *
 * <p>Friends come and go, and what they carry goes with them: into their own file when they leave, and out of it when
 * they're back. A rewind that only put the world back would leave that file as it is. Then whatever they took along since
 * the save would be there twice, and whatever they left behind would be gone for good. So a save knows about everyone, and
 * a rewind puts the files of whoever isn't here back too.
 *
 * <p>A friend nobody has seen since the world was opened is a blank. Their file hasn't changed though, so how they are when
 * they first come in is how they were at every save until then.
 *
 * @param <T> a friend at one moment. The same one means nothing has changed
 */
final class Homes<T> {
    /** What the files say right now, for everyone who was here since the world was opened and isn't anymore. */
    private final Map<UUID, T> files = new ConcurrentHashMap<>();

    /** Everyone at one save. */
    static final class Then<T> {
        /** Whoever was in the world. */
        final Map<UUID, T> here;
        private final Map<UUID, T> away;

        private Then(Map<UUID, T> here, Map<UUID, T> away) {
            this.here = here;
            this.away = away;
        }

        List<T> all() {
            List<T> all = new ArrayList<>(here.values());
            all.addAll(away.values());
            return all;
        }

        @Nullable T of(UUID friend) {
            T then = here.get(friend);
            return then != null ? then : away.get(friend);
        }
    }

    Then<T> save(Map<UUID, T> here) {
        Map<UUID, T> away = new HashMap<>(files);
        away.keySet().removeAll(here.keySet());
        return new Then<>(here, away);
    }

    /** What the file of someone who's coming in says, or null if they weren't here before. */
    @Nullable T file(UUID friend) {
        return files.get(friend);
    }

    void came(UUID friend, T now, Collection<Then<T>> saves) {
        files.remove(friend);
        for (Then<T> save : saves) if (save.of(friend) == null) save.away.put(friend, now);
    }

    void left(UUID friend, T now, Collection<Then<T>> saves) {
        came(friend, now, saves);
        files.put(friend, now);
    }

    /**
     * Goes back to a save.
     *
     * @param write puts someone's file back
     * @return how whoever is here has to be now
     */
    List<T> goBack(Then<T> save, Collection<UUID> here, Consumer<T> write) {
        Predicate<UUID> gone = friend -> !here.contains(friend);
        for (Map<UUID, T> all : List.of(save.here, save.away)) {
            all.forEach((friend, then) -> {
                if (gone.test(friend) && files.put(friend, then) != then) write.accept(then);
            });
        }
        List<T> back = new ArrayList<>();
        for (UUID friend : here) {
            T then = save.of(friend);
            if (then != null) back.add(then);
        }
        return back;
    }

    void clear() {
        files.clear();
    }
}
