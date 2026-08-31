package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationPathResult;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.sensor.SensorBand;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainSnapshot;
import com.verr1.simlib.core.world.LodTerrainSnapshotParser;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeometryPropagationMaterialTest {
    @Test
    void detailedTerrainHitRetainsCompactDominantMaterial() {
        LodTerrainCell soil = new LodTerrainCell(
                0, 0, 0, 0, 0,
                LodTerrainCell.Type.SURFACE,
                0.5f, 0.8f, 1.0f,
                2, 3, 1.0f, 0xff,
                SensorMaterialProfile.SOIL_ID
        );
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.build(List.of(soil)), DynamicOcclusionIndex.empty(),
                1L, 1L, 1L, new SensorMaterialRegistry()
        );

        PropagationSurfaceHit hit = propagation.traceFirstSurface(new PropagationRay(
                "soil", new Vec3d(1.0, 10.0, 1.0), new Vec3d(1.0, -2.0, 1.0),
                PropagationFilter.allGeometry(0.5)
        ));

        assertTrue(hit.blocked());
        assertEquals(SensorMaterialProfile.SOIL_ID, hit.material().id());
    }

    @Test
    void transmissionStopsAfterTwoMaterialLayers() {
        SensorMaterialRegistry materials = new SensorMaterialRegistry();
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(
                        glassWall("glass-a", 10.0),
                        glassWall("glass-b", 20.0),
                        glassWall("glass-c", 30.0)
                )),
                1L, 1L, 1L, materials
        );

        PropagationPathResult path = propagation.traceSignalPath(new PropagationRay(
                "through-glass", Vec3d.ZERO, new Vec3d(0.0, 0.0, 40.0),
                PropagationFilter.allGeometry(0.5)
        ), SensorBand.RADAR, 20);

        double perLayer = materials.get(SensorMaterialProfile.GLASS_ID).radarTransmission();
        assertEquals(2, path.surfaceHits().size());
        assertEquals(perLayer * perLayer, path.totalTransmission(), 1.0e-12);
        assertFalse(path.blocked());
        assertTrue(path.layerLimitReached());
    }

    @Test
    void directOcclusionBatchPreservesSourceAndTargetFiltering() {
        GeometryPropagationService propagation = new GeometryPropagationService(
                HybridTerrainIndex.empty(),
                DynamicOcclusionIndex.build(List.of(
                        glassWall("source", 10.0),
                        glassWall("target", 20.0)
                )),
                7L, 8L, 9L
        );

        OcclusionBatchResult result = propagation.traceOcclusionBatch(List.of(
                new OcclusionRayInput(
                        "filtered", Vec3d.ZERO, new Vec3d(0.0, 0.0, 30.0),
                        "source", "target"
                ),
                new OcclusionRayInput(
                        "nearest", Vec3d.ZERO, new Vec3d(0.0, 0.0, 30.0),
                        null, "target"
                ),
                new OcclusionRayInput(
                        "stationary", Vec3d.ZERO, Vec3d.ZERO,
                        null, null
                )
        ), 0.5);

        assertEquals(7L, result.worldVersion());
        assertEquals(8L, result.terrainVersion());
        assertFalse(result.results().get(0).blocked());
        assertTrue(result.results().get(1).blocked());
        assertEquals("source", result.results().get(1).occluderId());
        assertFalse(result.results().get(2).blocked());
    }

    @Test
    void directOcclusionBatchNormalizesInvalidOpaqueThresholds() {
        GeometryPropagationService opaqueTerrain = terrainPropagation(0.8f);
        for (double invalidThreshold : new double[]{
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY
        }) {
            OcclusionBatchResult result = opaqueTerrain.traceOcclusionBatch(
                    List.of(terrainRay("non-finite-" + invalidThreshold)),
                    invalidThreshold
            );
            assertTrue(result.results().get(0).blocked());
        }

        GeometryPropagationService translucentTerrain = terrainPropagation(0.25f);
        OcclusionBatchResult negativeThreshold = translucentTerrain.traceOcclusionBatch(
                List.of(terrainRay("negative")),
                -1.0
        );
        assertFalse(negativeThreshold.results().get(0).blocked());
    }

    @Test
    void fluidTerrainSnapshotKeepsWaterAsItsDistinctFluidCell() {
        byte[] materials = new byte[LodTerrainSnapshot.SECTION_VOLUME];
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    materials[LodTerrainSnapshot.blockIndex(x, y, z)] =
                            LodTerrainSnapshot.materialCode(LodTerrainSnapshot.BlockMaterial.FLUID);
                }
            }
        }
        LodTerrainCell cell = LodTerrainSnapshotParser.parseCell(new LodTerrainSnapshot.Cell(
                "water", 0, 0, 0, 0, 0,
                0, 16, List.of(new LodTerrainSnapshot.Section(0, materials))
        ));

        assertTrue(cell.isRenderable());
        assertEquals(LodTerrainCell.Type.FLUID, cell.type());
        assertEquals(SensorMaterialProfile.WATER_ID, cell.materialId());
        assertEquals(0.0f, cell.opaqueRatio());
        assertEquals(0xff, cell.subcellMask());
    }

    private static PhysicalCubeEntity glassWall(String id, double z) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2.0, -2.0, -0.2), new Vec3d(2.0, 2.0, 0.2)),
                BodyTransformSnapshot.identity(new Vec3d(0.0, 0.0, z)),
                SixFaceSignalTexture.blank(1),
                List.of(new ExposedGridFace(
                        0, 0, 0, SensorFace.NORTH, 293.15, 0.0f, true,
                        SensorMaterialProfile.GLASS_ID
                ))
        );
    }

    private static GeometryPropagationService terrainPropagation(float opaqueRatio) {
        LodTerrainCell terrain = new LodTerrainCell(
                0, 0, 0, 0, 0,
                LodTerrainCell.Type.SOLID,
                1.0f, opaqueRatio, 1.0f,
                0, 4, 0.0f, 0xff,
                SensorMaterialProfile.SOIL_ID
        );
        return new GeometryPropagationService(
                HybridTerrainIndex.build(List.of(terrain)),
                DynamicOcclusionIndex.empty(),
                1L, 1L, 1L
        );
    }

    private static OcclusionRayInput terrainRay(String rayId) {
        return new OcclusionRayInput(
                rayId,
                new Vec3d(1.0, 10.0, 1.0),
                new Vec3d(1.0, -2.0, 1.0),
                null,
                null
        );
    }
}
