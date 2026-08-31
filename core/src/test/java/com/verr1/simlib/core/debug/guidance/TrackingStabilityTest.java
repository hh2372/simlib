package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tracking-stability thresholds evaluated from recorded seeker frames. */
class TrackingStabilityTest {

    private static MissileRunRecorder recorderWithPattern(Boolean... tracked) {
        MissileRunRecorder recorder = new MissileRunRecorder(
                "stability-test", SeekerKind.RADAR, Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), 0L);
        long t = 0L;
        for (boolean hasTarget : tracked) {
            MissileSeekerFrame seeker = hasTarget
                    ? new MissileSeekerFrame(SeekerKind.RADAR, true,
                    new Vec3d(0.0, 0.0, 1.0), "target", 1.0, "TRACKING")
                    : MissileSeekerFrame.none(SeekerKind.RADAR, "LOST");
            recorder.recordFrame(t, Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0),
                    seeker, Map.of(), Map.of());
            t += 100_000_000L;
        }
        return recorder;
    }

    @Test
    void neverAcquiredIsUnstable() {
        TrackingStability stability = TrackingStability.evaluate(
                recorderWithPattern(false, false, false).frames());
        assertFalse(stability.acquired());
        assertFalse(stability.stable());
        assertEquals("never acquired", stability.reason());
    }

    @Test
    void continuousTrackIsStable() {
        List<Boolean> pattern = new ArrayList<>();
        pattern.add(false); // two search frames before acquisition are fine
        pattern.add(false);
        for (int i = 0; i < 30; i++) {
            pattern.add(true);
        }
        TrackingStability stability = TrackingStability.evaluate(
                recorderWithPattern(pattern.toArray(new Boolean[0])).frames());
        assertTrue(stability.acquired());
        assertTrue(stability.stable(), stability.reason());
        assertEquals(1.0, stability.holdRatio(), 1.0e-9);
        assertEquals(0, stability.lostEvents());
    }

    @Test
    void longLossGapFailsStability() {
        List<Boolean> pattern = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            pattern.add(true);
        }
        // A 6-frame gap exceeds MAX_LOST_GAP_FRAMES (5).
        for (int i = 0; i < 6; i++) {
            pattern.add(false);
        }
        for (int i = 0; i < 10; i++) {
            pattern.add(true);
        }
        TrackingStability stability = TrackingStability.evaluate(
                recorderWithPattern(pattern.toArray(new Boolean[0])).frames());
        assertTrue(stability.acquired());
        assertFalse(stability.stable());
        assertEquals(6, stability.maxLostGapFrames());
    }

    @Test
    void tooManyReacquisitionsFailsStability() {
        // Three drop/re-acquire cycles exceed MAX_LOST_EVENTS (2) even though every gap
        // stays short.
        List<Boolean> pattern = new ArrayList<>();
        for (int cycle = 0; cycle < 4; cycle++) {
            for (int i = 0; i < 8; i++) {
                pattern.add(true);
            }
            if (cycle < 3) {
                pattern.add(false);
                pattern.add(false);
            }
        }
        TrackingStability stability = TrackingStability.evaluate(
                recorderWithPattern(pattern.toArray(new Boolean[0])).frames());
        assertTrue(stability.acquired());
        assertEquals(3, stability.lostEvents());
        assertFalse(stability.stable());
    }

    @Test
    void lowHoldRatioFailsStability() {
        List<Boolean> pattern = new ArrayList<>();
        pattern.add(true);
        for (int i = 0; i < 19; i++) {
            // Short gaps keep each loss gap <= 5 but the hold ratio collapses to ~0.5.
            pattern.add(i % 2 == 0);
        }
        TrackingStability stability = TrackingStability.evaluate(
                recorderWithPattern(pattern.toArray(new Boolean[0])).frames());
        assertTrue(stability.acquired());
        assertTrue(stability.holdRatio() < TrackingStability.MIN_HOLD_RATIO);
        assertFalse(stability.stable());
    }
}
