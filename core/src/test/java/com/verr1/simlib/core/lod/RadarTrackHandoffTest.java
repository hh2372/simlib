package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetMemory;
import com.verr1.simlib.core.radar.RadarTargetState;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.radar.RadarTrackHandoffStatus;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarTrackHandoffTest {
    @Test
    void sharedMemoryProducesOneFusedWorldTrackAndCompletesHandoff() {
        RadarTargetMemory memory = new RadarTargetMemory();
        RadarTargetState state = new RadarTargetState(
                "handoff-ship",
                new Vec3d(200.0, 0.0, 1_500.0),
                new Vec3d(10.0, 0.0, 0.0),
                10.0,
                500.0,
                false,
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.7)
        );

        memory.observe("search-radar", state, 1_000_000_000L);
        assertEquals(1, memory.worldTracks().size());
        assertEquals("search-radar", memory.worldTrack("handoff-ship").orElseThrow().lastRadarId());

        var handoff = memory.handoff(
                "handoff-ship", "search-radar", "fire-control", 2_000_000_000L
        );

        assertEquals(RadarTrackHandoffStatus.COMPLETE, handoff.status());
        assertTrue(handoff.continuityConfirmed());
        assertEquals("handoff-ship", handoff.targetId());
        assertEquals("fire-control", memory.worldTrack("handoff-ship").orElseThrow().lastRadarId());
        assertEquals(1, memory.worldTracks().size());
    }

    @Test
    void fireControlLockReportsHandoffFromWorldCapture() {
        LodWorld world = new LodWorld("handoff-world", 4.0, () -> {});
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "handoff-target",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-2.0, -2.0, -2.0),
                        new Vec3d(2.0, 2.0, 2.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 30.0, 120.0),
                        com.verr1.simlib.core.math.Matrix3d.IDENTITY,
                        Vec3d.ZERO,
                        Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature("handoff-target", RadarSignature.uniform(120.0));
        world.putRadarTargetAttributes(
                "handoff-target",
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.6)
        );

        FireControlRadarResult result = world.updateFireControlRadar(
                new FireControlRadarRequest(
                        new RadarPlatformState(
                                "handoff-fire-control",
                                null,
                                Vec3d.ZERO,
                                new Vec3d(0.0, 0.0, 1.0),
                                new Vec3d(0.0, 1.0, 0.0),
                                Vec3d.ZERO,
                                2_000_000_000L,
                                0L
                        ),
                        GameplayRadarProfile.navalFireControl(),
                        "handoff-target"
                )
        );

        assertNotNull(result.handoff());
        assertEquals("handoff-target", result.handoff().targetId());
        assertTrue(
                result.handoff().status() == RadarTrackHandoffStatus.COMPLETE
                        || result.handoff().status() == RadarTrackHandoffStatus.ACTIVE
        );
    }
}
