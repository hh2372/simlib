package com.verr1.simlib.core.debug.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceLiveDriverTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void liveLaunchRecordsTestCaseAndKeepsTrajectoriesInMemory() throws IOException {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "live-world", 42L, 24, 0.1, temporaryDirectory, temporaryDirectory, false
        );
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config);
             GuidanceLiveDriver driver = new GuidanceLiveDriver(scenario)) {
            scenario.buildTerrain();
            driver.spawnVessel("ship-1", VesselArchetype.SHIP,
                    new com.verr1.simlib.core.math.Vec3d(0.0, 66.0, 800.0), 6.0);

            int baseEntities = scenario.world().physicalEntityCount();
            LaunchConfig cfg = driver.defaultLaunch("ship-1", SeekerKind.RADAR, 1_200.0);
            driver.enqueueLaunch(cfg);

            boolean sawMissileEntity = false;
            int guard = 0;
            while (driver.activeFlightCount() > 0 || guard == 0) {
                driver.tickOnce();
                guard++;
                if (driver.activeFlightCount() > 0
                        && scenario.world().physicalEntityCount() > baseEntities) {
                    sawMissileEntity = true;
                }
                if (guard > 600) {
                    break;
                }
            }

            assertTrue(sawMissileEntity, "the missile body entity must appear in the world");
            assertTrue(driver.recentOutcomes().stream().anyMatch(s -> s.contains("HIT")),
                    "close-range radar launch must hit, got " + driver.recentOutcomes()
                            + " vessel=" + scenario.vessels().get(0).position());
            // No trajectory ghost boxes: the world must return to the baseline entities.
            assertEquals(baseEntities, scenario.world().physicalEntityCount(),
                    "finished flights must not leave ghost-box entities in the world");

            // The live flow saves exactly one test-case document (no standalone run JSON).
            List<Path> files;
            try (Stream<Path> stream = Files.list(temporaryDirectory)) {
                files = stream.map(p -> p.getFileName().toString())
                        .filter(name -> name.endsWith(".json"))
                        .sorted()
                        .map(Path::of)
                        .toList();
            }
            assertTrue(files.stream().anyMatch(p -> p.getFileName().toString()
                            .startsWith("testcase-") && p.getFileName().toString()
                            .contains("live-1-RADAR")),
                    "a testcase-*.json must be saved, got " + files);
            assertFalse(Files.exists(temporaryDirectory.resolve("live-1-RADAR.json")),
                    "the live flow must not double-write the standalone run JSON");

            // Trajectories stay in memory for the live overlay instead of ghost boxes.
            GuidanceLiveDriver.TrailsSnapshot trails = driver.trailsSnapshot();
            assertEquals(1, trails.finished().size(),
                    "the finished flight trail must be kept in memory");
            assertTrue(trails.finished().get(0).endedAtNanos() > 0,
                    "the trail must carry its end timestamp");
            GuidanceLiveDriver.FinishedTrail trail = trails.finished().get(0);
            assertEquals("live-1-RADAR", trail.missileId());
            assertTrue(trail.hit(), "the close-range launch must be a hit");
            assertFalse(trail.points().isEmpty(), "the trail must carry per-frame points");
            assertTrue(trail.events().stream().anyMatch(e -> e.type().equals("HIT")),
                    "the trail must carry the HIT event");
            assertTrue(trails.vesselTracks().containsKey("ship-1"),
                    "vessel track history must be sampled for the overlay");

            // The web handler serializes the same trails as JSON for the 3D viewer.
            String json = new GuidanceLiveWebHandler(driver).trails();
            assertTrue(json.contains("\"ok\":true"));
            assertTrue(json.contains("\"finished\":["));
            assertTrue(json.contains("live-1-RADAR"));
            assertTrue(json.contains("\"vesselTracks\":{"));
            assertTrue(json.contains("\"hit\":true"));

            // Camera launches follow the camera FOV (zoom included) for the IR seeker.
            LaunchConfig zoomed = driver.launchFromCamera(
                    new com.verr1.simlib.core.math.Vec3d(0.0, 70.0, 0.0),
                    new com.verr1.simlib.core.math.Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.IR, null, 45.0, 35.0, 16);
            assertEquals(Math.toRadians(17.5),
                    zoomed.irConfig().fovHalfAngleRadians(), 1.0e-9,
                    "the IR seeker FOV must follow the camera FOV at launch");
            LaunchConfig wide = driver.launchFromCamera(
                    new com.verr1.simlib.core.math.Vec3d(0.0, 70.0, 0.0),
                    new com.verr1.simlib.core.math.Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.IR, null, 45.0, 70.0, 64);
            assertEquals(Math.toRadians(35.0),
                    wide.irConfig().fovHalfAngleRadians(), 1.0e-9);
            assertEquals(64, wide.irConfig().resolution(),
                    "the IR seeker resolution must follow the camera IR window");

            // Finished trails expire 10 s (sim clock) after the flight ended.
            for (int tick = 0; tick < 115; tick++) {
                driver.tickOnce();
            }
            assertTrue(driver.trailsSnapshot().finished().isEmpty(),
                    "finished trails must fade out 10 s after the flight ends");
        }
    }
}
