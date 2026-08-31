package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarScatterer;
import com.verr1.simlib.core.radar.RadarScattering;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.DihedralScattererExtractor;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarScatteringModelTest {
    @Test
    void aspectLobeIsUnityAtNormalIncidenceAndBoostsGrazing() {
        assertEquals(
                1.0,
                RadarScattering.aspectLobe(1.0, 4.0, 0.15, 0.5),
                1.0e-9
        );

        double grazing = RadarScattering.aspectLobe(0.05, 4.0, 0.15, 0.5);
        double legacySpecularOnly = Math.pow(0.05, 4.0);

        assertTrue(grazing > 100.0 * legacySpecularOnly);
    }

    @Test
    void twoPathFactorHasNullAndLobeAtPredictableRanges() {
        assertEquals(1.0, RadarScattering.twoPathFactor(0.0, 50.0, 1_000.0, 0.03, 0.75));
        assertEquals(1.0, RadarScattering.twoPathFactor(50.0, -1.0, 1_000.0, 0.03, 0.75));

        double nullRange = 2.0 * 50.0 * 50.0 / 0.03;
        double nullFactor = RadarScattering.twoPathFactor(50.0, 50.0, nullRange, 0.03, 1.0);
        assertTrue(nullFactor < 1.0e-6, "expected deep null, got " + nullFactor);

        double lobeRange = 2.0 * 2.0 * 50.0 * 50.0 / 0.03;
        double lobeFactor = RadarScattering.twoPathFactor(50.0, 50.0, lobeRange, 0.03, 1.0);
        assertTrue(lobeFactor > 8.0, "expected lobe peak, got " + lobeFactor);
    }

    @Test
    void clutterLeakFollowsRangeBinAndDopplerNotch() {
        assertEquals(1.0, RadarScattering.clutterLeak(0, true, 0.18), 1.0e-9);
        assertEquals(0.18, RadarScattering.clutterLeak(0, false, 0.18), 1.0e-9);
        assertEquals(0.25, RadarScattering.clutterLeak(1, true, 0.18), 1.0e-9);
        assertEquals(0.0, RadarScattering.clutterLeak(2, true, 0.18), 1.0e-9);
    }

    @Test
    void extractorFindsSameBlockAndDiagonalDihedrals() {
        SensorMaterialRegistry materials = new SensorMaterialRegistry();
        List<RadarScatterer> sameBlock = DihedralScattererExtractor.extract(
                List.of(
                        gridFace(0, 0, 0, SensorFace.UP),
                        gridFace(0, 0, 0, SensorFace.NORTH)
                ),
                materials
        );
        assertEquals(1, sameBlock.size());

        RadarScatterer scatterer = sameBlock.get(0);
        Vec3d bisectorDirection = new Vec3d(0.0, Math.sqrt(0.5), -Math.sqrt(0.5));
        assertEquals(1.0, scatterer.aspectResponse(bisectorDirection), 1.0e-9);
        assertEquals(0.0, scatterer.aspectResponse(new Vec3d(0.0, -1.0, 0.0)));
        assertEquals(0.0, scatterer.aspectResponse(new Vec3d(1.0, 0.0, 0.0)));

        List<RadarScatterer> diagonal = DihedralScattererExtractor.extract(
                List.of(
                        gridFace(0, 0, 0, SensorFace.UP),
                        gridFace(0, 1, -1, SensorFace.SOUTH)
                ),
                materials
        );
        assertEquals(1, diagonal.size());
        Vec3d diagonalBisector = new Vec3d(0.0, Math.sqrt(0.5), Math.sqrt(0.5));
        assertEquals(1.0, diagonal.get(0).aspectResponse(diagonalBisector), 1.0e-9);

        List<RadarScatterer> hidden = DihedralScattererExtractor.extract(
                List.of(
                        new ExposedGridFace(0, 0, 0, SensorFace.UP, 300.0, 0.0f, false),
                        gridFace(0, 0, 0, SensorFace.NORTH)
                ),
                materials
        );
        assertTrue(hidden.isEmpty());
    }

    @Test
    void cornerEntityOutshinesFlatPlateFromBisectorDirection() {
        LodWorld world = new LodWorld("radar-scatter", 4.0, () -> {});
        world.putPhysicalEntity(mappedEntity(
                "corner", new Vec3d(0.0, 0.0, 100.0),
                List.of(
                        gridFace(0, 0, 0, SensorFace.UP),
                        gridFace(0, 0, 0, SensorFace.NORTH)
                )
        ));
        world.putPhysicalEntity(mappedEntity(
                "plate", new Vec3d(4.0, 0.0, 100.0),
                List.of(gridFace(0, 0, 0, SensorFace.UP))
        ));

        RadarEcho corner = echoFor(world, "corner");
        RadarEcho plate = echoFor(world, "plate");

        assertTrue(corner.effectiveCrossSection() > 4.0 * plate.effectiveCrossSection(),
                "corner rcs=" + corner.effectiveCrossSection()
                        + " plate rcs=" + plate.effectiveCrossSection());
    }

    private static RadarEcho echoFor(LodWorld world, String targetId) {
        RadarQuery query = new RadarQuery(
                "scatter-radar", new Vec3d(0.0, 70.0, 30.0),
                new Vec3d(0.0, -Math.sqrt(0.5), Math.sqrt(0.5)),
                new Vec3d(0.0, Math.sqrt(0.5), Math.sqrt(0.5)), Vec3d.ZERO,
                Math.toRadians(30.0), 1_000.0,
                100_000_000.0, 1.0, 1.0, 0.03,
                1.0e-12, 0.0, RadarWaveform.FMCW, 8, 192, 3,
                "radar-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), 9L
        );
        return world.queryRadar(query).echoes().stream()
                .filter(echo -> echo.targetId().equals(targetId))
                .findFirst()
                .orElseThrow();
    }

    private static PhysicalCubeEntity mappedEntity(
            String entityId,
            Vec3d position,
            List<ExposedGridFace> faces
    ) {
        PhysicalCubeEntity entity = new PhysicalCubeEntity(
                entityId, PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.identity(position),
                SixFaceSignalTexture.blank(4),
                faces
        );
        return SurfaceTextureMapper.ensureMapped(entity, new SensorMaterialRegistry());
    }

    private static ExposedGridFace gridFace(int x, int y, int z, SensorFace face) {
        return new ExposedGridFace(
                x, y, z, face, 300.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID, 1.0
        );
    }
}
