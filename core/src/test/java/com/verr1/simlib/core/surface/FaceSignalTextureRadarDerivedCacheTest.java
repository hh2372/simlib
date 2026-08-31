package com.verr1.simlib.core.surface;

import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class FaceSignalTextureRadarDerivedCacheTest {
    private static final SensorMaterialProfile ALPHA = material("alpha", 0.5, 2.0);
    private static final SensorMaterialProfile BETA = material("beta", 0.25, 6.0);

    @Test
    void allRadarDerivedPropertiesShareOneVersionedSnapshot() {
        FaceSignalTexture texture = FaceSignalTexture.blank(2);
        texture.addSurfaceSample(0, 0, 300.0, 0.25f, true, ALPHA, 2.0);
        texture.addSurfaceSample(1, 1, 300.0, 0.75f, true, BETA, 4.0);

        assertEquals(2.0, texture.totalRadarCrossSection(), 1.0e-9);
        Object firstSnapshot = radarDerivedSnapshot(texture);
        assertNotNull(firstSnapshot);

        assertEquals(4.0, texture.radarSpecularExponent(), 1.0e-9);
        FaceSignalTexture.RadarFootprint firstFootprint = texture.radarFootprint();
        assertEquals("beta", texture.dominantMaterialId());
        assertSame(firstSnapshot, radarDerivedSnapshot(texture));
        assertSame(firstFootprint, texture.radarFootprint());

        assertEquals(2.0, firstFootprint.crossSection(), 1.0e-9);
        assertEquals(0.5, firstFootprint.centroidU(), 1.0e-9);
        assertEquals(0.5, firstFootprint.centroidV(), 1.0e-9);
        assertEquals(0.5, firstFootprint.centroidDepth(), 1.0e-9);
        assertEquals(0.0, firstFootprint.minU(), 1.0e-9);
        assertEquals(0.0, firstFootprint.minV(), 1.0e-9);
        assertEquals(1.0, firstFootprint.maxU(), 1.0e-9);
        assertEquals(1.0, firstFootprint.maxV(), 1.0e-9);

        texture.addSurfaceSample(0, 1, 300.0, 0.5f, true, ALPHA, 8.0);

        assertEquals(6.0, texture.totalRadarCrossSection(), 1.0e-9);
        Object secondSnapshot = radarDerivedSnapshot(texture);
        assertNotSame(firstSnapshot, secondSnapshot);
        assertSame(secondSnapshot, radarDerivedSnapshot(texture));
        assertEquals(8.0 / 3.0, texture.radarSpecularExponent(), 1.0e-9);
        assertEquals("alpha", texture.dominantMaterialId());

        FaceSignalTexture.RadarFootprint secondFootprint = texture.radarFootprint();
        assertEquals(6.0, secondFootprint.crossSection(), 1.0e-9);
        assertEquals(1.0 / 3.0, secondFootprint.centroidU(), 1.0e-9);
        assertEquals(2.0 / 3.0, secondFootprint.centroidV(), 1.0e-9);
        assertEquals(0.5, secondFootprint.centroidDepth(), 1.0e-9);

        texture.clearRadar();

        assertEquals(0.0, texture.totalRadarCrossSection(), 0.0);
        assertNotSame(secondSnapshot, radarDerivedSnapshot(texture));
        assertEquals(1.0, texture.radarSpecularExponent(), 0.0);
        assertEquals(0.0, texture.radarFootprint().crossSection(), 0.0);
        assertEquals("alpha", texture.dominantMaterialId());
    }

    @Test
    void dominantMaterialKeepsExistingLexicographicTieBreak() {
        FaceSignalTexture texture = FaceSignalTexture.blank(2);
        texture.addSurfaceSample(0, 0, 300.0, 0.5f, true, ALPHA, 2.0);
        texture.addSurfaceSample(1, 1, 300.0, 0.5f, true, BETA, 2.0);

        assertEquals("beta", texture.dominantMaterialId());
    }

    private static SensorMaterialProfile material(
            String id,
            double radarReflectivity,
            double radarSpecularExponent
    ) {
        return new SensorMaterialProfile(
                id, radarReflectivity, radarSpecularExponent,
                0.0, 0.5, 0.5, 0.0
        );
    }

    private static Object radarDerivedSnapshot(FaceSignalTexture texture) {
        try {
            Field field = FaceSignalTexture.class.getDeclaredField("radarDerived");
            field.setAccessible(true);
            return field.get(texture);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }
}
