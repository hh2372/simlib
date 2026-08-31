package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record OmniThermalSource(
        String entityId,
        Vec3d position,
        double radius,
        double temperatureKelvin,
        double maxRange,
        long signalVersion
) {
    public OmniThermalSource {
        Objects.requireNonNull(entityId, "entityId");
        if (entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        Objects.requireNonNull(position, "position");
        radius = Math.max(0.0, radius);
        temperatureKelvin = Double.isFinite(temperatureKelvin)
                ? Math.max(0.0, temperatureKelvin) : 0.0;
        if (!Double.isFinite(maxRange) || maxRange <= 0.0) {
            maxRange = Double.POSITIVE_INFINITY;
        }
        signalVersion = Math.max(0L, signalVersion);
    }
}
