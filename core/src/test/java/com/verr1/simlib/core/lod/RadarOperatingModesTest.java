package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarScanPattern;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarOperatingModesTest {
    @Test
    void pulseDopplerSuppressesStaticContactWhileSrcKeepsBoth() {
        LodWorld world = new LodWorld("radar-mode-test", 4.0, () -> {});
        putTarget(world, "static", new Vec3d(0.0, 30.0, 120.0), Vec3d.ZERO);
        putTarget(world, "moving", new Vec3d(18.0, 30.0, 120.0), new Vec3d(60.0, 0.0, 0.0));

        SearchRadarFrame src = scan(
                world,
                "mode-src",
                GameplayRadarProfile.navalSearch().withOperatingMode(RadarOperatingMode.SRC)
        );
        SearchRadarFrame pd = scan(
                world,
                "mode-pd",
                GameplayRadarProfile.navalSearch().withOperatingMode(RadarOperatingMode.PD)
        );

        assertTrue(
                src.tracks().stream().anyMatch(track -> track.targetId().equals("static")),
                "src tracks=" + src.tracks() + " detections=" + src.queryResult().detections()
        );
        assertTrue(src.tracks().stream().anyMatch(track -> track.targetId().equals("moving")));
        assertTrue(pd.tracks().stream().noneMatch(track -> track.targetId().equals("static")));
        assertTrue(pd.tracks().stream().anyMatch(track -> track.targetId().equals("moving")));
    }

    @Test
    void profileModeAndPatternFlowIntoQueryAndFrame() {
        GameplayRadarProfile profile = GameplayRadarProfile.navalSearch()
                .withOperatingMode(RadarOperatingMode.HDN)
                .withScanPattern(RadarScanPattern.NARROW_SECTOR)
                .withSectorAzimuthHalfAngle(Math.toRadians(12.0));

        assertEquals(RadarOperatingMode.HDN, profile.operatingMode());
        assertEquals(RadarScanPattern.NARROW_SECTOR, profile.scanPattern());
        assertEquals(Math.toRadians(12.0), profile.effectiveSearchAzimuthHalfAngle(), 1.0e-9);
        assertTrue(profile.query(platform("query", 1L), new Vec3d(0.0, 0.0, 1.0), 0.1)
                .operatingMode() == RadarOperatingMode.HDN);
        assertTrue(profile.query(platform("query", 1L), new Vec3d(0.0, 0.0, 1.0), 0.1)
                .scanPattern() == RadarScanPattern.NARROW_SECTOR);
    }

    private static SearchRadarFrame scan(LodWorld world, String radarId, GameplayRadarProfile profile) {
        return world.updateSearchRadar(new SearchRadarRequest(
                platform(radarId, 2_000_000_000L),
                profile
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

    private static void putTarget(
            LodWorld world,
            String id,
            Vec3d position,
            Vec3d velocity
    ) {
        world.putPhysicalEntity(new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-2.0, -2.0, -2.0),
                        new Vec3d(2.0, 2.0, 2.0)
                ),
                BodyTransformSnapshot.fromRotationMatrix(
                        position,
                        com.verr1.simlib.core.math.Matrix3d.IDENTITY,
                        velocity,
                        Vec3d.ZERO
                ),
                SixFaceSignalTexture.blank(1),
                List.of()
        ));
        world.putRadarSignature(id, RadarSignature.uniform(120.0));
    }
}
