package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarTargetMemoryTest {
    @Test
    void pruneStaleDropsOnlyTracksPastTheRetentionWindow() {
        RadarTargetMemory memory = new RadarTargetMemory();
        memory.remember(state("old-ship", 1_000_000_000L), 1_000_000_000L);
        memory.remember(state("new-ship", 10_000_000_000L), 10_000_000_000L);

        assertEquals(1, memory.pruneStale(63_000_000_000L));
        assertTrue(memory.worldTrack("old-ship").isEmpty());
        assertTrue(memory.worldTrack("new-ship").isPresent());
    }

    @Test
    void worldTrackCoastingIsJudgedAgainstTheGivenLogicalClock() {
        RadarTargetMemory memory = new RadarTargetMemory();
        memory.remember(state("coast-ship", 10_000_000_000L), 10_000_000_000L);

        assertTrue(memory.worldTrack("coast-ship", 11_000_000_000L).isPresent());
        assertTrue(!memory.worldTrack("coast-ship", 11_000_000_000L).get().coasting());
        assertTrue(memory.worldTrack("coast-ship", 13_000_000_000L).get().coasting());
    }

    private static RadarTargetState state(String targetId, long ignoredTimestamp) {
        return new RadarTargetState(
                targetId,
                new Vec3d(100.0, 0.0, 1_000.0),
                new Vec3d(20.0, 0.0, -5.0),
                8.0, 400.0, false
        );
    }

    @Test
    void predictsAbsolutePositionAfterIlluminationGapAndExpires() {
        RadarTargetMemory memory = new RadarTargetMemory();
        memory.remember(new RadarTargetState(
                "ship",
                new Vec3d(100.0, 0.0, 1_000.0),
                new Vec3d(20.0, 0.0, -5.0),
                8.0, 400.0, false
        ), 1_000_000_000L);

        Optional<RadarTargetState> predicted = memory.predict(
                "ship", 2_000_000_000L, 5_000_000_000L
        );

        assertTrue(predicted.isPresent());
        assertEquals(120.0, predicted.get().position().x(), 1.0e-9);
        assertEquals(995.0, predicted.get().position().z(), 1.0e-9);
        assertTrue(memory.predict("ship", 7_000_000_000L, 5_000_000_000L).isEmpty());
    }
}
