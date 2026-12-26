package com.studiobing.retake.state;

import com.studiobing.retake.copy.Copier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * What one save remembers about the saved data all dimensions share: the time of day, the weather, game rules, maps,
 * boss bars and so on. The same two lists a {@link WorldJournal} has for each dimension's own.
 */
public final class SharedStates {
    private final SavedDataStorage storage;
    private final Map<SavedDataType<?>, Optional<SavedData>> atSave;
    private final Map<SavedDataType<?>, Object> since = new HashMap<>();

    SharedStates(MinecraftServer server) {
        storage = server.getDataStorage();
        atSave = new HashMap<>(WorldAccess.states(storage));
    }

    /**
     * One was read for the first time ({@code state}), or is about to be made ({@code null}).
     *
     * @param copy of it, if another save already made one
     * @return the copy for the next save
     */
    @Nullable Object onStateRead(SavedDataStorage from, SavedDataType<?> type, @Nullable SavedData state, @Nullable Object copy) {
        return from == storage ? note(atSave, since, type, state, copy) : copy;
    }

    void restore(Copier.Restore restore) {
        putBack(storage, atSave, since, restore);
    }

    static @Nullable Object note(Map<SavedDataType<?>, Optional<SavedData>> atSave, Map<SavedDataType<?>, Object> since,
                                 SavedDataType<?> type, @Nullable SavedData state, @Nullable Object copy) {
        if (atSave.containsKey(type) || since.containsKey(type)) return copy;
        if (copy == null) copy = state == null ? WorldJournal.NONE : new Copier.Capture().root(state);
        since.put(type, copy);
        return copy;
    }

    /** Ones read since the save go back to how they were read, ones made since are gone. */
    static void putBack(SavedDataStorage storage, Map<SavedDataType<?>, Optional<SavedData>> atSave,
                        Map<SavedDataType<?>, Object> since, Copier.Restore restore) {
        Map<SavedDataType<?>, Optional<SavedData>> live = WorldAccess.states(storage);
        live.putAll(atSave);
        for (Map.Entry<SavedDataType<?>, Object> e : since.entrySet()) {
            if (e.getValue() instanceof Copier.Node node) {
                restore.root(node);
                SavedData state = (SavedData) node.target;
                state.setDirty();
                live.put(e.getKey(), Optional.of(state));
            } else {
                live.put(e.getKey(), Optional.empty());
            }
        }
    }
}
