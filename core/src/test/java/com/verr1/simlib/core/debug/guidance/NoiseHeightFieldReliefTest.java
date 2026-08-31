package com.verr1.simlib.core.debug.guidance;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The terrain must really reach the promised ±50-block relief: the contrast expansion
 * drives the noise to both saturation extremes somewhere in the 8 km domain.
 */
class NoiseHeightFieldReliefTest {

    @Test
    void reliefReachesBothFiftyBlockExtremes() {
        NoiseHeightField field = new NoiseHeightField(0x51B1DEA5EAL, 64.0, 0.62, 50.0, 420.0, 4);
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i <= 256; i++) {
            for (int j = 0; j <= 256; j++) {
                double height = field.terrainHeight(-4096 + i * 32.0, -4096 + j * 32.0);
                min = Math.min(min, height);
                max = Math.max(max, height);
            }
        }
        assertEquals(14.0, min, 0.01, "deep channels must reach seaLevel-50");
        assertEquals(114.0, max, 0.01, "island peaks must reach seaLevel+50");
    }

    @Test
    void reliefIsDeterministicPerSeed() {
        NoiseHeightField a = new NoiseHeightField(42L, 64.0, 0.62, 50.0, 420.0, 4);
        NoiseHeightField b = new NoiseHeightField(42L, 64.0, 0.62, 50.0, 420.0, 4);
        for (int i = -8; i <= 8; i++) {
            assertEquals(a.terrainHeight(i * 37.0, i * 91.0),
                    b.terrainHeight(i * 37.0, i * 91.0), 0.0);
            assertEquals(a.isLand(i * 53.0, i * 17.0), b.isLand(i * 53.0, i * 17.0));
        }
    }
}
