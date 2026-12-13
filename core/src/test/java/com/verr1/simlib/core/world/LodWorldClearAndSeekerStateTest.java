package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerMode;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerResultCache;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.PassiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.RadarJammerSource;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetState;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.sensor.SensorLatencyTracker;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * World teardown must drop every piece of per-gameplay state: all five radar controller
 * kinds (including SARH and passive seekers), jammers, target attributes, target memory,
 * entity surface states and trajectory history, plus per-seeker bookkeeping (search tick
 * counters, latency estimates, cached contacts) when a seeker context goes away.
 */
class LodWorldClearAndSeekerStateTest {

    @Test
    void clearDropsAllGameplayRadarControllersIncludingSarhAndPassive() throws Exception {
        LodWorld world = new LodWorld("clear-controllers", 4.0, () -> {});
        world.updateSemiActiveRadarSeeker(new SemiActiveRadarSeekerRequest(
                platform("sarh-1"), GameplayRadarProfile.semiActiveSeeker(), "ship"));
        world.updatePassiveRadarSeeker(new PassiveRadarSeekerRequest(
                platform("passive-1"), GameplayRadarProfile.passiveSeeker(), null));
        assertEquals(1, mapField(world, "semiActiveRadarSeekerControllers").size());
        assertEquals(1, mapField(world, "passiveRadarSeekerControllers").size());

        world.clear();

        assertEquals(0, mapField(world, "searchRadarControllers").size());
        assertEquals(0, mapField(world, "fireControlRadarControllers").size());
        assertEquals(0, mapField(world, "activeRadarSeekerControllers").size());
        assertEquals(0, mapField(world, "semiActiveRadarSeekerControllers").size(),
                "clear() must drop SARH seeker controllers too");
        assertEquals(0, mapField(world, "passiveRadarSeekerControllers").size(),
                "clear() must drop passive seeker controllers too");
    }

    @Test
    void clearDynamicDropsSarhAndPassiveControllers() throws Exception {
        LodWorld world = new LodWorld("clear-dynamic-controllers", 4.0, () -> {});
        world.updateSemiActiveRadarSeeker(new SemiActiveRadarSeekerRequest(
                platform("sarh-1"), GameplayRadarProfile.semiActiveSeeker(), "ship"));
        world.updatePassiveRadarSeeker(new PassiveRadarSeekerRequest(
                platform("passive-1"), GameplayRadarProfile.passiveSeeker(), null));

        world.clearDynamic();

        assertEquals(0, mapField(world, "semiActiveRadarSeekerControllers").size());
        assertEquals(0, mapField(world, "passiveRadarSeekerControllers").size());
    }

    @Test
    void clearDropsJammerAttributesMemorySurfaceStatesAndTrajectory() throws Exception {
        LodWorld world = new LodWorld("clear-gameplay-state", 4.0, () -> {});
        world.putRadarJammerSource(new RadarJammerSource(
                "jammer-1", new Vec3d(0.0, 10.0, 0.0), Vec3d.ZERO,
                1000.0, 5000.0, 0.0, 0.0, true, 1L));
        world.putRadarTargetAttributes("ship", new RadarTargetAttributes(
                TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.8, "ship"));
        world.radarTargetMemory().remember(new RadarTargetState(
                "ship", new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO, 12.0, 50.0, false),
                1_000_000_000L);
        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship",
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                List.of(new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true)),
                List.of(), 4));
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0), Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()));
        assertFalse(world.radarTargetMemory().worldTracks().isEmpty());

        world.clear();

        assertEquals(0, mapField(world, "radarJammers").size());
        assertEquals(0, mapField(world, "radarTargetAttributes").size());
        assertEquals(0, mapField(world, "physicalEntitySurfaceStates").size(),
                "stale surface states must not survive clear() into a re-registered entity");
        assertTrue(world.radarTargetMemory().worldTracks().isEmpty(),
                "radar target memory must not keep tracks of a cleared world");
        EntityTrajectoryHistory history = field(world, "trajectoryHistory");
        assertEquals(0, mapField(history, "tracks").size(),
                "trajectory history must not keep poses of cleared entities");
    }

    @Test
    void clearSeekerStateDropsPerSeekerBookkeeping() throws Exception {
        LodWorld world = new LodWorld("clear-seeker-state", 4.0, () -> {});
        world.searchSeeker(new SeekerQuery(
                "test-ir:player-1",
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0), 100.0,
                SeekerMode.SEARCH,
                new SeekerBudget(8, 1, 8, 4, 4),
                null, "seeker-body", 0.5));
        world.recordIrOutputDelivery("test-ir:player-1", 1_000_000_000L, 1_020_000_000L);
        SeekerResultCache cache = field(world, "seekerResultCache");
        cache.update("clear-seeker-state", new SeekerQuery(
                "test-ir:player-1",
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0), 100.0,
                SeekerMode.SEARCH,
                new SeekerBudget(8, 1, 8, 4, 4),
                null, "seeker-body", 0.5),
                new com.verr1.simlib.core.infrared.SeekerSearchResult(
                        "test-ir:player-1", List.of(), 0, 0, 0, 1L, 1L, 1L), 1L);
        assertEquals(1, mapField(world, "seekerTicks").size());
        assertEquals(1, cache.scopeCount());

        world.clearSeekerState("test-ir:player-1");

        assertEquals(0, mapField(world, "seekerTicks").size());
        assertEquals(0, cache.scopeCount());
        SensorLatencyTracker tracker = field(world, "sensorLatencyTracker");
        assertEquals(0, mapField(tracker, "estimates").size());
    }

    @Test
    void clearGameplayRadarAlsoDropsSeekerBookkeeping() throws Exception {
        LodWorld world = new LodWorld("clear-gameplay-radar-seeker", 4.0, () -> {});
        world.recordRadarOutputDelivery("test-search:player-1", 1_000_000_000L, 1_020_000_000L);
        SensorLatencyTracker tracker = field(world, "sensorLatencyTracker");
        assertEquals(1, mapField(tracker, "estimates").size());

        world.clearGameplayRadar("test-search:player-1");

        assertEquals(0, mapField(tracker, "estimates").size(),
                "controller removal must also drop the radar's latency estimate");
    }

    private static RadarPlatformState platform(String radarId) {
        return new RadarPlatformState(
                radarId, "ownship", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO, 1_000_000_000L, 1_000_000L
        );
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(target);
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> mapField(Object target, String name) throws Exception {
        return (Map<Object, Object>) field(target, name);
    }
}
