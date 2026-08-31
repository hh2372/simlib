package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.radar.RadarDetection;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarTrack;
import com.verr1.simlib.core.radar.RadarTrackManager;
import com.verr1.simlib.core.radar.RadarTrackManager.TrackGate;
import com.verr1.simlib.core.sensor.SensorMeasurementQuality;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarTrackManagerTest {
    @Test
    void keepsEntityIdTrackAcrossSweepGapsAndExpiresAfterCoast() {
        RadarTrackManager manager = new RadarTrackManager();
        long coastNanos = 5_000_000_000L;
        RadarDetection detection = new RadarDetection(
                "radar:DIRECT:1:2:ship-1",
                "ship-1",
                RadarDetectionKind.DIRECT,
                1,
                2,
                1_200.0,
                -14.0,
                8.0e-10,
                12.0,
                0.8,
                0.1,
                0.04,
                0.02
        );

        List<RadarTrack> observed = manager.update(
                "ship-search", 1_000_000_000L, 0.2,
                result(List.of(detection)), coastNanos
        );
        assertEquals(1, observed.size());
        assertEquals("ship-1", observed.get(0).targetId());
        assertEquals(0.24, observed.get(0).signedAzimuthRadians(), 1.0e-12);
        assertEquals(0.02, observed.get(0).signedElevationRadians(), 1.0e-12);
        assertFalse(observed.get(0).coasting());

        List<RadarTrack> coasting = manager.update(
                "ship-search", 3_000_000_000L, -0.4,
                result(List.of()), coastNanos
        );
        assertEquals(1, coasting.size());
        assertTrue(coasting.get(0).coasting());
        assertEquals(2_000_000_000L, coasting.get(0).ageNanos());

        assertTrue(manager.update(
                "ship-search", 7_000_000_001L, 0.0,
                result(List.of()), coastNanos
        ).isEmpty());
    }

    @Test
    void appliesAcquireMaintainHysteresisAndTurnsWeakReturnsIntoCoast() {
        RadarTrackManager manager = new RadarTrackManager();
        long coastNanos = 5_000_000_000L;

        assertTrue(manager.update(
                "search", 1_000_000_000L, 0.0,
                result(List.of(detection("ship", 3.0))), coastNanos, 5.0, 2.5
        ).isEmpty());

        List<RadarTrack> acquired = manager.update(
                "search", 2_000_000_000L, 0.0,
                result(List.of(detection("ship", 6.0))), coastNanos, 5.0, 2.5
        );
        assertFalse(acquired.get(0).coasting());

        List<RadarTrack> coast = manager.update(
                "search", 3_000_000_000L, 0.0,
                result(List.of(detection("ship", 2.0))), coastNanos, 5.0, 2.5
        );
        assertTrue(coast.get(0).coasting());
        assertTrue(coast.get(0).snr() > 0.0);

        List<RadarTrack> maintained = manager.update(
                "search", 4_000_000_000L, 0.0,
                result(List.of(detection("ship", 3.0))), coastNanos, 5.0, 2.5
        );
        assertFalse(maintained.get(0).coasting());
    }

    @Test
    void gatesSameTargetCellJumpsIntoCoastInsteadOfSnappingTheLock() {
        RadarTrackManager manager = new RadarTrackManager();
        long coastNanos = 5_000_000_000L;
        TrackGate gate = new TrackGate(0.1, Double.POSITIVE_INFINITY, 30.0);

        List<RadarTrack> acquired = manager.update(
                "gate-search", 1_000_000_000L, 0.0,
                result(List.of(detection("ship", 6.0, 0.04, 1_200.0))),
                coastNanos, 5.0, 2.5, gate
        );
        assertEquals(0.04, acquired.get(0).signedAzimuthRadians(), 1.0e-12);
        assertFalse(acquired.get(0).coasting());

        List<RadarTrack> gated = manager.update(
                "gate-search", 2_000_000_000L, 0.0,
                result(List.of(detection("ship", 6.0, 0.25, 1_210.0))),
                coastNanos, 5.0, 2.5, gate
        );
        assertEquals(1, gated.size());
        assertTrue(gated.get(0).coasting());
        assertEquals(0.04, gated.get(0).signedAzimuthRadians(), 1.0e-12);
        assertEquals(1_200.0, gated.get(0).measuredRange(), 1.0e-9);
    }

    private static RadarDetection detection(String targetId, double snr) {
        return detection(targetId, snr, 0.04, 1_200.0);
    }

    private static RadarDetection detection(
            String targetId,
            double snr,
            double azimuthRadians,
            double rangeMeters
    ) {
        return new RadarDetection(
                "radar:DIRECT:" + targetId,
                targetId,
                RadarDetectionKind.DIRECT,
                1,
                2,
                rangeMeters,
                -14.0,
                8.0e-10,
                snr,
                0.8,
                0.1,
                azimuthRadians,
                0.02
        );
    }

    private static RadarQueryResult result(List<RadarDetection> detections) {
        return new RadarQueryResult(
                "ship-search", List.of(), 0, 0, 0, 0,
                1L, 1L, 1L, 1L,
                detections, SensorMeasurementQuality.legacy(0)
        );
    }
}
