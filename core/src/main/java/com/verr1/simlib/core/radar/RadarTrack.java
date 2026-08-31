package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Target-centric gameplay radar track. The target ID intentionally remains tied to
 * the simulation entity; measured values carry radar latency and smoothing without
 * requiring plot association or reflection-point reconstruction.
 */
public record RadarTrack(
        String radarId,
        String targetId,
        RadarDetectionKind kind,
        double measuredRange,
        double radialVelocity,
        double signedAzimuthRadians,
        double signedElevationRadians,
        double snr,
        double confidence,
        long lastSeenNanos,
        long ageNanos,
        boolean coasting,
        RadarTargetAttributes attributes
) {
    public RadarTrack(
            String radarId,
            String targetId,
            RadarDetectionKind kind,
            double measuredRange,
            double radialVelocity,
            double signedAzimuthRadians,
            double signedElevationRadians,
            double snr,
            double confidence,
            long lastSeenNanos,
            long ageNanos,
            boolean coasting
    ) {
        this(
                radarId, targetId, kind, measuredRange, radialVelocity,
                signedAzimuthRadians, signedElevationRadians,
                snr, confidence, lastSeenNanos, ageNanos, coasting,
                RadarTargetAttributes.UNKNOWN
        );
    }

    public RadarTrack {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(kind, "kind");
        if (Double.isFinite(measuredRange)) {
            measuredRange = Math.max(0.0, measuredRange);
        }
        signedAzimuthRadians = finiteOrZero(signedAzimuthRadians);
        signedElevationRadians = finiteOrZero(signedElevationRadians);
        snr = finiteNonNegative(snr);
        confidence = clamp01(confidence);
        ageNanos = Math.max(0L, ageNanos);
        attributes = attributes == null ? RadarTargetAttributes.UNKNOWN : attributes;
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
