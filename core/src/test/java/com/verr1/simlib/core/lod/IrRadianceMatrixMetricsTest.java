package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.infrared.IrRadianceMatrixMetrics;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrRadianceMatrixMetricsTest {
    @Test
    void centeredSixteenBySixteenMatrixReportsZeroPixelDistance() {
        float[] radiance = new float[16 * 16];
        radiance[7 * 16 + 7] = 10.0f;
        radiance[7 * 16 + 8] = 10.0f;
        radiance[8 * 16 + 7] = 10.0f;
        radiance[8 * 16 + 8] = 10.0f;

        IrRadianceMatrixMetrics metrics = IrRadianceMatrixMetrics.analyzeWithFovDegrees(
                16, 16, radiance, 70.0
        );

        assertTrue(metrics.hasCentroid());
        assertEquals(8.0, metrics.centerPixelX());
        assertEquals(8.0, metrics.centerPixelY());
        assertEquals(8.0, metrics.centroidPixelX());
        assertEquals(8.0, metrics.centroidPixelY());
        assertEquals(0.0, metrics.centroidCenterDistancePixels(), 1.0e-9);
        assertEquals(0.0, metrics.centroidOffAxisAngleDegrees(), 1.0e-9);
    }

    @Test
    void arbitraryResolutionUsesMatrixCenterAndFov() {
        float[] radiance = new float[32 * 12];
        radiance[4 * 32 + 24] = 4.0f;
        radiance[5 * 32 + 25] = 4.0f;

        IrRadianceMatrixMetrics metrics = IrRadianceMatrixMetrics.analyzeWithFovDegrees(
                32, 12, radiance, 60.0
        );

        assertTrue(metrics.hasCentroid());
        assertEquals(16.0, metrics.centerPixelX());
        assertEquals(6.0, metrics.centerPixelY());
        assertTrue(metrics.centroidPixelX() > metrics.centerPixelX());
        assertTrue(metrics.centroidPixelY() < metrics.centerPixelY());
        assertTrue(metrics.centroidCenterDistancePixels() > 0.0);
        assertTrue(metrics.centroidOffAxisAngleDegrees() > 0.0);
        assertTrue(metrics.centroidOffAxisAngleDegrees() < 60.0);
    }

    @Test
    void blankMatrixHasNoCentroid() {
        IrRadianceMatrixMetrics metrics = IrRadianceMatrixMetrics.analyze(
                20, 10, new float[20 * 10]
        );

        assertFalse(metrics.hasCentroid());
        assertEquals(10.0, metrics.centerPixelX());
        assertEquals(5.0, metrics.centerPixelY());
        assertEquals(-1.0, metrics.centroidU());
        assertEquals(-1.0, metrics.centroidCenterDistancePixels());
        assertEquals(-1.0, metrics.centroidOffAxisAngleDegrees());
    }
}
