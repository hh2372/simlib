package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.sensor.RayBudget;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrThermalScreenTest {
    private static final IrSensorProfile NOISELESS_LWIR = new IrSensorProfile(
            "thermal-screen-test",
            true,
            IrBand.LWIR,
            0.0,
            0.0,
            240.0,
            288.0,
            285.0,
            1.0e-3
    );

    @Test
    void cameraPitchChangesTheReceivedScreenFromSkyToTerrain() {
        LodWorld world = new LodWorld("thermal-screen", 4.0, () -> {});
        world.loadTerrainChunks(List.of(new LodTerrainChunk(
                "thermal-screen",
                0,
                0,
                LodTerrainChunk.DEFAULT_CELL_SIZE,
                1L,
                List.of(new LodTerrainCell(
                        0, 0, 0, 0, 0,
                        LodTerrainCell.Type.SURFACE,
                        1.0f, 1.0f, 1.0f,
                        0, 3, 1.0f, 0xff,
                        SensorMaterialProfile.SOIL_ID
                ))
        )));

        IrSeekerFrameResult sky = world.queryIrSeekerFrame(query(
                new Vec3d(0.0, 1.0, 0.0), new Vec3d(0.0, 0.0, 1.0), 256
        ));
        IrSeekerFrameResult terrain = world.queryIrSeekerFrame(query(
                new Vec3d(0.0, -1.0, 0.0), new Vec3d(0.0, 0.0, 1.0), 256
        ));

        assertEquals(256, sky.occlusionRaysUsed());
        assertEquals(256, terrain.occlusionRaysUsed());
        assertFalse(sky.quality().budgetExhausted());
        assertFalse(terrain.quality().budgetExhausted());
        assertEquals(1.0, sky.quality().sampledCoverage());
        assertEquals(1.0, terrain.quality().sampledCoverage());
        assertTrue(meanRadiance(terrain) > meanRadiance(sky));
        assertFalse(sky.hasCentroid());
        assertFalse(terrain.hasCentroid());
    }

    @Test
    void sixteenBySixteenScreenHonorsAPartialPrimaryRayBudget() {
        LodWorld world = new LodWorld("thermal-budget", 4.0, () -> {});

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query(
                new Vec3d(0.0, 1.0, 0.0), new Vec3d(0.0, 0.0, 1.0), 128
        ));

        assertEquals(128, result.occlusionRaysUsed());
        assertTrue(result.quality().budgetExhausted());
        assertEquals(0.5, result.quality().sampledCoverage());
        assertFalse(result.hasCentroid());
    }

    @Test
    void subpixelShipBetweenPixelCentersReceivesDedicatedFaceRays() {
        LodWorld world = new LodWorld("subpixel-maintenance", 4.0, () -> {});
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(1);
        texture.fillUniformTemperature(600.0, 0.0f, true);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "far-ship",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-0.5, -0.5, -0.5),
                        new Vec3d(0.5, 0.5, 0.5)
                ),
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, 200.0)),
                texture
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "subpixel-camera",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0),
                500.0,
                16,
                16,
                8,
                8,
                256,
                "camera-body",
                0.5,
                NOISELESS_LWIR,
                11L
        ));

        assertEquals(256, result.occlusionRaysUsed());
        assertTrue(result.diagnostics().targetMaintenanceRays() >= 1);
        assertTrue(result.diagnostics().targetMaintenanceHits() >= 1);
        assertEquals(0, result.diagnostics().physicalPositiveTexels());
        assertTrue(result.samplesProjected() >= 1);
        assertTrue(result.hasCentroid());
    }

    private static IrSeekerFrameQuery query(Vec3d forward, Vec3d up, int rayBudget) {
        return new IrSeekerFrameQuery(
                "thermal-camera",
                new Vec3d(2.0, 10.0, 2.0),
                forward,
                up,
                Math.toRadians(5.0),
                50.0,
                16,
                16,
                8,
                8,
                rayBudget,
                "camera-body",
                0.5,
                NOISELESS_LWIR,
                7L
        );
    }

    private static double meanRadiance(IrSeekerFrameResult result) {
        double sum = 0.0;
        for (float value : result.radiance()) {
            sum += value;
        }
        return sum / result.radiance().length;
    }
}
