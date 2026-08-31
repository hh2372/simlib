package com.verr1.simlib.core.infrared;

import java.util.Objects;

/**
 * Two-band infrared processing parameters.
 * {@code temperatureProcessing} is retained for source compatibility but no longer chooses
 * a second ship data source; all sources use temperature-derived two-band radiance.
 */
public record IrSensorProfile(
        String id,
        boolean temperatureProcessing,
        IrBand band,
        double detectorNoise,
        double atmosphericAttenuationPerMeter,
        double skyTemperatureKelvin,
        double groundTemperatureKelvin,
        double waterTemperatureKelvin,
        double backgroundScale
) {
    private static final IrSensorProfile LEGACY = new IrSensorProfile(
            "legacy", false, IrBand.LWIR,
            0.0, 0.0, 240.0, 288.0, 285.0, 0.0
    );
    private static final IrSensorProfile BALANCED_LWIR = new IrSensorProfile(
            "gameplay_balanced_lwir", true, IrBand.LWIR,
            2.5e-5, 2.0e-5, 240.0, 288.0, 285.0, 1.0e-3
    );
    private static final IrSensorProfile BALANCED_MWIR = new IrSensorProfile(
            "gameplay_balanced_mwir", true, IrBand.MWIR,
            2.0e-5, 3.0e-5, 240.0, 288.0, 285.0, 8.0e-4
    );

    public IrSensorProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(band, "band");
        if (id.isBlank()) {
            throw new IllegalArgumentException("IR profile id must not be blank");
        }
        detectorNoise = finiteNonNegative(detectorNoise);
        atmosphericAttenuationPerMeter = finiteNonNegative(atmosphericAttenuationPerMeter);
        skyTemperatureKelvin = finiteTemperature(skyTemperatureKelvin, 240.0);
        groundTemperatureKelvin = finiteTemperature(groundTemperatureKelvin, 288.0);
        waterTemperatureKelvin = finiteTemperature(waterTemperatureKelvin, 285.0);
        backgroundScale = finiteNonNegative(backgroundScale);
    }

    public static IrSensorProfile legacy() {
        return LEGACY;
    }

    public static IrSensorProfile gameplayBalancedLwir() {
        return BALANCED_LWIR;
    }

    public static IrSensorProfile gameplayBalancedMwir() {
        return BALANCED_MWIR;
    }

    public double atmosphericTransmission(double rangeMeters) {
        return Math.exp(-atmosphericAttenuationPerMeter * Math.max(0.0, rangeMeters));
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static double finiteTemperature(double value, double fallback) {
        return Double.isFinite(value) ? Math.max(0.0, value) : fallback;
    }
}
