package com.verr1.simlib.core.radar;

import java.util.Objects;

/** One processed range-Doppler cell. Source IDs remain available for simulation/debug consumers. */
public record RadarDetection(
        String detectionId,
        String sourceId,
        RadarDetectionKind kind,
        int rangeBin,
        int dopplerBin,
        double measuredRange,
        double radialVelocity,
        double receivedPower,
        double snr,
        double confidence,
        double angleErrorRadians,
        double signedAzimuthRadians,
        double signedElevationRadians,
        RadarTargetAttributes attributes,
        double jammingPower,
        boolean jammed,
        double rangeGatePullMeters,
        double velocityGatePullMetersPerSecond
) {
    public RadarDetection(
            String detectionId,
            String sourceId,
            RadarDetectionKind kind,
            int rangeBin,
            int dopplerBin,
            double measuredRange,
            double radialVelocity,
            double receivedPower,
            double snr,
            double confidence,
            double angleErrorRadians,
            double signedAzimuthRadians
    ) {
        this(
                detectionId, sourceId, kind, rangeBin, dopplerBin,
                measuredRange, radialVelocity, receivedPower, snr, confidence,
                angleErrorRadians, signedAzimuthRadians, 0.0,
                RadarTargetAttributes.UNKNOWN, 0.0, false, 0.0, 0.0
        );
    }

    public RadarDetection(
            String detectionId,
            String sourceId,
            RadarDetectionKind kind,
            int rangeBin,
            int dopplerBin,
            double measuredRange,
            double radialVelocity,
            double receivedPower,
            double snr,
            double confidence,
            double angleErrorRadians,
            double signedAzimuthRadians,
            double signedElevationRadians
    ) {
        this(
                detectionId, sourceId, kind, rangeBin, dopplerBin,
                measuredRange, radialVelocity, receivedPower, snr, confidence,
                angleErrorRadians, signedAzimuthRadians, signedElevationRadians,
                RadarTargetAttributes.UNKNOWN, 0.0, false, 0.0, 0.0
        );
    }

    public RadarDetection {
        Objects.requireNonNull(detectionId, "detectionId");
        Objects.requireNonNull(kind, "kind");
        rangeBin = Math.max(-1, rangeBin);
        receivedPower = finiteNonNegative(receivedPower);
        snr = finiteNonNegative(snr);
        confidence = clamp01(confidence);
        if (rangeBin < 0) {
            measuredRange = Double.NaN;
        } else if (Double.isFinite(measuredRange)) {
            measuredRange = Math.max(0.0, measuredRange);
        }
        angleErrorRadians = Double.isFinite(angleErrorRadians)
                ? Math.max(0.0, angleErrorRadians) : 0.0;
        signedAzimuthRadians = Double.isFinite(signedAzimuthRadians)
                ? signedAzimuthRadians : 0.0;
        signedElevationRadians = Double.isFinite(signedElevationRadians)
                ? signedElevationRadians : 0.0;
        attributes = attributes == null ? RadarTargetAttributes.UNKNOWN : attributes;
        jammingPower = finiteNonNegative(jammingPower);
        rangeGatePullMeters = finiteNonNegative(rangeGatePullMeters);
        velocityGatePullMetersPerSecond = finiteNonNegative(velocityGatePullMetersPerSecond);
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
