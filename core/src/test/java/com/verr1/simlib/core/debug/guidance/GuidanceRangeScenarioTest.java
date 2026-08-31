package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceRangeScenarioTest {
    // Stock gameplay LWIR profile with real detector noise: the integration test must
    // run exactly what the game runs (the seeded detector noise is deterministic per
    // epoch, so assertions stay reproducible).
    private static final IrSensorProfile STOCK_PROFILE = IrSensorProfile.gameplayBalancedLwir();

    @Test
    void radarMissileHitsMovingShipAndRecordsRun(@TempDir Path tempDir) {
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(24)
                .withRunsDirectory(tempDir)
                .withExportCsv(true);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 2_000.0),
                    List.of(new Vec3d(0.0, 66.0, 2_000.0), new Vec3d(300.0, 66.0, 2_400.0)),
                    6.0
            ));
            scenario.addVessel(new VesselConfig(
                    "ship-2", VesselArchetype.SHIP,
                    new Vec3d(-600.0, 66.0, 2_600.0),
                    List.of(new Vec3d(-600.0, 66.0, 2_600.0), new Vec3d(-900.0, 66.0, 2_200.0)),
                    4.0
            ));
            scenario.addVessel(new VesselConfig(
                    "air-1", VesselArchetype.AIRCRAFT,
                    new Vec3d(800.0, 220.0, 3_000.0),
                    List.of(new Vec3d(800.0, 220.0, 3_000.0), new Vec3d(1_400.0, 220.0, 3_400.0)),
                    40.0
            ));

            // Launch point sits just behind ship-1 and outside the baked terrain box,
            // so the corridor stays clear regardless of how rugged the noise terrain is.
            LaunchConfig launch = new LaunchConfig(
                    new Vec3d(0.0, 70.0, 800.0),
                    new Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.RADAR,
                    300.0, 60.0, "ship-1", null, null
            );
            MissileRunRecorder recorder = scenario.launch(launch);

            assertEquals(MissileState.HIT, recorder.outcome() == null
                    ? null : (recorder.outcome().hit() ? MissileState.HIT : MissileState.MISS_TIMEOUT));
            assertTrue(recorder.outcome().hit());
            assertEquals("ship-1", recorder.outcome().hitVesselId());
            assertTrue(recorder.frames().size() > 10);
            assertTrue(recorder.events().stream()
                    .anyMatch(event -> event.type() == MissileEventType.LOCK));
            String json = recorder.toJson();
            assertTrue(json.contains("\"hit\":true"));
            assertTrue(json.contains("\"seekerKind\":\"RADAR\""));
            assertTrue(tempDir.resolve(recorder.missileId() + ".json").toFile().exists());
            assertTrue(tempDir.resolve(recorder.missileId() + ".csv").toFile().exists());
        }
    }

    @Test
    void irSeekerSteersMissileIntoShipFunnelAtDetectableRange() {
        // With the game's stock detector noise, small IR cross-sections are only
        // detectable at short range (that is the engine's actual capability, not a sim
        // artifact). A ship's hot funnel (668 K, ~25 m²) clears the noise at ~100 m.
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(16);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 400.0),
                    List.of(new Vec3d(0.0, 66.0, 400.0), new Vec3d(80.0, 66.0, 440.0)),
                    5.0
            ));
            IrSeekerConfig irConfig = new IrSeekerConfig(
                    32, Math.toRadians(5.0), 15_000.0,
                    1.0e-7, STOCK_PROFILE, 16, 16, 0.05
            );
            LaunchConfig launch = new LaunchConfig(
                    new Vec3d(0.0, 68.0, 280.0),
                    new Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.IR,
                    300.0, 15.0, null, null, irConfig
            );
            MissileRunRecorder recorder = scenario.launch(launch);
            assertTrue(recorder.outcome().hit(),
                    "IR seeker must steer the missile into the ship at detectable range, outcome="
                            + recorder.toJson().length());
        }
    }

    @Test
    void noiseTerrainProducesIslandsAndMissedRunsReportTargetLost(@TempDir Path tempDir) {
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(16);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            boolean foundLand = false;
            for (int x = -1600; x <= 1600 && !foundLand; x += 64) {
                for (int z = -1600; z <= 1600; z += 64) {
                    if (scenario.heightField().isLand(x, z)) {
                        foundLand = true;
                        break;
                    }
                }
            }
            assertTrue(foundLand, "the noise heightfield must raise islands above the sea");

            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 2_000.0),
                    List.of(new Vec3d(0.0, 66.0, 2_000.0)),
                    5.0
            ));
            // Launched far outside the baked terrain box and away from every vessel:
            // nothing can occlude or be acquired, so the seeker never locks and the
            // missile times out (TARGET_LOST) no matter how rugged the islands are.
            LaunchConfig launch = new LaunchConfig(
                    new Vec3d(0.0, 70.0, -1_500.0),
                    new Vec3d(0.0, 0.0, -1.0),
                    SeekerKind.RADAR,
                    300.0, 4.0, null, null, null
            );
            MissileRunRecorder recorder = scenario.launch(launch);
            assertFalse(recorder.outcome().hit());
            assertEquals(MissileOutcome.MissReason.TARGET_LOST,
                    recorder.outcome().missReason());
            assertTrue(recorder.outcome().minApproachMeters() > 1_000.0);
        }
    }
}
