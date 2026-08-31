package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** Generic flare-like thermal source. */
public record IrDecoySource(
        String sourceId,
        Vec3d position,
        Vec3d velocity,
        double radius,
        double initialTemperatureKelvin,
        double ambientTemperatureKelvin,
        double radiatingArea,
        double ageSeconds,
        double lifetimeSeconds,
        long version
) {
    public IrDecoySource {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(position, "position");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
        radius = finiteNonNegative(radius);
        initialTemperatureKelvin = finiteNonNegative(initialTemperatureKelvin);
        ambientTemperatureKelvin = finiteNonNegative(ambientTemperatureKelvin);
        radiatingArea = finiteNonNegative(radiatingArea);
        ageSeconds = finiteNonNegative(ageSeconds);
        lifetimeSeconds = Math.max(1.0e-6, finiteNonNegative(lifetimeSeconds));
    }

    public boolean active() {
        return ageSeconds < lifetimeSeconds && radiatingArea > 0.0;
    }

    public double lifeFraction() {
        return Math.max(0.0, Math.min(1.0, 1.0 - ageSeconds / lifetimeSeconds));
    }

    public double effectiveTemperatureKelvin() {
        double life = lifeFraction();
        return ambientTemperatureKelvin
                + (initialTemperatureKelvin - ambientTemperatureKelvin) * life * life;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
