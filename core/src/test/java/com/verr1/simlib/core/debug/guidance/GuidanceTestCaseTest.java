package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A recorded flight must round-trip into a test-case document: per-frame block-ship
 * bounds ground truth, real perf timings, tracking-stability assertions and a pass
 * verdict, all parseable by the run reader (so the 3D replay page can load it).
 */
class GuidanceTestCaseTest {

    @Test
    void finishedFlightSavesAsAssertableTestCase(@TempDir Path tempDir) throws Exception {
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(24)
                .withTerrainRoot(tempDir);
        MissileRunRecorder recorder;
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 1_800.0),
                    List.of(new Vec3d(0.0, 66.0, 1_800.0), new Vec3d(250.0, 66.0, 2_100.0)),
                    6.0
            ));
            // Launch just behind the target, outside the baked terrain box: a clean,
            // fully recorded flight ending in a hit.
            recorder = scenario.launch(new LaunchConfig(
                    new Vec3d(0.0, 70.0, 600.0),
                    new Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.RADAR,
                    300.0, 60.0, "ship-1", null, null, "testcase-flight"
            ));
        }
        assertTrue(recorder.outcome().hit(), "the baseline flight must hit the block ship");

        // Assertions evaluated against the block-ship AABB, not a point mass.
        GuidanceTestCase.Verdict verdict = GuidanceTestCase.assertRun(recorder);
        assertTrue(verdict.acquired());
        assertTrue(verdict.stability().stable(), verdict.stability().reason());
        assertEquals("ship-1", verdict.trackedVesselId());
        assertTrue(verdict.pass(), "hit flight must pass: " + verdict.reasons());

        Path saved = GuidanceTestCase.save(recorder, tempDir, "unit-test",
                "carrier=test vx=0 vy=0 vz=0");
        assertTrue(Files.exists(saved));
        assertTrue(saved.getFileName().toString().startsWith("testcase-"));

        String json = Files.readString(saved);
        assertTrue(json.contains("\"format\":\"test-case-1\""));
        assertTrue(json.contains("\"source\":\"unit-test\""));
        assertTrue(json.contains("\"trackingStability\""));
        assertTrue(json.contains("\"pass\":true"));
        assertTrue(json.contains("\"bounds\""), "frames must carry block-ship AABB truth");
        assertTrue(json.contains("\"perf\""), "the run must carry measured per-frame timings");

        // The run reader (replay page backend) must parse the document unchanged.
        GuidanceRunReader.ParsedRun run = GuidanceRunReader.read(saved);
        assertEquals("testcase-flight", run.header().get("missileId"));
        assertTrue(run.frames().size() > 10);
        Object bounds = run.frames().get(5).get("bounds");
        assertNotNull(bounds, "parsed frames keep the bounds ground truth");
        @SuppressWarnings("unchecked")
        Map<String, Object> boundsMap = (Map<String, Object>) bounds;
        assertTrue(boundsMap.containsKey("ship-1"), "the block ship is tracked by id");
        assertTrue(((Boolean) run.outcome().get("hit")));
    }

    @Test
    void timeoutWithoutAcquisitionFailsTheTestCase(@TempDir Path tempDir) throws Exception {
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(16)
                .withTerrainRoot(tempDir);
        MissileRunRecorder recorder;
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 2_000.0),
                    List.of(new Vec3d(0.0, 66.0, 2_000.0)),
                    5.0
            ));
            // Launched far away from every vessel and outside the terrain box.
            recorder = scenario.launch(new LaunchConfig(
                    new Vec3d(0.0, 70.0, -1_500.0),
                    new Vec3d(0.0, 0.0, -1.0),
                    SeekerKind.RADAR,
                    300.0, 4.0, null, null, null, "testcase-timeout"
            ));
        }
        GuidanceTestCase.Verdict verdict = GuidanceTestCase.assertRun(recorder);
        assertTrue(verdict.stability().acquired() == false);
        assertTrue(!verdict.pass(), "a blind self-destruct must fail the test case");
        assertTrue(verdict.reasons().contains("never acquired"));
    }
}
