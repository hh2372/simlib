package com.verr1.simlib.core.sensor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Latency estimates are bounded per distinct seeker id (oldest-seen eviction) and can be
 * dropped explicitly when a seeker context is torn down, so long-lived worlds do not
 * accumulate dead seeker ids.
 */
class SensorLatencyTrackerTest {

    @Test
    void estimatesAreBoundedPerDistinctSeeker() {
        SensorLatencyTracker tracker = new SensorLatencyTracker();
        for (int i = 0; i < 1100; i++) {
            tracker.observe("seeker-" + i, 20_000_000L);
        }

        assertTrue(tracker.estimateCount() <= 1024,
                "distinct seeker estimates must be capped, got " + tracker.estimateCount());
    }

    @Test
    void forgetDropsEstimateAndClearResets() {
        SensorLatencyTracker tracker = new SensorLatencyTracker();
        tracker.observe("seeker-a", 40_000_000L);
        tracker.observe("seeker-b", 40_000_000L);
        long smoothedA = tracker.predicted("seeker-a");

        tracker.forget("seeker-a");
        assertEquals(16_000_000L, tracker.predicted("seeker-a"),
                "forgotten seeker falls back to the default latency");
        assertEquals(smoothedA, tracker.predicted("seeker-b"),
                "other seekers are unaffected by forget");

        tracker.clear();
        assertEquals(0, tracker.estimateCount());
        assertEquals(16_000_000L, tracker.predicted("seeker-b"));
    }
}
