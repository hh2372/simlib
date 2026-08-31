package com.verr1.simlib.core.event;

/**
 * Immutable world event emitted by core at domain state transitions (lock acquired/lost,
 * RWR alert raised/cleared, weapon settled). Events are captured synchronously at the
 * transition point and queued on the world's {@link SimlibEventBus}; the platform layer
 * drains the bus on the game main thread (tick boundary) and dispatches to listeners, so
 * core never calls downstream code directly and never blocks its worker/query threads.
 */
public interface SimlibEvent {
    /** World the event belongs to. */
    String worldId();

    /** Clock timestamp of the transition, in the same clock domain the caller used. */
    long timestampNanos();
}
