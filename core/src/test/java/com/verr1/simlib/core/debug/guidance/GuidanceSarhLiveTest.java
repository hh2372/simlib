package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live-platform SARH regression: camera-bound fire control illuminates ship-1 and a
 * camera-launched semi-active missile homes onto the splash — the full SARH chain
 * through the real live driver and LodWorld endpoints.
 */
class GuidanceSarhLiveTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void liveSarhMissileHomesOnIllumination() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "sarh-live", 42L, 24, 0.1, temporaryDirectory, temporaryDirectory, false);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config);
             GuidanceLiveDriver driver = new GuidanceLiveDriver(scenario)) {
            scenario.buildTerrain();
            driver.spawnVessel("ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0), 20.0);

            Vec3d shipPos = scenario.vessels().get(0).position();
            Vec3d cameraOrigin = new Vec3d(shipPos.x(), shipPos.y() + 30.0, shipPos.z());
            Vec3d cameraForward = new Vec3d(0.0, -1.0, 0.0);
            driver.setFireControl(true, cameraOrigin, cameraForward, "ship-1");

            // Launch SARH from 150 m up, 600 m behind, aiming at the ship.
            Vec3d origin = new Vec3d(shipPos.x(), 150.0, shipPos.z() - 600.0);
            Vec3d dir = GuidanceMath.normalize(
                    GuidanceMath.subtract(shipPos, origin), new Vec3d(0.0, 0.0, 1.0));
            LaunchConfig launch = driver.launchFromCamera(
                    origin, dir, SeekerKind.SARH, "ship-1", 60.0, 70.0, 16);

            int guard = 0;
            do {
                driver.tickOnce();
                guard++;
            } while (driver.activeFlightCount() > 0 && guard < 800);
            System.out.println("outcomes=" + driver.recentOutcomes());
            assertTrue(driver.recentOutcomes().stream().anyMatch(s -> s.contains("HIT ship-1")),
                    "SARH must home onto the illuminated ship: " + driver.recentOutcomes());
        }
    }
}
