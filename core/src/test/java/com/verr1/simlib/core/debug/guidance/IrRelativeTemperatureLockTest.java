package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The IR seeker uses relative-temperature detection: it locks the hottest blob in the
 * frame (a high-percentile floor plus a noise-aware margin). Uniform scenes (sky, sea)
 * never lock; the genuinely hottest source in view steers the missile — at any absolute
 * level, e.g. a 293 K hull against the 240 K sky.
 */
class IrRelativeTemperatureLockTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void uniformScenesNeverLockAndHottestInViewSteers() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "ir-relative-world", 42L, 24, 0.1, temporaryDirectory, null, false
        );
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            scenario.buildTerrain();
            Vessel vessel = scenario.addVessel(new VesselConfig(
                    "ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0),
                    List.of(new Vec3d(0.0, 66.0, 800.0)), 0.0));
            scenario.tick();
            Vec3d ship = vessel.position();

            // Stock profile: real detector noise 2.5e-5 (gameplayBalancedLwir).
            LodIrSeeker seeker = new LodIrSeeker(
                    "rel-seeker", IrSeekerConfig.defaults(), null,
                    scenario.world()::queryIrSeekerFrame);

            // Uniform empty sky: only detector noise — never a blob.
            IrSeekerOutput sky = seeker.update(
                    new Vec3d(0.0, 80.0, 0.0), new Vec3d(0.0, 1.0, 0.0),
                    new Vec3d(1.0, 0.0, 0.0), 1_000_000_000L);
            assertFalse(sky.hasTarget(),
                    "uniform sky must never lock (noise-only frame), got "
                            + sky.status() + " peak=" + sky.peakRadiance());

            // Uniform open sea: no distinct hot blob — no lock.
            IrSeekerOutput sea = seeker.update(
                    new Vec3d(-300.0, 80.0, -300.0),
                    GuidanceMath.normalize(new Vec3d(-300.0, -20.0, 300.0),
                            new Vec3d(0.0, 0.0, 1.0)),
                    new Vec3d(0.0, 1.0, 0.0), 1_000_000_000L);
            assertFalse(sea.hasTarget(), "uniform sea must never lock");

            // 2 km through hilly noise terrain: the sightline clips a ridge, the forced
            // probes all hit terrain, the occluded ship is correctly erased -> no lock.
            // (Clear-LOS long-range lock is asserted in IrFarFieldCoverageTest.)
            Vec3d farOrigin = new Vec3d(ship.x(), ship.y() + 150.0, ship.z() - 2_000.0);
            IrSeekerOutput far = seeker.update(
                    farOrigin, GuidanceMath.normalize(
                            GuidanceMath.subtract(ship, farOrigin), new Vec3d(0.0, 0.0, 1.0)),
                    new Vec3d(0.0, 1.0, 0.0), 1_000_000_000L);
            assertFalse(far.hasTarget(),
                    "a ship hidden behind a ridge must not lock (probes hit terrain)");

            // Close range: the ship's hot faces are the hottest blob — lock and steer.
            Vec3d nearOrigin = new Vec3d(ship.x(), ship.y() + 6.0, ship.z() - 120.0);
            Vec3d truthDir = GuidanceMath.normalize(
                    GuidanceMath.subtract(ship, nearOrigin), new Vec3d(0.0, 0.0, 1.0));
            IrSeekerOutput near = seeker.update(
                    nearOrigin, truthDir, new Vec3d(0.0, 1.0, 0.0), 1_000_000_000L);
            assertTrue(near.hasTarget(),
                    "the hottest blob in view (the ship's hot faces) must lock");
            assertTrue(GuidanceMath.dot(near.targetDirection(), truthDir) > Math.cos(
                            Math.toRadians(5.0)),
                    "centroid direction must point at the ship, dir=" + near.targetDirection()
                            + " truth=" + truthDir);

            // The default seeker FOV matches the camera IR window (70° full = 35° half).
            assertEquals(Math.toRadians(35.0),
                    IrSeekerConfig.defaults().fovHalfAngleRadians(), 1.0e-9,
                    "the default seeker FOV must match the camera IR window (70° full)");

            // Terrain pixels never produce contrast (radiance == background by
            // construction), so islets can never seed a blob regardless of the floor;
            // hot machinery faces (443/668 K) always clear the sensitivity floor.
            IrSeekerFrameResult frame = seeker.queryForProbe(nearOrigin, truthDir);
            float[] radiance = frame.radiance();
            float peak = 0.0f;
            for (float value : radiance) {
                peak = Math.max(peak, value);
            }
            assertTrue(peak > 1.0e-3,
                    "hot-face pixels must be present and bright, peak=" + peak);
        }
    }
}
