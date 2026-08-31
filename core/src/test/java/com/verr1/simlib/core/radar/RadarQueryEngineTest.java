package com.verr1.simlib.core.radar;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RadarQueryEngineTest {
    @Test
    void extendedTargetMeasurementStaysOnWeightedCentroidWhenBestCellGatesDetection() {
        RadarQueryEngine.ResolvedCellAccumulator accumulator =
                new RadarQueryEngine.ResolvedCellAccumulator();
        accumulator.add(10, 1_000.0, -0.01, 0.0, 1.0, 1.0);
        accumulator.add(11, 1_010.0, 0.01, 0.0, 9.0, 1.0);

        // The strong +0.01 rad glint wins the detection gate, but the reported track
        // measurement must stay on the RCS-weighted centroid rather than the best cell.
        assertEquals(9.0, accumulator.snr(), 1.0e-9);
        assertEquals(9.0, accumulator.selectedPower(), 1.0e-9);
        assertEquals(1_009.0, accumulator.range(), 1.0e-9);
        assertEquals(0.008, accumulator.azimuth(), 1.0e-9);
        assertEquals(11, accumulator.rangeBin());
    }
}
