package com.verr1.simlib.core.world;

public record LodBlock(
        double temperatureKelvin,
        float depth,
        float opacity,
        float reflectivity
) {
    public LodBlock {
        temperatureKelvin = Double.isFinite(temperatureKelvin)
                ? Math.max(0.0, temperatureKelvin) : 0.0;
        depth = clamp01(depth);
        opacity = clamp01(opacity);
        reflectivity = Math.max(0.0f, reflectivity);
    }

    public static LodBlock air() {
        return new LodBlock(0.0f, 0.0f, 0.0f, 0.0f);
    }

    public static LodBlock thermal(double temperatureKelvin, float depth) {
        return new LodBlock(temperatureKelvin, depth, 1.0f, 1.0f);
    }

    public boolean isEmpty() {
        return temperatureKelvin <= 0.0 && opacity <= 0.0f && reflectivity <= 0.0f;
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}
