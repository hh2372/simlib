package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarIffAndAttributesTest {
    @Test
    void attributesFlowIntoEchoTrackAndLockGate() {
        LodWorld world = new LodWorld("iff-test", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "iff-target",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-2.0, -2.0, -2.0),
                        new Vec3d(2.0, 2.0, 2.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0),
                        com.verr1.simlib.core.math.Matrix3d.IDENTITY,
                        Vec3d.ZERO,
                        Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("iff-target", RadarSignature.uniform(120.0));
        world.putRadarTargetAttributes(
                "iff-target",
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.8)
        );

        RadarQueryResult query = world.queryRadar(query());
        assertEquals(TargetFaction.HOSTILE, query.echoes().get(0).attributes().faction());
        assertEquals(RadarTargetType.SHIP, query.echoes().get(0).attributes().targetType());

        FireControlRadarResult hostile = lock(world, 10_000_000L);
        assertEquals(GameplayRadarMode.SINGLE_TARGET_TRACK, hostile.mode());
        assertEquals(TargetFaction.HOSTILE, hostile.track().attributes().faction());

        world.putRadarTargetAttributes(
                "iff-target",
                RadarTargetAttributes.of(TargetFaction.FRIEND, RadarTargetType.SHIP, 0.2)
        );
        FireControlRadarResult friendly = lock(world, 200_000_000L);
        assertEquals(GameplayRadarMode.LOST, friendly.mode());
        assertTrue(friendly.status().contains("friendly"));
    }

    private static FireControlRadarResult lock(LodWorld world, long timestampNanos) {
        RadarPlatformState platform = new RadarPlatformState(
                "iff-fire-control",
                null,
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                timestampNanos,
                0L
        );
        return world.updateFireControlRadar(new FireControlRadarRequest(
                platform,
                GameplayRadarProfile.navalFireControl(),
                "iff-target"
        ));
    }

    private static RadarQuery query() {
        return new RadarQuery(
                "iff-radar",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                Math.toRadians(20.0),
                4_000.0,
                100_000_000.0,
                1.0,
                1.0,
                0.03,
                1.0e-12,
                4.0,
                RadarWaveform.FMCW,
                16,
                128,
                2,
                null,
                0.5,
                com.verr1.simlib.core.radar.RadarSensorProfile.gameplayBalanced(),
                0L,
                Math.toRadians(4.0),
                Math.toRadians(4.0)
        );
    }
}
