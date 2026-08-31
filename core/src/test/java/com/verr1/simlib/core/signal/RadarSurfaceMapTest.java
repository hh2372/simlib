package com.verr1.simlib.core.signal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RadarSurfaceMapTest {
    @Test
    void totalCrossSectionIsStableAndIgnoresNonPositiveFaces() {
        RadarSurfaceMap map = RadarSurfaceMap.builder()
                .put(SensorFace.NORTH, 1.25)
                .put(SensorFace.SOUTH, 2.75)
                .put(SensorFace.UP, 0.0)
                .put(SensorFace.DOWN, -5.0)
                .build();

        assertEquals(4.0, map.totalCrossSection(), 0.0);
        assertEquals(4.0, map.totalCrossSection(), 0.0);
        assertEquals(1.25, map.crossSection(SensorFace.NORTH), 0.0);
        assertEquals(0.0, map.crossSection(SensorFace.DOWN), 0.0);
    }
}
