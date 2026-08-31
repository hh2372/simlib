package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrDecoySource;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameplayInfraredAndTrackingTest {
    @Test
    void mappedFaceTemperatureIsTheOnlyShipSignalForBothInfraredBands() {
        SensorMaterialRegistry materials = new SensorMaterialRegistry();
        PhysicalCubeEntity hotMetal = SurfaceTextureMapper.ensureMapped(
                thermalBody(2_000.0), materials
        );
        FaceSignalTexture north = hotMetal.texture().face(SensorFace.NORTH);
        float mwir = north.totalBandContrast(IrSensorProfile.gameplayBalancedMwir());
        float lwir = north.totalBandContrast(IrSensorProfile.gameplayBalancedLwir());

        assertEquals(2_000.0, north.temperatureKelvinAt(1, 1), 1.0e-6);
        assertTrue(mwir > lwir);
        assertEquals(
                InfraredThermalModel.positiveContrast(2_000.0, 288.0, IrBand.MWIR) * 0.25,
                mwir, 1.0e-3
        );
    }

    @Test
    void infraredBackgroundNoiseIsReplayDeterministic() {
        LodWorld world = new LodWorld("ir-noise", 4.0, () -> {});
        LodWorld replayWorld = new LodWorld("different-world-id", 4.0, () -> {});
        world.setSensorNoiseSeed(9876L);
        replayWorld.setSensorNoiseSeed(9876L);
        IrSeekerFrameQuery query = irQuery(11L);

        IrSeekerFrameResult first = world.queryIrSeekerFrame(query);
        IrSeekerFrameResult replay = world.queryIrSeekerFrame(query);
        IrSeekerFrameResult networkReplay = replayWorld.queryIrSeekerFrame(query);
        IrSeekerFrameResult next = world.queryIrSeekerFrame(irQuery(12L));

        assertArrayEquals(first.radiance(), replay.radiance());
        assertArrayEquals(first.radiance(), networkReplay.radiance());
        assertFalse(Arrays.equals(first.radiance(), next.radiance()));
        assertEquals(IrBand.LWIR, first.band());
    }

    @Test
    void flareEntersNormalInfraredFrameAndExpiresByLifetime() {
        LodWorld world = new LodWorld("ir-decoy", 4.0, () -> {});
        world.putIrDecoySource(new IrDecoySource(
                "flare", new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO,
                1.0, 1_200.0, 290.0, 20.0,
                0.5, 5.0, 1L
        ));
        IrSeekerFrameResult active = world.queryIrSeekerFrame(irQuery(5L));

        world.putIrDecoySource(new IrDecoySource(
                "flare", new Vec3d(0.0, 0.0, 100.0), Vec3d.ZERO,
                1.0, 1_200.0, 290.0, 20.0,
                5.0, 5.0, 2L
        ));
        IrSeekerFrameResult expired = world.queryIrSeekerFrame(irQuery(5L));

        assertTrue(contrast(active) > 0.0);
        assertEquals(0.0, contrast(expired), 1.0e-9);
    }

    private static double contrast(IrSeekerFrameResult result) {
        double sum = 0.0;
        for (int i = 0; i < result.radiance().length; i++) {
            sum += Math.max(0.0, result.radiance()[i] - result.background()[i]);
        }
        return sum;
    }

    private static IrSeekerFrameQuery irQuery(long epoch) {
        return new IrSeekerFrameQuery(
                "gameplay-ir", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0), Math.toRadians(25.0),
                1_000.0, 16, 16, 16, 32, 192,
                "platform", 0.5,
                IrSensorProfile.gameplayBalancedLwir(), epoch
        );
    }

    private static PhysicalCubeEntity thermalBody(double temperatureKelvin) {
        return new PhysicalCubeEntity(
                "hot-metal", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 100.0)),
                SixFaceSignalTexture.blank(4),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, temperatureKelvin, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ))
        );
    }

}
