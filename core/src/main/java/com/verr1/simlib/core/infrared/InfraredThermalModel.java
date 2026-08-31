package com.verr1.simlib.core.infrared;

/** Shared temperature scale for ships, generic entities, decoys and the environment. */
public final class InfraredThermalModel {
    public static final double REFERENCE_GROUND_KELVIN = 288.0;
    public static final double BLOCK_BASE_KELVIN = 293.15;
    public static final double KELVIN_PER_LIGHT_LEVEL = 25.0;

    private InfraredThermalModel() {
    }

    /** Gameplay block temperature used by the Minecraft ship adapter. */
    public static double blockLightToKelvin(int lightEmission) {
        return BLOCK_BASE_KELVIN + Math.max(0, lightEmission) * KELVIN_PER_LIGHT_LEVEL;
    }

    public static double relativeRadiance(double temperatureKelvin, IrBand band) {
        return InfraredRadianceLut.relativeRadiance(temperatureKelvin, band);
    }

    public static double positiveContrast(
            double temperatureKelvin,
            double referenceTemperatureKelvin,
            IrBand band
    ) {
        return Math.max(0.0,
                relativeRadiance(temperatureKelvin, band)
                        - relativeRadiance(referenceTemperatureKelvin, band));
    }

    /** Converts normalized radiance into the display/sensor scale used by a profile. */
    public static double signalScale(IrSensorProfile profile) {
        return profile.backgroundScale() > 0.0 ? profile.backgroundScale() : 1.0;
    }

    /** Profile-independent LWIR contrast used only for target ranking and visibility weighting. */
    public static float thermalSignal(double temperatureKelvin, double radiatingArea) {
        double signal = positiveContrast(
                temperatureKelvin, REFERENCE_GROUND_KELVIN, IrBand.LWIR
        ) * Math.max(0.0, radiatingArea);
        return !Double.isFinite(signal) || signal <= 0.0
                ? 0.0f
                : (float) Math.min(Float.MAX_VALUE, signal);
    }

    public static double scaleTemperatureContrast(double temperatureKelvin, double factor) {
        return REFERENCE_GROUND_KELVIN
                + (temperatureKelvin - REFERENCE_GROUND_KELVIN) * Math.max(0.0, factor);
    }
}
