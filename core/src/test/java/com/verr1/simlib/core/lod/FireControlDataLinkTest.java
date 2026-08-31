package com.verr1.simlib.core.lod;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.DataLinkMessage;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fire-control data link integration: a closed lock uplinks the target's world-space
 * track to the world's shared information platform, where seekerless receivers read it.
 */
class FireControlDataLinkTest {
    @Test
    void fireControlLockPublishesWorldTrackToDataLink() {
        LodWorld world = new LodWorld("datalink-world", 4.0, () -> {});
        // The uplink assertion checks exact pass-through of the written pose; pin poses
        // so wall-clock pose extrapolation cannot jitter the uplink position.
        world.setPoseExtrapolationCapNanosForSimulation(0L);
        putShip(world, new Vec3d(0.0, 0.0, 1_200.0), new Vec3d(11.0, 0.0, -4.0));

        FireControlRadarRequest request = new FireControlRadarRequest(
                platform("fc-1", 1_000_000_000L),
                GameplayRadarProfile.navalFireControl(), "ship");
        var locked = world.updateFireControlRadar(request);
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, locked.mode());

        DataLinkMessage uplink = world.radarDataLinkLatest("ship", 1_000_000_001L)
                .orElseThrow(() -> new AssertionError(" datalink must carry the lock"));
        assertEquals("fc-1", uplink.radarId());
        assertEquals("ship", uplink.targetId());
        assertEquals(new Vec3d(0.0, 0.0, 1_200.0), uplink.position());
        assertEquals(new Vec3d(11.0, 0.0, -4.0), uplink.velocity());
        assertEquals(1L, uplink.ageNanos(1_000_000_001L));
    }

    @Test
    void nonLockingFireControlDoesNotPublish() {
        LodWorld world = new LodWorld("no-lock-world", 4.0, () -> {});
        putShip(world, new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);

        FireControlRadarRequest request = new FireControlRadarRequest(
                platform("fc-2", 1_000_000_000L),
                GameplayRadarProfile.navalFireControl(), "missing");
        world.updateFireControlRadar(request);

        assertTrue(world.radarDataLinkLatest("missing", 2_000_000_000L).isEmpty());
    }

    @Test
    void clearDismantlesTheSharedInformationPlatform() {
        LodWorld world = new LodWorld("clear-world", 4.0, () -> {});
        putShip(world, new Vec3d(0.0, 0.0, 1_200.0), Vec3d.ZERO);
        world.updateFireControlRadar(new FireControlRadarRequest(
                platform("fc-3", 1_000_000_000L),
                GameplayRadarProfile.navalFireControl(), "ship"));
        assertTrue(world.radarDataLinkLatest("ship", 2_000_000_000L).isPresent());

        world.clear();

        assertTrue(world.radarDataLinkLatest("ship", 2_000_000_000L).isEmpty());
    }

    private static void putShip(LodWorld world, Vec3d position, Vec3d velocity) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-12.0, -4.0, -45.0),
                        new Vec3d(12.0, 4.0, 45.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO),
                SixFaceSignalTexture.blank(1),
                List.of()));
        world.putRadarSignature("ship", RadarSignature.uniform(800.0));
    }

    private static RadarPlatformState platform(String radarId, long timestamp) {
        return new RadarPlatformState(
                radarId, "ownship", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO, timestamp, timestamp / 1_000_000L);
    }
}
