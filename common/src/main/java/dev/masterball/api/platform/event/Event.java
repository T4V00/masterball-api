package dev.masterball.api.platform.event;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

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

    /**
     * 0.4.0: calls every listener, each one inside its own try/catch: a listener that throws is logged (ERROR, with the
     * event name and the listener's class, which names the mod) and the remaining listeners still run. Used where one
     * broken listener must never crash the game or skip the others (e.g. {@link ClientEvents#DISCONNECT}).
     *
     * @return how many listeners threw
     */
    public int fireSafely(String eventName, Consumer<T> call) {
        int failed = 0;
        for (T l : listeners) {
            try {
                call.accept(l);
            } catch (VirtualMachineError e) {
                throw e; // out of memory etc.: not a listener bug, let the game handle it
            } catch (Throwable t) {
                failed++;
                dev.masterball.api.MasterballApi.LOGGER.error("A {} listener failed ({}); the other listeners still run",
                        eventName, l.getClass().getName(), t);
            }
        }
        return failed;
    }
}
