package com.verr1.simlib.core.debug.guidance;

/**
 * Parameters for the IR seeker's dynamically adapting relative-temperature baseline.
 *
 * <p>The detection domain is the contrast matrix {@code radiance - background}. A
 * frame-level lower quantile ({@code backgroundQuantile}) and a robust MAD scale are
 * smoothed over time with state-dependent rates, so the floor follows the scene instead
 * of a fixed ground temperature. A physical floor is derived separately from the
 * background matrix: the hottest background reference plus {@code deltaTemperatureKelvin},
 * converted to band radiance.</p>
 *
 * <p>Note on the physical floor: terrain pixels always have {@code radiance == background}
 * in the engine's contrast matrix (terrain can never seed a blob), so a large
 * temperature gate here cannot create terrain false alarms either way; it only
 * suppresses REAL far targets, whose extended-source deposits are diluted by their
 * shrinking pixel coverage and would never clear a full-pixel "background + 8K"
 * equivalent. The default is therefore a pure sensitivity floor (1 K), leaving scene
 * adaptation to the frame-level quantile/MAD floor.</p>
 */
public record AdaptiveIrBaseline(
        double backgroundQuantile,
        double bodySigmaK,
        double seedSigmaK,
        double deltaTemperatureKelvin,
        double searchAdaptationRate,
        double acquireAdaptationRate,
        double trackAdaptationRate,
        double lostAdaptationRate,
        int acquireFrames,
        int loseFrames,
        int minExtendedPixels,
        double localSaliencySigmaK
) {
    public AdaptiveIrBaseline {
        backgroundQuantile = Double.isFinite(backgroundQuantile)
                ? Math.max(0.05, Math.min(0.50, backgroundQuantile)) : 0.20;
        bodySigmaK = finitePositive(bodySigmaK, 3.0);
        seedSigmaK = finitePositive(seedSigmaK, 5.0);
        deltaTemperatureKelvin = finitePositive(deltaTemperatureKelvin, 8.0);
        searchAdaptationRate = finiteRate(searchAdaptationRate, 0.30);
        acquireAdaptationRate = finiteRate(acquireAdaptationRate, 0.10);
        trackAdaptationRate = finiteRate(trackAdaptationRate, 0.0);
        lostAdaptationRate = finiteRate(lostAdaptationRate, 0.05);
        acquireFrames = Math.max(1, Math.min(60, acquireFrames));
        loseFrames = Math.max(1, Math.min(60, loseFrames));
        minExtendedPixels = Math.max(1, Math.min(4096, minExtendedPixels));
        localSaliencySigmaK = finitePositive(localSaliencySigmaK, 2.0);
    }

    /** Default scene-adaptive baseline: P20 contrast, 3σ body / 5σ seed, 1K sensitivity floor. */
    public static AdaptiveIrBaseline defaults() {
        return new AdaptiveIrBaseline(
                0.20, 3.0, 5.0, 1.0,
                0.30, 0.10, 0.0, 0.05,
                1, 3, 4, 2.0
        );
    }

    private static double finitePositive(double value, double fallback) {
        return Double.isFinite(value) && value > 0.0 ? value : fallback;
    }

    private static double finiteRate(double value, double fallback) {
        if (!Double.isFinite(value)) {
            return fallback;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
