package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** Generic chaff/cloud radar source. Consumers advance age or replace it each simulation tick. */
public record RadarDecoySource(
        String sourceId,
        Vec3d position,
        Vec3d velocity,
        double radius,
        double initialCrossSection,
        double velocitySpreadMetersPerSecond,
        double ageSeconds,
        double lifetimeSeconds,
        long version
) {
    public RadarDecoySource {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(position, "position");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
        radius = finiteNonNegative(radius);
        initialCrossSection = finiteNonNegative(initialCrossSection);
        velocitySpreadMetersPerSecond = finiteNonNegative(velocitySpreadMetersPerSecond);
        ageSeconds = finiteNonNegative(ageSeconds);
        lifetimeSeconds = Math.max(1.0e-6, finiteNonNegative(lifetimeSeconds));
    }

    public boolean active() {
        return ageSeconds < lifetimeSeconds && effectiveCrossSection() > 0.0;
    }

    public double lifeFraction() {
        return Math.max(0.0, Math.min(1.0, 1.0 - ageSeconds / lifetimeSeconds));
    }

    public double effectiveCrossSection() {
        double life = lifeFraction();
        return initialCrossSection * life * life;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
