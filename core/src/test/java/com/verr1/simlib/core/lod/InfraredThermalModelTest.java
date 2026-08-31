package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.InfraredRadianceLut;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.SignalTargetIndex;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfraredThermalModelTest {
    @Test
    void faceTemperatureFeedsBothBandRadiances() {
        FaceSignalTexture texture = FaceSignalTexture.blank(1);

        texture.addTemperatureSample(0, 0, 408.0, 0.0f, true);

        assertEquals(408.0, texture.temperatureKelvinAt(0, 0), 1.0e-6);
        assertEquals(
                InfraredThermalModel.relativeRadiance(408.0, IrBand.MWIR) * 0.85,
                texture.visibleBandRadianceAt(0, 0, IrBand.MWIR), 2.0e-6
        );
        assertEquals(
                InfraredThermalModel.relativeRadiance(408.0, IrBand.LWIR) * 0.90,
                texture.visibleBandRadianceAt(0, 0, IrBand.LWIR), 1.0e-6
        );
    }

    @Test
    void explicitFaceTemperatureFeedsMappedPhysicalEntity() {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)
        );
        PhysicalCubeEntity raw = new PhysicalCubeEntity(
                "temperature-only", PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 10.0)),
                SixFaceSignalTexture.blank(1),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, 600.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ))
        );
        PhysicalCubeEntity mapped = SurfaceTextureMapper.ensureMapped(
                raw, new SensorMaterialRegistry()
        );

        assertEquals(600.0,
                mapped.texture().face(SensorFace.NORTH).temperatureKelvinAt(0, 0), 1.0e-6);
        assertTrue(mapped.texture().totalBandRadiance(IrBand.LWIR) > 0.0f);
        assertFalse(SignalTargetIndex.build(
                List.of(mapped), List.of(), List.of(), 1L
        ).isEmpty());
    }

    @Test
    void environmentMaterialUsesTheSameTemperatureRadianceAndEmissivity() {
        SensorMaterialProfile halfEmissiveGround = new SensorMaterialProfile(
                "test-ground", 0.0, 1.0, 0.0, 0.5, 0.5, 0.0, 300.0
        );

        assertEquals(300.0, halfEmissiveGround.defaultSurfaceTemperatureKelvin(), 1.0e-9);
        assertEquals(
                0.5,
                InfraredRadianceLut.relativeRadiance(
                        halfEmissiveGround.defaultSurfaceTemperatureKelvin(), IrBand.LWIR
                ) * halfEmissiveGround.lwirEmissivity(),
                1.0e-9
        );
    }

    @Test
    void minecraftLightLevelMapsOntoTheSharedKelvinScale() {
        assertEquals(293.15, InfraredThermalModel.blockLightToKelvin(0), 1.0e-9);
        assertEquals(668.15, InfraredThermalModel.blockLightToKelvin(15), 1.0e-9);
    }
}
