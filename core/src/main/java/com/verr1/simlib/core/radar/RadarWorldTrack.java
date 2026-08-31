package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * One world-coordinate track file shared by all radar controllers. The target ID is the
 * association key; measurements are fused by latest observation plus a short coast window.
 */
public record RadarWorldTrack(
        String targetId,
        Vec3d position,
        Vec3d velocity,
        RadarTargetAttributes attributes,
        String lastRadarId,
        long firstSeenNanos,
        long lastSeenNanos,
        double confidence,
        boolean coasting
) {
    public RadarWorldTrack {
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(position, "position");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
        attributes = attributes == null ? RadarTargetAttributes.UNKNOWN : attributes;
        confidence = Double.isFinite(confidence)
                ? Math.max(0.0, Math.min(1.0, confidence)) : 0.0;
    }
}
