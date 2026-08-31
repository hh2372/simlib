package com.verr1.simlib.core.sensor;


import com.verr1.simlib.core.infrared.InfraredThermalModel;
import java.util.Objects;

/** Lightweight sensor-facing material properties shared by radar and infrared models. */
public record SensorMaterialProfile(
        String id,
        double radarReflectivity,
        double radarSpecularExponent,
        double radarTransmission,
        double mwirEmissivity,
        double lwirEmissivity,
        double infraredTransmission,
        double defaultSurfaceTemperatureKelvin,
        double radarDiffuseFraction
) {
    public static final String DEFAULT_ID = "default";
    public static final String METAL_ID = "metal";
    public static final String ROCK_ID = "rock";
    public static final String SOIL_ID = "soil";
    public static final String VEGETATION_ID = "vegetation";
    public static final String WATER_ID = "water";
    public static final String GLASS_ID = "glass";
    public static final String COMPOSITE_ID = "composite";

    public SensorMaterialProfile(
            String id,
            double radarReflectivity,
            double radarSpecularExponent,
            double radarTransmission,
            double mwirEmissivity,
            double lwirEmissivity,
            double infraredTransmission,
            double defaultSurfaceTemperatureKelvin
    ) {
        this(
                id, radarReflectivity, radarSpecularExponent, radarTransmission,
                mwirEmissivity, lwirEmissivity, infraredTransmission,
                defaultSurfaceTemperatureKelvin, 0.25
        );
    }

    public SensorMaterialProfile(
            String id,
            double radarReflectivity,
            double radarSpecularExponent,
            double radarTransmission,
            double mwirEmissivity,
            double lwirEmissivity,
            double infraredTransmission
    ) {
        this(
                id, radarReflectivity, radarSpecularExponent, radarTransmission,
                mwirEmissivity, lwirEmissivity, infraredTransmission,
                InfraredThermalModel.REFERENCE_GROUND_KELVIN
        );
    }

    public SensorMaterialProfile {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("material id must not be blank");
        }
        radarReflectivity = finiteNonNegative(radarReflectivity, 0.5);
        radarSpecularExponent = finiteNonNegative(radarSpecularExponent, 1.0);
        radarTransmission = clamp01(radarTransmission);
        mwirEmissivity = clamp01(mwirEmissivity);
        lwirEmissivity = clamp01(lwirEmissivity);
        infraredTransmission = clamp01(infraredTransmission);
        defaultSurfaceTemperatureKelvin = finiteTemperature(
                defaultSurfaceTemperatureKelvin,
                InfraredThermalModel.REFERENCE_GROUND_KELVIN
        );
        radarDiffuseFraction = clamp01(radarDiffuseFraction);
    }

    public double radarOpacity() {
        return 1.0 - radarTransmission;
    }

    public double infraredOpacity() {
        return 1.0 - infraredTransmission;
    }

    private static double finiteNonNegative(double value, double fallback) {
        return Double.isFinite(value) && value >= 0.0 ? value : fallback;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }

    private static double finiteTemperature(double value, double fallback) {
        return Double.isFinite(value) && value > 0.0 ? value : fallback;
    }
}
