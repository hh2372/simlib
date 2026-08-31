package com.verr1.simlib.core.radar;

/**
 * Shared medium-fidelity radar power equations. Numerical rays sample an illuminated
 * cell; they do not divide the transmitted pulse power between themselves.
 */
public final class RadarPowerModel {
    private static final double RADAR_DENOMINATOR = Math.pow(4.0 * Math.PI, 3.0);

    private RadarPowerModel() {
    }

    public static double monostaticReceivedPower(
            RadarQuery query,
            double crossSection,
            double beamWeight,
            double range
    ) {
        double distance = Math.max(1.0, finiteNonNegative(range));
        double distanceFourth = distance * distance * distance * distance;
        return query.transmitPower()
                * query.transmitGain()
                * query.receiveGain()
                * query.wavelength()
                * query.wavelength()
                * finiteNonNegative(crossSection)
                * finiteNonNegative(beamWeight)
                / (RADAR_DENOMINATOR * distanceFourth);
    }

    /**
     * Surface clutter cross-section represented by one angular/range sample.
     * The illuminated cross-range footprint grows with distance, which prevents
     * distant distributed clutter from being treated like a fixed-size point target.
     */
    public static double clutterCrossSection(
            RadarSensorProfile profile,
            double radarReflectivity,
            double range,
            double angularCellWidthRadians,
            double grazingCosine
    ) {
        double rangeResolution = profile.rangeResolutionMeters();
        if (!Double.isFinite(rangeResolution) || rangeResolution <= 0.0) {
            rangeResolution = Math.max(1.0, finiteNonNegative(range) * 0.02);
        }
        double crossRange = Math.max(
                1.0,
                finiteNonNegative(range) * Math.max(1.0e-3, finiteNonNegative(angularCellWidthRadians))
        );
        double slantDepth = rangeResolution / Math.max(0.15, finiteNonNegative(grazingCosine));
        return crossRange
                * slantDepth
                * finiteNonNegative(radarReflectivity)
                * profile.clutterPowerScale();
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
