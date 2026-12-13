package com.verr1.simlib.core.sensor;

/** Completeness metadata that prevents a hard ray budget from looking like a negative detection. */
public record SensorMeasurementQuality(
        boolean budgetExhausted,
        double sampledCoverage,
        double confidence,
        int raysUsed,
        int rayLimit,
        boolean terrainComplete
) {
    public SensorMeasurementQuality(boolean budgetExhausted, double sampledCoverage, double confidence, int raysUsed, int rayLimit) {
        this(budgetExhausted, sampledCoverage, confidence, raysUsed, rayLimit, true);
    }

    public SensorMeasurementQuality {
        sampledCoverage = clamp01(sampledCoverage);
        confidence = clamp01(confidence);
        raysUsed = Math.max(0, raysUsed);
        rayLimit = Math.max(raysUsed, rayLimit);
    }

    public static SensorMeasurementQuality complete(int raysUsed, int rayLimit) {
        return new SensorMeasurementQuality(false, 1.0, 1.0, raysUsed, rayLimit);
    }

    public static SensorMeasurementQuality legacy(int raysUsed) {
        return complete(raysUsed, raysUsed);
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
