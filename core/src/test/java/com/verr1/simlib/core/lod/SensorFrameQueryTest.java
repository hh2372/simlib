package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensorFrameQueryTest {
    private static final BodyBounds BOUNDS = new BodyBounds(
            new Vec3d(-2.0, -2.0, -2.0),
            new Vec3d(2.0, 2.0, 2.0)
    );

    @Test
    void radarAndInfraredShareOneVersionedFrameAndExposeFullChainTiming() {
        LodWorld world = new LodWorld("shared-frame", 4.0, () -> {});
        world.putPhysicalEntity(hotBody("target", Vec3d.ZERO));
        world.putRadarSignature("target", RadarSignature.uniform(10.0));

        SensorFrameBatchResult result = world.querySensorFrame(
                List.of(radarQuery()),
                List.of(irQuery("shared-ir"))
        );

        assertEquals(1, result.radarResults().size());
        assertEquals(1, result.infraredResults().size());
        RadarQueryResult radar = result.radarResults().get(0);
        IrSeekerFrameResult infrared = result.infraredResults().get(0);
        assertEquals(radar.worldVersion(), infrared.worldVersion());
        assertEquals(radar.terrainVersion(), infrared.terrainVersion());
        assertEquals(radar.dynamicVersion(), infrared.dynamicVersion());
        assertEquals(result.timing().captureNanos(), infrared.timing().captureNanos());
        assertTrue(result.timing().indexBuildNanos() >= 0L);
        assertTrue(result.timing().radarNanos() >= 0L);
        assertTrue(result.timing().infraredNanos() >= 0L);
        assertTrue(result.timing().fullChainNanos() > 0L);
        assertEquals(result.timing().fullChainNanos(), infrared.timing().fullChainLatencyNanos());
    }

    @Test
    void infraredImagePredictsMovingTargetToEstimatedOutputTime() {
        LodWorld staticWorld = new LodWorld("static-frame", 4.0, () -> {});
        staticWorld.putPhysicalEntity(hotBody("target", Vec3d.ZERO));
        LodWorld movingWorld = new LodWorld("moving-frame", 4.0, () -> {});
        // Isolate delivery-time prediction from the wall-clock delay while the static
        // reference image warms up; capture extrapolation has its own regression tests.
        movingWorld.setPoseExtrapolationCapNanosForSimulation(0);
        movingWorld.putPhysicalEntity(hotBody("target", new Vec3d(1_000.0, 0.0, 0.0)));

        IrSeekerFrameResult staticFrame = staticWorld.queryIrSeekerFrame(irQuery("static-ir"));
        IrSeekerFrameResult compensatedFrame = movingWorld.queryIrSeekerFrame(irQuery("moving-ir"));

        assertTrue(staticFrame.hasCentroid());
        assertTrue(compensatedFrame.hasCentroid());
        assertTrue(compensatedFrame.centroidU() > staticFrame.centroidU() + 0.05);
        assertTrue(compensatedFrame.timing().compensatedLatencyNanos() > 0L);
        assertTrue(compensatedFrame.timing().fullChainLatencyNanos() > 0L);
    }

    private static PhysicalCubeEntity hotBody(String id, Vec3d velocity) {
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(2);
        texture.fillUniformTemperature(388.0, 0.0f, true);
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0), Matrix3d.IDENTITY, velocity, Vec3d.ZERO
                ),
                texture
        );
    }

    private static RadarQuery radarQuery() {
        return new RadarQuery(
                "shared-radar", Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0), Vec3d.ZERO,
                Math.toRadians(30.0), 1_000.0, 100_000_000.0,
                1.0, 1.0, 0.03, 1.0e-12, 0.0,
                RadarWaveform.FMCW, 8, 128, 3, "platform", 0.5
        );
    }

    private static IrSeekerFrameQuery irQuery(String seekerId) {
        return new IrSeekerFrameQuery(
                seekerId, Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(30.0), 1_000.0, 32, 32,
                8, 16, 128, "platform", 0.5
        );
    }
}
