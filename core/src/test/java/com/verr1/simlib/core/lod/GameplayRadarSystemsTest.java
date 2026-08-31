package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.ActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.ActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarDecoySource;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameplayRadarSystemsTest {
    private static final BodyBounds SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-12.0, -4.0, -45.0),
            new Vec3d(12.0, 4.0, 45.0)
    );

    @Test
    void searchRadarBuildsEntityTracksAtScanCadenceAndCoastsBetweenRevisits() {
        LodWorld world = worldWithShip("search-world", new Vec3d(0.0, 0.0, 1_000.0), Vec3d.ZERO);
        GameplayRadarProfile profile = GameplayRadarProfile.navalSearch();
        // The search radar raster-scans line by line: row 0 starts at the left sector edge and
        // sweeps to +az; the beam is on boresight (az 0) at the middle of row 0 and on the
        // lowest elevation row (close to the horizon), which keeps the sea-level ship inside
        // the cone and the measured azimuth exactly on target.
        long rowHalfNanos = (long) (0.5 * profile.scanPeriodNanos() / profile.elevationRows());
        RadarPlatformState platform = platform("search-radar", rowHalfNanos, Vec3d.ZERO);

        SearchRadarFrame first = world.updateSearchRadar(new SearchRadarRequest(platform, profile));
        SearchRadarFrame held = world.updateSearchRadar(new SearchRadarRequest(
                platform("search-radar", rowHalfNanos + 10_000_000L, Vec3d.ZERO), profile
        ));
        SearchRadarFrame away = world.updateSearchRadar(new SearchRadarRequest(
                platform("search-radar", rowHalfNanos + 2_500_000_000L, Vec3d.ZERO), profile
        ));

        assertTrue(first.updated());
        assertEquals(GameplayRadarMode.TRACK_WHILE_SCAN, first.mode());
        assertEquals("ship", first.tracks().get(0).targetId());
        assertEquals(0.0, first.tracks().get(0).signedAzimuthRadians(), 1.0e-6);
        assertFalse(held.updated());
        assertFalse(away.tracks().isEmpty());
        assertTrue(away.tracks().get(0).coasting());
    }

    @Test
    void fireControlRadarLocksDirectEntityEmitsRawBearingAndBreaksAfterCoast() {
        LodWorld world = worldWithShip(
                "fire-control-world", new Vec3d(0.0, 0.0, 1_200.0), new Vec3d(30.0, 0.0, 0.0)
        );
        GameplayRadarProfile profile = GameplayRadarProfile.navalFireControl();
        FireControlRadarRequest request = new FireControlRadarRequest(
                platform("fire-control-radar", 1_000_000_000L, Vec3d.ZERO),
                profile, "ship"
        );

        FireControlRadarResult locked = world.updateFireControlRadar(request);
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, locked.mode());
        assertEquals("ship", locked.track().targetId());
        assertNotNull(locked.targetDirection());
        assertTrue(locked.targetDirection().z() > 0.9);

        world.removePhysicalEntity("ship");
        FireControlRadarResult coast = world.updateFireControlRadar(new FireControlRadarRequest(
                platform("fire-control-radar", 1_100_000_000L, Vec3d.ZERO),
                profile, "ship"
        ));
        FireControlRadarResult lost = world.updateFireControlRadar(new FireControlRadarRequest(
                platform("fire-control-radar", 2_600_000_001L, Vec3d.ZERO),
                profile, "ship"
        ));

        assertEquals(GameplayRadarMode.COAST, coast.mode());
        assertTrue(coast.track().coasting());
        assertEquals(GameplayRadarMode.LOST, lost.mode());
        assertTrue(lost.track() == null);
    }

    @Test
    void fireControlRadarContinuouslyIlluminatesAfterLock() {
        LodWorld world = worldWithShip(
                "illumination-world", new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO
        );
        GameplayRadarProfile profile = GameplayRadarProfile.navalFireControl();
        FireControlRadarRequest request = new FireControlRadarRequest(
                platform("illumination-radar", 1_000_000_000L, Vec3d.ZERO),
                profile, "ship"
        );

        FireControlRadarResult acquired = world.updateFireControlRadar(request);
        FireControlRadarResult illuminated = world.updateFireControlRadar(new FireControlRadarRequest(
                platform("illumination-radar", 1_100_000_000L, Vec3d.ZERO),
                profile, "ship"
        ));

        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, illuminated.mode());
        assertEquals("ship", illuminated.track().targetId());
        assertTrue(
                illuminated.queryResult().occlusionRaysUsed()
                        > acquired.queryResult().occlusionRaysUsed(),
                "locked fire-control updates must run multiple illumination sub-beams"
        );
    }

    @Test
    void activeRadarSeekerAcquiresEntityAndEmitsRawBearingBeforeCoastAndLoss() {
        LodWorld world = worldWithShip(
                "seeker-world", new Vec3d(250.0, 0.0, 5_000.0), new Vec3d(10.0, 0.0, -15.0)
        );
        GameplayRadarProfile profile = GameplayRadarProfile.activeMissileSeeker();
        RadarPlatformState platform = platform(
                "active-seeker", 1_000_000_000L, new Vec3d(0.0, 0.0, 400.0)
        );
        ActiveRadarSeekerRequest request = new ActiveRadarSeekerRequest(
                platform, profile, "ship"
        );

        ActiveRadarSeekerResult acquired = world.updateActiveRadarSeeker(request);
        assertEquals(GameplayRadarMode.SEEKER_TRACK, acquired.mode());
        assertEquals("ship", acquired.lockedTargetId());
        assertNotNull(acquired.targetDirection());
        assertTrue(acquired.targetDirection().z() > 0.9);
        assertTrue(acquired.track().measuredRange() > 0.0);

        world.removePhysicalEntity("ship");
        ActiveRadarSeekerResult coast = world.updateActiveRadarSeeker(new ActiveRadarSeekerRequest(
                platform("active-seeker", 1_100_000_000L, new Vec3d(0.0, 0.0, 400.0)),
                profile, "ship"
        ));
        ActiveRadarSeekerResult lost = world.updateActiveRadarSeeker(new ActiveRadarSeekerRequest(
                platform("active-seeker", 1_750_000_001L, new Vec3d(0.0, 0.0, 400.0)),
                profile, "ship"
        ));

        assertEquals(GameplayRadarMode.COAST, coast.mode());
        assertEquals(GameplayRadarMode.LOST, lost.mode());
        assertTrue(lost.lockedTargetId() == null);
    }

    @Test
    void radarTargetStateComesDirectlyFromGameEntity() {
        Vec3d position = new Vec3d(20.0, 3.0, 900.0);
        Vec3d velocity = new Vec3d(4.0, 0.0, -12.0);
        LodWorld world = worldWithShip("target-state-world", position, velocity);

        var target = world.radarTargetState("ship").orElseThrow();

        assertEquals(position, target.position());
        assertEquals(velocity, target.velocity());
        assertEquals(4_800.0, target.radarCrossSection(), 1.0e-9);
        assertFalse(target.decoy());
    }

    @Test
    void fireControlRadarRejectsTargetsOutsideGimbal() {
        LodWorld world = worldWithShip(
                "gimbal-world", new Vec3d(2_000.0, 0.0, 100.0), Vec3d.ZERO
        );
        FireControlRadarResult result = world.updateFireControlRadar(new FireControlRadarRequest(
                platform("gimbal-radar", 1_000_000_000L, Vec3d.ZERO),
                GameplayRadarProfile.navalFireControl(), "ship"
        ));

        assertEquals(GameplayRadarMode.LOST, result.mode());
        assertEquals("outside gimbal", result.status());
        assertTrue(result.track() == null);
    }

    @Test
    void activeSeekerChaffResistanceChangesEntitySelection() {
        LodWorld susceptibleWorld = worldWithShip(
                "susceptible-world", new Vec3d(0.0, 0.0, 5_000.0), Vec3d.ZERO
        );
        susceptibleWorld.putRadarDecoySource(new RadarDecoySource(
                "chaff", new Vec3d(0.0, 0.0, 4_200.0), Vec3d.ZERO,
                20.0, 800.0, 4.0, 0.0, 10.0, 1L
        ));
        ActiveRadarSeekerResult susceptible = susceptibleWorld.updateActiveRadarSeeker(
                new ActiveRadarSeekerRequest(
                        platform("susceptible-seeker", 1_000_000_000L, new Vec3d(0.0, 0.0, 400.0)),
                        GameplayRadarProfile.activeMissileSeeker().withChaffResistance(0.0),
                        null
                )
        );

        LodWorld resistantWorld = worldWithShip(
                "resistant-world", new Vec3d(0.0, 0.0, 5_000.0), Vec3d.ZERO
        );
        resistantWorld.putRadarDecoySource(new RadarDecoySource(
                "chaff", new Vec3d(0.0, 0.0, 4_200.0), Vec3d.ZERO,
                20.0, 800.0, 4.0, 0.0, 10.0, 1L
        ));
        ActiveRadarSeekerResult resistant = resistantWorld.updateActiveRadarSeeker(
                new ActiveRadarSeekerRequest(
                        platform("resistant-seeker", 1_000_000_000L, new Vec3d(0.0, 0.0, 400.0)),
                        GameplayRadarProfile.activeMissileSeeker().withChaffResistance(1.0),
                        null
                )
        );

        assertEquals("chaff", susceptible.lockedTargetId());
        assertEquals("ship", resistant.lockedTargetId());
    }

    private static LodWorld worldWithShip(String worldId, Vec3d position, Vec3d velocity) {
        LodWorld world = new LodWorld(worldId, 4.0, () -> {});
        // These tests assert exact pass-through values on the game entity; pin poses at
        // their sampled instant so wall-clock pose extrapolation cannot jitter them.
        world.setPoseExtrapolationCapNanosForSimulation(0L);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                SHIP_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("ship", RadarSignature.uniform(800.0));
        return world;
    }

    private static RadarPlatformState platform(String radarId, long timestamp, Vec3d velocity) {
        return new RadarPlatformState(
                radarId, "ownship", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                velocity, timestamp, timestamp / 1_000_000L
        );
    }
}
