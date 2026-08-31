package com.verr1.simlib.core.event;

import com.verr1.simlib.core.radar.RadarTrack;

import java.util.Objects;

/**
 * Fire-control radar or active seeker lock transition. {@link Phase#ACQUIRED} fires when a
 * lock is established on a target that was not locked before, {@link Phase#SWITCHED} when the
 * locked target id changes, and {@link Phase#LOST} when the lock drops (including controller
 * removal). {@code track} carries the current smoothed track for ACQUIRED/SWITCHED and may be
 * null for LOST.
 */
public record RadarLockEvent(
        String worldId,
        long timestampNanos,
        String radarId,
        String targetId,
        String previousTargetId,
        Phase phase,
        RadarTrack track
) implements SimlibEvent {
    public enum Phase { ACQUIRED, SWITCHED, LOST }

    public RadarLockEvent {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(phase, "phase");
    }
}
