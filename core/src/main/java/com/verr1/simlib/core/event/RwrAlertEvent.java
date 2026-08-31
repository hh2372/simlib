package com.verr1.simlib.core.event;

import com.verr1.simlib.core.radar.RadarRwrAlert;

import java.util.Objects;

/**
 * Marked-receiver RWR alert transition. {@link Phase#RAISED} fires when an emitter newly
 * alerts one antenna (previous evaluation was not ALERTED), {@link Phase#CLEARED} when a
 * previously alerting emitter stops alerting (any other verdict, emitter gone, or receiver
 * removed). Continuous illumination re-evaluates every call without re-firing RAISED, so
 * listeners see edges instead of a per-tick stream. {@code alert} carries the triggering
 * evaluation for RAISED and is null for CLEARED.
 */
public record RwrAlertEvent(
        String worldId,
        long timestampNanos,
        String receiverId,
        String hostEntityId,
        String emitterRadarId,
        Phase phase,
        RadarRwrAlert alert
) implements SimlibEvent {
    public enum Phase { RAISED, CLEARED }

    public RwrAlertEvent {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(receiverId, "receiverId");
        Objects.requireNonNull(emitterRadarId, "emitterRadarId");
        Objects.requireNonNull(phase, "phase");
    }
}
