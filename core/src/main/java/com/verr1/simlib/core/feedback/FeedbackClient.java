package com.verr1.simlib.core.feedback;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Client-init registrations. A missing add-on is harmless, and bytes are never executed by SimLib. */
public final class FeedbackClient {
    private FeedbackClient() {}
    private static final ConcurrentHashMap<String, Consumer<FeedbackEvent>> HANDLERS = new ConcurrentHashMap<>();

    public static AutoCloseable register(String type, Consumer<FeedbackEvent> listener) {
        FeedbackEvent.checkKey(type);
        Objects.requireNonNull(listener);
        if (HANDLERS.putIfAbsent(type, listener) != null)
            throw new IllegalStateException("Duplicate client feedback type " + type);
        return () -> HANDLERS.remove(type, listener);
    }

    public static AutoCloseable registerBytes(String type, Consumer<byte[]> listener) {
        Objects.requireNonNull(listener);
        return register(type, event -> listener.accept(event.payload()));
    }

    public static boolean supports(String type) { return HANDLERS.containsKey(type); }

    /** Already validated batch item, dispatched on the client thread. */
    public static boolean dispatch(FeedbackEvent event) {
        var listener = HANDLERS.get(event.type());
        if (listener == null) return false;
        listener.accept(event);
        return true;
    }
}
