package com.verr1.simlib.core.radar;

/**
 * Continuous radar scattering primitives shared by the query engine. Pure functions,
 * kept separate from the engine so the model can be unit-tested without a world.
 */
public final class RadarScattering {
    private static final double EPSILON = 1.0e-9;
    private static final double MIN_FRESNEL_R0 = 0.02;
    private static final double FRESNEL_SCHLICK_POWER = 5.0;
    private static final double MAX_TWO_PATH_POWER_FACTOR = 16.0;

    private RadarScattering() {
    }

    /**
     * Monostatic flat-face RCS modifier: a diffuse base lobe plus a narrow specular
     * lobe, with a Schlick-style Fresnel boost toward grazing incidence. Returns 1.0
     * at normal incidence so legacy behavior is preserved there.
     */
    public static double aspectLobe(
            double facing,
            double specularExponent,
            double diffuseFraction,
            double reflectivity
    ) {
        double clampedFacing = clamp(facing, 0.0, 1.0);
        double diffuse = clamp(diffuseFraction, 0.0, 1.0);
        double exponent = Math.max(1.0, specularExponent);
        double lobe = diffuse * clampedFacing
                + (1.0 - diffuse) * Math.pow(clampedFacing, exponent);
        double r0 = clamp(reflectivity, MIN_FRESNEL_R0, 1.0);
        double fresnel = r0 + (1.0 - r0)
                * Math.pow(1.0 - clampedFacing, FRESNEL_SCHLICK_POWER);
        return lobe * (fresnel / r0);
    }

    /**
     * Flat-earth two-path propagation power factor. The direct and sea/terrain
     * image paths interfere; near the surface and at long range the lobes wash out
     * and the factor blends back to free space. 1.0 means no terrain effect.
     */
    public static double twoPathFactor(
            double radarHeightMeters,
            double targetHeightMeters,
            double rangeMeters,
            double wavelengthMeters,
            double surfaceReflectivity
    ) {
        if (radarHeightMeters <= 0.0 || targetHeightMeters <= 0.0
                || rangeMeters <= EPSILON || wavelengthMeters <= EPSILON) {
            return 1.0;
        }
        double pathDifference = 2.0 * radarHeightMeters * targetHeightMeters / rangeMeters;
        double phase = 2.0 * Math.PI * pathDifference / wavelengthMeters;
        double gamma = -Math.sqrt(clamp(surfaceReflectivity, 0.0, 1.0));
        double field = Math.sqrt(Math.max(0.0,
                1.0 + gamma * gamma + 2.0 * gamma * Math.cos(phase)));
        double criticalRange = 4.0 * Math.PI * radarHeightMeters * targetHeightMeters
                / wavelengthMeters;
        double coherence = clamp(criticalRange / rangeMeters, 0.0, 1.0);
        double effectiveField = 1.0 + coherence * (field - 1.0);
        double power = effectiveField * effectiveField;
        return clamp(power * power, 0.0, MAX_TWO_PATH_POWER_FACTOR);
    }

    /**
     * Clutter leak into a target detection sharing the clutter region: full power in
     * the same range cell, a quarter one cell away, nothing further. Slow targets
     * inside the Doppler notch see the full leak; fast targets only the MTI residue.
     */
    public static double clutterLeak(int rangeBinDelta, boolean targetInsideNotch, double notchAttenuation) {
        double binLeak = rangeBinDelta == 0 ? 1.0 : rangeBinDelta == 1 ? 0.25 : 0.0;
        if (binLeak <= 0.0) {
            return 0.0;
        }
        double dopplerLeak = targetInsideNotch ? 1.0 : clamp(notchAttenuation, 0.0, 1.0);
        return binLeak * dopplerLeak;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
