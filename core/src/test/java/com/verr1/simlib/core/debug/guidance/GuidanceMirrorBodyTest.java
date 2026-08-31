package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression guard for the live-preview lock oscillation root cause (2026-08-18): the
 * missile's mirrored body entity must never outrun the missile through pose
 * extrapolation. A nonzero mirror velocity lets the capture-time extrapolation push the
 * ghost body up to one tick of flight ahead of the seeker, dead ahead along the nose,
 * where it self-occludes every forward LOS ray of the radar/SARH/passive seekers and
 * shadows the IR frame (observed live as lock -> coast -> re-acquire cycling).
 */
class GuidanceMirrorBodyTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void mirrorBodyHasZeroVelocitySoExtrapolationCannotPushItAhead() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "mirror-world", 42L, 24, 0.1, temporaryDirectory, temporaryDirectory, false);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            scenario.addVessel(new VesselConfig("ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0),
                    java.util.List.of(new Vec3d(0.0, 66.0, 800.0)), 1.0));
            LaunchConfig launchConfig = new LaunchConfig(
                    new Vec3d(0.0, 70.0, 0.0), new Vec3d(0.0, 0.0, 1.0),
                    SeekerKind.RADAR, 300.0, 20.0, "ship-1", null, null, "m-1", null);
            SimMissileFlight flight = scenario.createFlight(launchConfig);
            flight.syncWorldEntity(scenario.world());
            PhysicalCubeEntity mirror = scenario.world().renderSnapshot(1).entities()
                    .stream()
                    .filter(e -> e.entityId().equals(flight.missile().missileId() + ":body"))
                    .findFirst()
                    .orElse(null);
            assertTrue(mirror != null, "the missile mirror body must be registered");
            assertEquals(Vec3d.ZERO, mirror.transform().linearVelocity(),
                    "mirror velocity must be zero: it is re-synced every tick, and any"
                            + " velocity lets pose extrapolation push it ahead of the seeker");
            assertEquals(Vec3d.ZERO, mirror.transform().angularVelocity());
            flight.removeWorldEntity(scenario.world());
        }
    }

    @Test
    void liveRadarLaunchHoldsLockFromAcquireToImpact() {
        // End-to-end stability assertion over the live driver path: after the first
        // acquisition the seeker must hold the target (TrackingStability thresholds)
        // instead of cycling lock/coast/re-acquire.
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "mirror-live", 42L, 48, 0.025, temporaryDirectory, temporaryDirectory, false);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config);
             GuidanceLiveDriver driver = new GuidanceLiveDriver(scenario)) {
            scenario.buildTerrain();
            driver.spawnVessel("ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0), 20.0);
            LaunchConfig cfg = driver.defaultLaunch("ship-1", SeekerKind.RADAR, 1_400.0);
            driver.enqueueLaunch(cfg);
            int guard = 0;
            while (guard++ < 4_000) {
                driver.tickOnce();
                if (guard > 10 && driver.activeFlightCount() == 0) {
                    break;
                }
            }
            assertTrue(driver.recentOutcomes().stream().anyMatch(s -> s.contains("HIT")),
                    "the radar launch must hit, got " + driver.recentOutcomes());
            GuidanceLiveDriver.FinishedTrail trail = driver.trailsSnapshot().finished().get(0);
            assertTrue(trail.hit());
            long signalOffs = trail.events().stream()
                    .filter(e -> e.type().equals("SIGNAL_OFF")).count();
            assertTrue(signalOffs <= 1,
                    "at most the terminal-frame signal-off is allowed, got " + trail.events());
        }
    }
}
