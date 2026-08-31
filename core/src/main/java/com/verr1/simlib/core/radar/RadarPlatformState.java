package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** Authoritative game state of the platform carrying a radar. */
public record RadarPlatformState(
        String radarId,
        String sourceEntityId,
        Vec3d origin,
        Vec3d forward,
        Vec3d up,
        Vec3d velocity,
        long timestampNanos,
        long noiseEpoch
) {
    public RadarPlatformState {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
    }
}
