package com.verr1.simlib.neoforge;

import com.verr1.simlib.core.event.SimlibEvent;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Platform-side listener registry for core world events. Core queues events on each world's
 * {@code SimlibEventBus}; the NeoForge server tick (Post) drains every world's bus and
 * dispatches here, so all listeners are guaranteed to run on the <b>server main thread at a
 * tick boundary</b>, with no core locks held — safe for sounds, particles, scoreboards and
 * other Minecraft API calls.
 *
 * <p>Two registration scopes:</p>
 * <ul>
 *   <li>{@link #register} — <b>persistent</b>: survives server stop/start cycles in the same
 *   JVM. This is the right choice for mod-init registration; a single-player world
 *   exit/rejoin no longer silently drops the listener.</li>
 *   <li>{@link #registerSession} — <b>session-scoped</b>: removed automatically when the
 *   server stops. Use for listeners that capture per-save state.</li>
 * </ul>
 *
 * <p>Usage: {@code SimlibEvents.register(RadarLockEvent.class, e -> ...)}.</p>
 */
public final class SimlibEvents {
    private static final List<Entry> PERSISTENT_LISTENERS = new CopyOnWriteArrayList<>();
    private static final List<Entry> SESSION_LISTENERS = new CopyOnWriteArrayList<>();

    private SimlibEvents() {
    }

    private record Entry(Class<? extends SimlibEvent> type, Consumer<SimlibEvent> listener) {
    }

    /**
     * Registers a typed listener that survives server restarts in this JVM; returns a
     * handle that unregisters it when closed.
     */
    public static <E extends SimlibEvent> AutoCloseable register(
            Class<E> type,
            Consumer<E> listener
    ) {
        return add(PERSISTENT_LISTENERS, type, listener);
    }

    /**
     * Registers a typed listener bound to the current server session. It is removed
     * automatically on server stop; the returned handle unregisters it earlier.
     */
    public static <E extends SimlibEvent> AutoCloseable registerSession(
            Class<E> type,
            Consumer<E> listener
    ) {
        return add(SESSION_LISTENERS, type, listener);
    }

    private static <E extends SimlibEvent> AutoCloseable add(
            List<Entry> listeners,
            Class<E> type,
            Consumer<E> listener
    ) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(listener, "listener");
        @SuppressWarnings("unchecked")
        Consumer<SimlibEvent> erased = (Consumer<SimlibEvent>) listener;
        Entry entry = new Entry(type, erased);
        listeners.add(entry);
        return () -> listeners.remove(entry);
    }

    /** Called from the server tick after every world's bus is drained. */
    public static void dispatch(SimlibEvent event) {
        for (Entry entry : PERSISTENT_LISTENERS) {
            if (entry.type().isInstance(event)) {
                entry.listener().accept(event);
            }
        }
        for (Entry entry : SESSION_LISTENERS) {
            if (entry.type().isInstance(event)) {
                entry.listener().accept(event);
            }
        }
    }

    /** Drops session-scoped listeners (server stop); persistent registrations survive. */
    public static void clearSession() {
        SESSION_LISTENERS.clear();
    }

    /** Drops ALL listeners, persistent and session-scoped (tests / manual reset). */
    public static void clear() {
        PERSISTENT_LISTENERS.clear();
        SESSION_LISTENERS.clear();
    }
}
