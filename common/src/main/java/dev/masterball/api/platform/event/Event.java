package dev.masterball.api.platform.event;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A loader-independent event: shared code registers listeners, the loader module (fabric / neoforge) forwards the
 * loader's own event to every listener through the fire methods of the holder classes ({@link ServerEvents}...).
 */
public final class Event<T> {
    private final List<T> listeners = new CopyOnWriteArrayList<>();

    public void register(T listener) {
        listeners.add(listener);
    }

    /** For the loader modules (fire methods). */
    public List<T> listeners() {
        return listeners;
    }
}
