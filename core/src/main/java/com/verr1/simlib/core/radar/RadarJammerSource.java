package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** Active ECM source that raises the noise floor and drags range/velocity gates. */
public record RadarJammerSource(
        String sourceId,
        Vec3d position,
        Vec3d velocity,
        double effectivePower,
        double jammerRadius,
        double rangeGatePullMetersPerSecond,
        double velocityGatePullMetersPerSecondSquared,
        boolean active,
        long version
) {
    public RadarJammerSource {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(position, "position");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
        effectivePower = Double.isFinite(effectivePower)
                ? Math.max(0.0, effectivePower) : 0.0;
        jammerRadius = Double.isFinite(jammerRadius)
                ? Math.max(0.1, jammerRadius) : 10.0;
        rangeGatePullMetersPerSecond = Double.isFinite(rangeGatePullMetersPerSecond)
                ? Math.max(0.0, rangeGatePullMetersPerSecond) : 0.0;
        velocityGatePullMetersPerSecondSquared =
                Double.isFinite(velocityGatePullMetersPerSecondSquared)
                        ? Math.max(0.0, velocityGatePullMetersPerSecondSquared) : 0.0;
    }

    public boolean active() {
        return active && effectivePower > 0.0;
    }
}
