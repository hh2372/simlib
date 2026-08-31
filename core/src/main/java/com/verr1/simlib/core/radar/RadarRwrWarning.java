package com.verr1.simlib.core.radar;

import java.util.Objects;

/** One RWR alert for an emitter illuminating the receiver. */
public record RadarRwrWarning(
        String radarId,
        double estimatedRangeMeters,
        double azimuthRadians,
        double elevationRadians,
        double threatLevel,
        RadarOperatingMode operatingMode,
        boolean lockSignal,
        long timestampNanos
) {
    public RadarRwrWarning {
        Objects.requireNonNull(radarId, "radarId");
        estimatedRangeMeters = Double.isFinite(estimatedRangeMeters)
                ? Math.max(0.0, estimatedRangeMeters) : Double.NaN;
        azimuthRadians = Double.isFinite(azimuthRadians) ? azimuthRadians : 0.0;
        elevationRadians = Double.isFinite(elevationRadians) ? elevationRadians : 0.0;
        threatLevel = Double.isFinite(threatLevel)
                ? Math.max(0.0, Math.min(1.0, threatLevel)) : 0.0;
        operatingMode = operatingMode == null ? RadarOperatingMode.SRC : operatingMode;
        timestampNanos = Math.max(0L, timestampNanos);
    }
}
