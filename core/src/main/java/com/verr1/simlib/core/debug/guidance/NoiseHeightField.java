package com.verr1.simlib.core.debug.guidance;

/**
 * Deterministic multi-octave value noise heightfield for the guidance range sea scene.
 * Values below the island threshold stay under water (a depth-varying sea floor); values
 * above raise islands and hills, so terrain occlusion becomes a real guidance variable.
 *
 * <p>Raw fbm only reaches roughly [0.13, 0.87] over an 8 km domain, which would cap the
 * realized relief near ±37 cells around sea level. The raw value is therefore pushed away
 * from 0.5 with a fixed contrast expansion before the threshold/depth/amplitude mapping,
 * so the domain actually saturates both extremes: sea floor reaches {@code seaLevel-
 * maxDepth} and island tops reach {@code seaLevel+islandAmplitude} (±50 cells by
 * default). The mapping stays a pure deterministic function of (x, z, seed).
 */
public final class NoiseHeightField implements GuidanceHeightModel {
    /** Contrast expansion applied to raw fbm before thresholding (see class doc). */
    public static final double CONTRAST = 2.3;
    private final long seed;
    private final double seaLevel;
    private final double islandThreshold;
    private final double islandAmplitude;
    private final double baseScale;
    private final int octaves;
    private final double maxDepth;

    public NoiseHeightField(
            long seed,
            double seaLevel,
            double islandThreshold,
            double islandAmplitude,
            double baseScale,
            int octaves
    ) {
        this(seed, seaLevel, islandThreshold, islandAmplitude, baseScale, octaves, 50.0);
    }

    public NoiseHeightField(
            long seed,
            double seaLevel,
            double islandThreshold,
            double islandAmplitude,
            double baseScale,
            int octaves,
            double maxDepth
    ) {
        this.seed = seed;
        this.seaLevel = Double.isFinite(seaLevel) ? seaLevel : 64.0;
        this.islandThreshold = clamp01(Double.isFinite(islandThreshold) ? islandThreshold : 0.62);
        this.islandAmplitude = Double.isFinite(islandAmplitude) && islandAmplitude > 0.0
                ? islandAmplitude : 50.0;
        this.baseScale = Double.isFinite(baseScale) && baseScale > 0.0 ? baseScale : 420.0;
        this.octaves = Math.max(1, Math.min(6, octaves));
        this.maxDepth = Double.isFinite(maxDepth) && maxDepth > 4.0 ? maxDepth : 50.0;
    }

    public double seaLevel() {
        return seaLevel;
    }

    /** Solid terrain top elevation at (x, z); sea areas return a depth-varying sea floor. */
    @Override
    public double terrainHeight(double x, double z) {
        double noise = shaped(x, z);
        if (noise <= islandThreshold) {
            // Depth ramps from shallow (coast) down to seaLevel-maxDepth (deep channels).
            double depthFraction = (islandThreshold - noise) / Math.max(1.0e-9, islandThreshold);
            return seaLevel - 4.0 - depthFraction * (maxDepth - 4.0);
        }
        double fraction = (noise - islandThreshold) / Math.max(1.0e-9, 1.0 - islandThreshold);
        return Math.min(seaLevel + islandAmplitude, seaLevel + fraction * islandAmplitude);
    }

    @Override
    public boolean isLand(double x, double z) {
        return shaped(x, z) > islandThreshold;
    }

    /** Raw fbm expanded around 0.5 and clamped to [0, 1]. */
    private double shaped(double x, double z) {
        double raw = fbm(x, z);
        return Math.max(0.0, Math.min(1.0, 0.5 + (raw - 0.5) * CONTRAST));
    }

    private double fbm(double x, double z) {
        double total = 0.0;
        double amplitude = 1.0;
        double normalization = 0.0;
        double frequency = 1.0 / baseScale;
        for (int octave = 0; octave < octaves; octave++) {
            total += amplitude * valueNoise(x * frequency, z * frequency, octave);
            normalization += amplitude;
            amplitude *= 0.5;
            frequency *= 2.0;
        }
        return total / normalization;
    }

    private double valueNoise(double x, double z, int octave) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = smooth(x - x0);
        double fz = smooth(z - z0);
        double v00 = lattice(x0, z0, octave);
        double v10 = lattice(x0 + 1, z0, octave);
        double v01 = lattice(x0, z0 + 1, octave);
        double v11 = lattice(x0 + 1, z0 + 1, octave);
        double top = v00 + (v10 - v00) * fx;
        double bottom = v01 + (v11 - v01) * fx;
        return top + (bottom - top) * fz;
    }

    private double lattice(int ix, int iz, int octave) {
        long mixed = mix(
                mix(ix * 374761393L + iz * 668265263L, seed),
                octave * 144665L + 0x9e3779b97f4a7c15L
        );
        return (mixed >>> 11) * (1.0 / 9007199254740992.0); // [0,1)
    }

    private static long mix(long value, long salt) {
        long z = value + salt;
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp01(double value) {
        return Math.max(0.05, Math.min(0.95, value));
    }
}
