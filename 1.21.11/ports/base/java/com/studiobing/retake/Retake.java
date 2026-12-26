package com.studiobing.retake;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Retake: save a moment, rewind to it, and carry on so smoothly nobody watching a recording can tell.
 *
 * <p>This much of it is the same everywhere. A game adds its keys, its menu and its own half of every save (see
 * {@link RetakeClient}). On a server there's only the world, and everyone in it is a friend (see {@link OnServer}).
 */
public final class Retake implements ModInitializer {
    public static final String ID = "retake";
    public static final Logger LOG = LoggerFactory.getLogger("Retake");

    @Override
    public void onInitialize() {
        Door.prepare();
        Wire.prepare();
        RetakeCommand.prepare();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            Side.here.opened(server);
            StoredSaves.opened(server);
        });
    }
}
