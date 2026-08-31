package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.DataLinkMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fire-control test methods on the guidance test platform: the camera-bound radar
 * (toggleable) publishes its lock onto the shared data link, and a seekerless datalink
 * missile homes on it.
 */
class GuidanceFireControlLiveTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void cameraFireControlPublishesAndDatalinkMissileHits() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "fc-live", 42L, 24, 0.1, temporaryDirectory, temporaryDirectory, false);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config);
             GuidanceLiveDriver driver = new GuidanceLiveDriver(scenario)) {
            scenario.buildTerrain();
            driver.spawnVessel("ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0), 0.0);

            // The camera hovers right above the designated ship (spawn snapping may
            // move it): a vertical look keeps the LOS clear of the noisy terrain.
            Vec3d shipPosition = scenario.vessels().get(0).position();
            Vec3d cameraOrigin = new Vec3d(
                    shipPosition.x(), shipPosition.y() + 30.0, shipPosition.z());
            Vec3d cameraForward = new Vec3d(0.0, -1.0, 0.0);
            driver.setFireControl(true, cameraOrigin, cameraForward, null);

            // The fire-control profile paces its query: acquiring first, locked after
            // the 1 s update interval — tick past it before asserting uplinks.
            for (int tick = 0; tick < 20; tick++) {
                driver.tickOnce();
            }
            assertTrue(driver.fireControlStatus().enabled());
            assertEquals("ship-1", driver.fireControlStatus().targetId(),
                    "on-camera fire-control must auto-designate the vessel in its cone, got "
                            + driver.fireControlStatus());
            long now = scenario.clockNanos();
            DataLinkMessage uplink = scenario.world()
                    .radarDataLinkLatest("ship-1", now)
                    .orElseThrow(() -> new AssertionError(
                            "locked fire-control uplink must hit the data link"));
            assertEquals("ship-1", uplink.targetId());
            assertEquals(shipPosition.z(), uplink.position().z(), 30.0,
                    "uplink position must track the ship, got " + uplink.position()
                            + " ship=" + shipPosition);

            // Launch a seekerless datalink missile at the published target.
            LaunchConfig launch = driver.launchFromCamera(
                    new Vec3d(shipPosition.x(), shipPosition.y() + 6.0,
                            shipPosition.z() - 300.0),
                    GuidanceMath.normalize(
                            GuidanceMath.subtract(shipPosition,
                                    new Vec3d(shipPosition.x(), shipPosition.y() + 6.0,
                                            shipPosition.z() - 300.0)),
                            new Vec3d(0.0, 0.0, 1.0)),
                    SeekerKind.DATALINK, "ship-1", 60.0, 70.0, 16);
            assertEquals(SeekerKind.DATALINK, launch.seekerKind());
            int guard = 0;
            do {
                driver.tickOnce();
                guard++;
            } while (driver.activeFlightCount() > 0 && guard < 800);
            assertTrue(driver.recentOutcomes().stream().anyMatch(
                    outcome -> outcome.contains("HIT ship-1")),
                    "datalink missile must hit via the information platform, got "
                            + driver.recentOutcomes());

            // Switch off: the publisher stops and the link goes stale.
            driver.setFireControl(false, null, null, null);
            assertFalse(driver.fireControlStatus().enabled());
        }
    }

    @Test
    void poseRepostsKeepTheFireControlSwitchOn() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "fc-rebind", 42L, 24, 0.1, temporaryDirectory, temporaryDirectory, false);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config);
             GuidanceLiveDriver driver = new GuidanceLiveDriver(scenario)) {
            scenario.buildTerrain();
            driver.spawnVessel("ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0), 0.0);
            driver.setFireControl(true, new Vec3d(0.0, 80.0, 0.0),
                    new Vec3d(0.0, 0.0, 1.0), null);
            driver.tickOnce();
            assertTrue(driver.fireControlStatus().enabled());

            // A pose rebinding (the viewer's periodic repost) must not flip the switch.
            driver.setFireControl(true,
                    new Vec3d(0.0, 82.0, 1.0), new Vec3d(0.0, 0.0, 1.0), null);
            assertTrue(driver.fireControlStatus().enabled());
            driver.setFireControl(false, null, null, null);
            assertFalse(driver.fireControlStatus().enabled());
        }
    }

    /** The web handler endpoint parses DATALINK and toggles the camera radar. */
    @Test
    void webHandlerTogglesFireControlAndLaunchesDatalink() {
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                "fc-web", 42L, 24, 0.1, temporaryDirectory, temporaryDirectory, false);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config);
             GuidanceLiveDriver driver = new GuidanceLiveDriver(scenario)) {
            scenario.buildTerrain();
            driver.spawnVessel("ship-1", VesselArchetype.SHIP,
                    new Vec3d(0.0, 66.0, 800.0), 0.0);
            GuidanceLiveWebHandler handler = new GuidanceLiveWebHandler(driver);

            Vec3d shipPosition = scenario.vessels().get(0).position();
            String on = handler.fireControl(java.util.Map.of("action", "on",
                    "x", Double.toString(shipPosition.x()),
                    "y", Double.toString(shipPosition.y() + 30.0),
                    "z", Double.toString(shipPosition.z()),
                    "dx", "0", "dy", "-1", "dz", "0"));
            assertTrue(on.contains("\"enabled\":true"), on);
            driver.tickOnce();
            String locked = handler.fireControl(java.util.Map.of());
            assertTrue(locked.contains("\"targetId\":\"ship-1\""), locked);

            String off = handler.fireControl(java.util.Map.of("action", "off"));
            assertTrue(off.contains("\"enabled\":false"), off);

            String launch = handler.launch(java.util.Map.of(
                    "seeker", "DATALINK", "target", "ship-1"));
            assertTrue(launch.contains("\"seeker\":\"DATALINK\""), launch);
        }
    }
}
