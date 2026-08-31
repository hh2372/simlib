package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarEmission;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetAttributeClassifier;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the emission -> RWR path that turns radar activity into receiver warnings, plus the
 * factory defaults and neutral target classification the platform layer relies on.
 */
class RadarEmissionRwrLinkTest {
    @Test
    void searchSweepIsRecordedAsEmissionAndWarnsOtherReceivers() {
        LodWorld world = new LodWorld("emission-search", 4.0, () -> {});
        putTarget(world, "sweep-target", new Vec3d(0.0, 20.0, 400.0));

        world.updateSearchRadar(new SearchRadarRequest(
                platform("emitter-search", 2_000_000_000L),
                GameplayRadarProfile.navalSearch()
        ));

        List<RadarEmission> emissions = world.radarEmissions();
        assertEquals(1, emissions.size());
        assertEquals("emitter-search", emissions.get(0).radarId());
        assertFalse(emissions.get(0).lockIllumination());

        List<RadarRwrWarning> warnings = world.updateRadarWarnings(
                "hostile-rwr",
                new Vec3d(0.0, 20.0, 600.0),
                new Vec3d(0.0, 0.0, -1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Set.of(),
                2_100_000_000L
        );
        assertEquals(1, warnings.size());
        assertEquals("emitter-search", warnings.get(0).radarId());
        assertFalse(warnings.get(0).lockSignal());
        assertEquals(warnings, world.radarRwrSensor().warnings("hostile-rwr"));

        assertTrue(world.updateRadarWarnings(
                "own-platform",
                new Vec3d(0.0, 20.0, 600.0),
                new Vec3d(0.0, 0.0, -1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Set.of("emitter-search"),
                2_100_000_000L
        ).isEmpty());
    }

    @Test
    void fireControlLockRaisesLockIlluminationWarning() {
        LodWorld world = new LodWorld("emission-lock", 4.0, () -> {});
        putTarget(world, "lock-target", new Vec3d(0.0, 0.0, 500.0));
        world.putRadarTargetAttributes(
                "lock-target",
                RadarTargetAttributes.of(TargetFaction.HOSTILE, RadarTargetType.SHIP, 0.8)
        );

        lock(world, 10_000_000L);
        assertEquals(
                GameplayRadarMode.SINGLE_TARGET_TRACK,
                lock(world, 2_000_000_000L).mode()
        );

        List<RadarEmission> emissions = world.radarEmissions();
        assertEquals(1, emissions.size());
        assertTrue(emissions.get(0).lockIllumination());

        List<RadarRwrWarning> warnings = world.updateRadarWarnings(
                "target-rwr",
                new Vec3d(0.0, 0.0, 500.0),
                new Vec3d(0.0, 0.0, -1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Set.of(),
                2_100_000_000L
        );
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).lockSignal());
        assertTrue(warnings.get(0).threatLevel() > 0.5);
    }

    @Test
    void factoryProfilesShipWithCfarEnabled() {
        assertTrue(RadarSensorProfile.gameplayBalanced().cfarEnabled());
        assertTrue(GameplayRadarProfile.navalSearch().processingProfile().cfarEnabled());
        assertTrue(GameplayRadarProfile.navalFireControl().processingProfile().cfarEnabled());
        assertTrue(
                GameplayRadarProfile.activeMissileSeeker().processingProfile().cfarEnabled()
        );
    }

    @Test
    void vesselClassifierMapsCrewAndVolumeToNeutralAttributes() {
        RadarTargetAttributes crewed = RadarTargetAttributeClassifier.forVessel(
                true, 4_000.0, "vs:ship:1"
        );
        assertEquals(TargetFaction.FRIEND, crewed.faction());
        assertEquals(RadarTargetType.SHIP, crewed.targetType());
        assertEquals("vs:ship:1", crewed.displayName());
        assertTrue(crewed.friendly());

        RadarTargetAttributes empty = RadarTargetAttributeClassifier.forVessel(
                false, 0.0, "vs:ship:2"
        );
        assertEquals(TargetFaction.UNKNOWN, empty.faction());
        assertEquals(
                RadarTargetAttributeClassifier.MINIMUM_VESSEL_THREAT,
                empty.threatLevel(),
                1.0e-9
        );
        assertTrue(empty.hostileOrUnknown());

        assertEquals(
                1.0,
                RadarTargetAttributeClassifier.vesselThreatLevel(
                        RadarTargetAttributeClassifier.THREAT_SATURATION_VOLUME_BLOCKS * 4.0
                ),
                1.0e-9
        );
        assertTrue(
                RadarTargetAttributeClassifier.vesselThreatLevel(8_000.0)
                        > RadarTargetAttributeClassifier.vesselThreatLevel(2_000.0)
        );
    }

    private static FireControlRadarResult lock(LodWorld world, long timestampNanos) {
        return world.updateFireControlRadar(new FireControlRadarRequest(
                platform("emitter-fire-control", timestampNanos),
                GameplayRadarProfile.navalFireControl()
                        .withOperatingMode(RadarOperatingMode.SRC),
                "lock-target"
        ));
    }

    private static RadarPlatformState platform(String radarId, long timestampNanos) {
        return new RadarPlatformState(
                radarId,
                null,
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Vec3d.ZERO,
                timestampNanos,
                0L
        );
    }

    private static void putTarget(LodWorld world, String id, Vec3d position) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-2.0, -2.0, -2.0),
                        new Vec3d(2.0, 2.0, 2.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        position,
                        Matrix3d.IDENTITY,
                        Vec3d.ZERO,
                        Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature(id, RadarSignature.uniform(120.0));
    }
}
