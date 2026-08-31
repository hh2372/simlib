package com.verr1.simlib.core.radar;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarSignalRasterizerTest {
    @Test
    void sparseRegularSamplesReconstructContinuousNearAndFarSignal() {
        List<RadarSignalRasterizer.Sample> samples = regularField(
                5, 4, 0.4, 4_000.0, 25.0
        );

        RadarSignalRasterizer.Raster raster = RadarSignalRasterizer.reconstruct(
                64, 40, 0.5, 4_000.0, samples
        );

        for (int column = 0; column < raster.columns(); column++) {
            for (int row = 0; row < raster.rows(); row++) {
                assertTrue(
                        raster.coverageAt(column, row) > 0.0,
                        "missing reconstructed cell at " + column + ',' + row
                );
                assertEquals(25.0, raster.snrAt(column, row), 1.0e-9);
            }
        }
    }

    @Test
    void constantPowerDoesNotChangeWhenNumericalSampleDensityChanges() {
        RadarSignalRasterizer.Raster sparse = RadarSignalRasterizer.reconstruct(
                64, 40, 0.5, 4_000.0,
                regularField(5, 4, 0.4, 4_000.0, 18.0)
        );
        RadarSignalRasterizer.Raster dense = RadarSignalRasterizer.reconstruct(
                64, 40, 0.5, 4_000.0,
                regularField(9, 8, 0.4, 4_000.0, 18.0)
        );

        for (int column = 0; column < sparse.columns(); column++) {
            for (int row = 0; row < sparse.rows(); row++) {
                assertEquals(
                        sparse.snrAt(column, row),
                        dense.snrAt(column, row),
                        1.0e-9
                );
            }
        }
    }

    @Test
    void boundedFootprintDoesNotInventSignalsInUnsampledRegions() {
        RadarSignalRasterizer.Raster raster = RadarSignalRasterizer.reconstruct(
                90, 60, Math.toRadians(45.0), 6_000.0,
                List.of(new RadarSignalRasterizer.Sample(
                        0.0, 4_500.0, 12.0,
                        Math.toRadians(3.0), 150.0
                ))
        );

        assertTrue(raster.snrAt(44, 44) > 0.0);
        assertEquals(0.0, raster.snrAt(44, 10));
        assertEquals(0.0, raster.snrAt(10, 44));
    }

    private static List<RadarSignalRasterizer.Sample> regularField(
            int angularSamples,
            int rangeSamples,
            double angularExtent,
            double maximumRange,
            double snr
    ) {
        List<RadarSignalRasterizer.Sample> samples = new ArrayList<>();
        double angularStep = 2.0 * angularExtent / (angularSamples - 1.0);
        double rangeStep = maximumRange / rangeSamples;
        for (int column = 0; column < angularSamples; column++) {
            double azimuth = -angularExtent + column * angularStep;
            for (int row = 0; row < rangeSamples; row++) {
                samples.add(new RadarSignalRasterizer.Sample(
                        azimuth,
                        (row + 0.5) * rangeStep,
                        snr,
                        angularStep,
                        rangeStep
                ));
            }
        }
        return samples;
    }
}
