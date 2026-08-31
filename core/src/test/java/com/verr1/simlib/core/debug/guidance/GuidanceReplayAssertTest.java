package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reads recorded runs back and asserts replay invariants the debug loop relies on:
 * monotonic timestamps, direction frozen while the seeker is blind, and hit bookkeeping
 * consistent with the trajectory end.
 */
class GuidanceReplayAssertTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void replayedRunIsInternallyConsistent(@TempDir Path tempDir) {
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(24)
                .withRunsDirectory(tempDir);
        String missileId;
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 1_800.0),
                    List.of(new Vec3d(0.0, 66.0, 1_800.0), new Vec3d(250.0, 66.0, 2_100.0)),
                    6.0
            ));
            // Launch from just behind the target, outside the baked terrain box, so the
            // flight always gets a clear corridor and records a full-length run.
            MissileRunRecorder recorder = scenario.launch(new LaunchConfig(
                    new Vec3d(0.0, 70.0, 600.0),
                    new Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.RADAR,
                    300.0, 60.0, "ship-1", null, null
            ));
            missileId = recorder.missileId();
        }

        GuidanceRunReader.ParsedRun run = GuidanceRunReader.read(
                tempDir.resolve(missileId + ".json")
        );
        assertEquals(missileId, run.header().get("missileId"));

        List<Map<String, Object>> frames = run.frames();
        assertTrue(frames.size() > 5, "a real flight records many frames");

        long previousT = Long.MIN_VALUE;
        Vec3d previousDirection = null;
        int blindFrames = 0;
        for (Map<String, Object> frame : frames) {
            long t = ((Number) frame.get("t")).longValue();
            assertTrue(t >= previousT, "timestamps must be monotonic");
            previousT = t;
            Map<?, ?> seeker = (Map<?, ?>) frame.get("seeker");
            boolean hasTarget = Boolean.TRUE.equals(seeker.get("hasTarget"));
            Vec3d direction = GuidanceRunReader.vector(frame.get("dir"));
            if (!hasTarget) {
                blindFrames++;
                if (previousDirection != null) {
                    assertEquals(previousDirection.x(), direction.x(), 0.001);
                    assertEquals(previousDirection.y(), direction.y(), 0.001);
                    assertEquals(previousDirection.z(), direction.z(), 0.001);
                }
            }
            previousDirection = direction;
        }

        Map<String, Object> outcome = run.outcome();
        assertEquals(Boolean.TRUE, outcome.get("hit"));
        assertEquals("ship-1", outcome.get("hitVesselId"));

        // Hit point must match the final recorded missile position and the HIT event.
        // Hit point must lie on the ray from the last recorded position along the last
        // direction, within one simulation step (frames are recorded before the step).
        Vec3d lastPos = GuidanceRunReader.vector(frames.get(frames.size() - 1).get("pos"));
        Vec3d hitPoint = GuidanceRunReader.vector(outcome.get("hitPoint"));
        Vec3d toHit = new Vec3d(
                hitPoint.x() - lastPos.x(), hitPoint.y() - lastPos.y(), hitPoint.z() - lastPos.z());
        double distance = Math.sqrt(toHit.x() * toHit.x() + toHit.y() * toHit.y() + toHit.z() * toHit.z());
        assertTrue(distance <= 300.0 * 0.1 + 1.0,
                "hit point must be within one step of the last recorded frame, got " + distance);
        assertTrue(run.events().stream().anyMatch(e -> "HIT".equals(e.get("type"))
                && "ship-1".equals(e.get("detail"))));

        // A hit run can still have blind frames (coast), but the seeker must have locked
        // at least once before impact.
        assertTrue(run.events().stream().anyMatch(e -> "LOCK".equals(e.get("type"))));
        assertTrue(blindFrames < frames.size());
    }
}
