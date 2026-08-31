package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * One uplink message on the shared fire-control data link ("information platform"): a
 * fire-control radar's freshest single-target track, broadcast for missile data
 * terminals. The missile tunes in by target id and reads the world-space
 * position/velocity with the publishing radar's identity and the track's quality —
 * exactly the same data chain a cooperative fire-control network provides, while the
 * guidance law itself stays with the missile.
 */
public record DataLinkMessage(
        String radarId,
        String targetId,
        Vec3d position,
        Vec3d velocity,
        double quality,
        long timestampNanos
) {
    public DataLinkMessage {
        if (radarId == null || radarId.isBlank()) {
            throw new IllegalArgumentException("radarId must not be blank");
        }
        if (targetId == null || targetId.isBlank()) {
            throw new IllegalArgumentException("targetId must not be blank");
        }
        Objects.requireNonNull(position, "position");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
        quality = Double.isFinite(quality)
                ? Math.max(0.0, Math.min(1.0, quality))
                : 0.0;
    }

    /** Age of this report relative to {@code nowNanos} (never negative). */
    public long ageNanos(long nowNanos) {
        return Math.max(0L, nowNanos - timestampNanos);
    }

    /**
     * Extrapolates the reported position to {@code nowNanos} along the reported
     * velocity. Receivers use it to bridge the gap between uplink updates instead of
     * steering toward a stale fix.
     */
    public Vec3d extrapolatedPosition(long nowNanos) {
        long age = ageNanos(nowNanos);
        if (age == 0L) {
            return position;
        }
        double seconds = age * 1.0e-9;
        return new Vec3d(
                position.x() + velocity.x() * seconds,
                position.y() + velocity.y() * seconds,
                position.z() + velocity.z() * seconds
        );
    }
}
