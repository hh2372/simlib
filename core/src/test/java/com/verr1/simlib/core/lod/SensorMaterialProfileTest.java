package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetIndex;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensorMaterialProfileTest {
    @Test
    void balancedRegistryProvidesDistinctRadarAndInfraredProperties() {
        SensorMaterialRegistry registry = new SensorMaterialRegistry();

        SensorMaterialProfile metal = registry.get(SensorMaterialProfile.METAL_ID);
        SensorMaterialProfile vegetation = registry.get(SensorMaterialProfile.VEGETATION_ID);

        assertTrue(metal.radarReflectivity() > vegetation.radarReflectivity());
        assertTrue(vegetation.radarTransmission() > metal.radarTransmission());
        assertTrue(vegetation.lwirEmissivity() > metal.lwirEmissivity());
    }

    @Test
    void exposedMaterialBuildsAutomaticDirectionalRadarSignature() {
        PhysicalCubeEntity entity = body(List.of(
                new ExposedGridFace(
                        0, 0, 0, SensorFace.NORTH, 310.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID, 2.0
                ),
                new ExposedGridFace(
                        1, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true,
                        SensorMaterialProfile.ROCK_ID
                )
        ));

        RadarTargetIndex index = RadarTargetIndex.build(
                List.of(entity), Map.of(), new SensorMaterialRegistry()
        );
        RadarTargetIndex.Target target = index.candidates(Vec3d.ZERO, 100.0).get(0);

        assertEquals(2.55, target.signature().surfaceMap().crossSection(SensorFace.NORTH), 1.0e-6);
        assertEquals(0.0, target.signature().surfaceMap().crossSection(SensorFace.SOUTH), 1.0e-9);
    }

    @Test
    void mappedSurfaceOverridesLegacyExplicitRadarSignature() {
        PhysicalCubeEntity entity = body(List.of(new ExposedGridFace(
                0, 0, 0, SensorFace.NORTH, 310.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID
        )));
        RadarSignature explicit = RadarSignature.uniform(25.0);

        RadarTargetIndex index = RadarTargetIndex.build(
                List.of(entity), Map.of(entity.entityId(), explicit), new SensorMaterialRegistry()
        );

        RadarSignature derived = index.candidates(Vec3d.ZERO, 100.0).get(0).signature();
        assertEquals(1.0, derived.surfaceMap().crossSection(SensorFace.NORTH), 1.0e-6);
        assertEquals(0.0, derived.surfaceMap().crossSection(SensorFace.SOUTH), 1.0e-6);
    }

    private static PhysicalCubeEntity body(List<ExposedGridFace> faces) {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-1.0, -1.0, -1.0),
                new Vec3d(2.0, 1.0, 1.0)
        );
        return new PhysicalCubeEntity(
                "material-target",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 10.0)),
                SixFaceSignalTexture.blank(1),
                faces
        );
    }
}
