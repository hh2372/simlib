package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.VolumetricThermalSource;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.propagation.OcclusionRayResult;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.RenderedLodWorldSnapshot;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhysicalEntityInputTest {
    private static final BodyBounds LOCAL_BOUNDS = new BodyBounds(
            new Vec3d(0.0, 0.0, 0.0),
            new Vec3d(2.0, 2.0, 2.0)
    );

    @Test
    void registersShapeAndUpdatesPoseWithoutChangingFaceData() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        PhysicalEntityShapeInput shape = new PhysicalEntityShapeInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 303.0, 0.25f, true)),
                2
        );

        world.registerPhysicalEntityShape(shape);
        PhysicalCubeEntity initial = onlyEntity(world);
        float initialThermalSignal = initial.texture().face(SensorFace.NORTH).totalThermalSignal();

        Matrix3d rotation = Matrix3d.fromRowMajor(new double[]{
                0.0, 0.0, 1.0,
                0.0, 1.0, 0.0,
                -1.0, 0.0, 0.0
        });
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput("ship-1", new Vec3d(10.0, 20.0, 30.0), rotation));

        PhysicalCubeEntity updated = onlyEntity(world);
        assertEquals(new Vec3d(10.0, 20.0, 30.0), updated.transform().position());
        assertEquals(rotation, updated.transform().rotationMatrix());
        assertEquals(initialThermalSignal, updated.texture().face(SensorFace.NORTH).totalThermalSignal());
    }

    @Test
    void oneMappedBoundingBoxSurfaceFeedsRadarAndBothInfraredBands() {
        LodWorld world = new LodWorld("unified-surface", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(new ExposedGridFace(
                        0, 0, 0, SensorFace.NORTH, 2_000.0, 0.25f, true,
                        SensorMaterialProfile.METAL_ID, 2.0
                )),
                2
        ));

        FaceSignalTexture mapped = onlyEntity(world).texture().face(SensorFace.NORTH);
        assertTrue(mapped.totalThermalSignal() > 0.0f);
        assertEquals(2_000.0, mapped.temperatureKelvinAt(0, 0), 1.0e-6);
        assertEquals(
                InfraredThermalModel.relativeRadiance(2_000.0, IrBand.MWIR) * 0.25 * 2.0,
                mapped.totalBandRadiance(IrBand.MWIR), 1.0e-3
        );
        assertEquals(
                InfraredThermalModel.relativeRadiance(2_000.0, IrBand.LWIR) * 0.20 * 2.0,
                mapped.totalBandRadiance(IrBand.LWIR), 1.0e-5
        );
        assertEquals(2.0, mapped.totalRadarCrossSection(), 1.0e-6);
        assertEquals(SensorMaterialProfile.METAL_ID, mapped.dominantMaterialId());
    }

    @Test
    void visibleRadianceDoesNotComeFromAnAveragedTemperature() {
        FaceSignalTexture texture = FaceSignalTexture.blank(1);
        SensorMaterialProfile metal = new SensorMaterialRegistry().get(
                SensorMaterialProfile.METAL_ID
        );
        texture.addSurfaceSample(0, 0, 300.0, 0.25f, true, metal, 1.0);
        texture.addSurfaceSample(0, 0, 600.0, 0.25f, true, metal, 1.0);

        double expectedRadiance = metal.lwirEmissivity() * (
                InfraredThermalModel.relativeRadiance(300.0, IrBand.LWIR)
                        + InfraredThermalModel.relativeRadiance(600.0, IrBand.LWIR)
        ) * 0.5;
        double radianceFromAveragedKelvin = metal.lwirEmissivity()
                * InfraredThermalModel.relativeRadiance(450.0, IrBand.LWIR);

        assertEquals(expectedRadiance,
                texture.visibleBandRadianceDensityAt(0, 0, IrBand.LWIR), 1.0e-6);
        assertTrue(Math.abs(expectedRadiance - radianceFromAveragedKelvin) > 1.0e-3);
    }

    @Test
    void materialOverrideRemapsTheSameAuthoritativeFaces() {
        LodWorld world = new LodWorld("material-remap", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "ship-1", LOCAL_BOUNDS,
                List.of(new ExposedGridFace(
                        0, 0, 0, SensorFace.NORTH, 298.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                )),
                2
        ));
        world.putSensorMaterial(new SensorMaterialProfile(
                SensorMaterialProfile.METAL_ID,
                0.2, 3.0, 0.0,
                0.7, 0.8, 0.0
        ));

        FaceSignalTexture mapped = onlyEntity(world).texture().face(SensorFace.NORTH);
        assertEquals(298.0, mapped.temperatureKelvinAt(0, 0), 1.0e-6);
        assertEquals(
                InfraredThermalModel.relativeRadiance(298.0, IrBand.MWIR) * 0.7,
                mapped.totalBandRadiance(IrBand.MWIR), 1.0e-6
        );
        assertEquals(
                InfraredThermalModel.relativeRadiance(298.0, IrBand.LWIR) * 0.8,
                mapped.totalBandRadiance(IrBand.LWIR), 1.0e-6
        );
        assertEquals(0.2, mapped.totalRadarCrossSection(), 1.0e-6);
    }

    @Test
    void faceFootprintRasterizesAcrossStraddledTexelsAndLeavesBlanksTransparent() {
        FaceSignalTexture texture = FaceSignalTexture.blank(3, 1);
        SensorMaterialProfile metal = new SensorMaterialRegistry().get(
                SensorMaterialProfile.METAL_ID
        );

        // One block face on the WEST? NORTH face of block x=1 inside a 4 m box:
        // normalized u covers [0.25, 0.5), which straddles texels 0 and 1 of width 3.
        texture.addSurfaceSampleRect(
                0.25, 0.0, 0.5, 1.0,
                443.0, 0.0f, true, metal, 1.0
        );

        assertEquals(1.0 / 3.0, texture.surfaceAreaAt(0, 0), 1.0e-6f);
        assertEquals(2.0 / 3.0, texture.surfaceAreaAt(1, 0), 1.0e-6f);
        assertEquals(0.0f, texture.surfaceAreaAt(2, 0), 1.0e-6f);
        assertEquals(0.0f, texture.thermalSignalAt(2, 0), 1.0e-6f);
        assertEquals(1.0, texture.totalRadarCrossSection(), 1.0e-6);
        assertEquals(1.0f, texture.surfaceAreaAt(0, 0)
                + texture.surfaceAreaAt(1, 0)
                + texture.surfaceAreaAt(2, 0), 1.0e-6f);
    }

    @Test
    void ignoresPoseBeforeShapeRegistration() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});

        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput("missing", Vec3d.ZERO, Matrix3d.IDENTITY));

        assertEquals(0, world.renderSnapshot(2).entities().size());
    }

    @Test
    void mapsEveryIntegerGridFaceToItsNamedCubeFace() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        List<ExposedGridFace> faces = Arrays.stream(SensorFace.values())
                .map(face -> new ExposedGridFace(0, 0, 0, face, 300.0 + face.ordinal(), 0.5f, true))
                .toList();

        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("ship-1", LOCAL_BOUNDS, faces, 2));

        SixFaceSignalTexture texture = onlyEntity(world).texture();
        for (SensorFace face : SensorFace.values()) {
            assertTrue(texture.face(face).totalThermalSignal() > 0.0f,
                    "expected mapped thermal signal for " + face);
        }
    }

    @Test
    void derivesSignalDepthFromTheActualBlockFacePlane() {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 4.0, 4.0)
        );

        assertEquals(0.5f, SurfaceTextureMapper.mappedDepth(bounds,
                new ExposedGridFace(1, 0, 0, SensorFace.EAST, 300.0, 0.0f, true)), 1.0e-6f);
        assertEquals(0.25f, SurfaceTextureMapper.mappedDepth(bounds,
                new ExposedGridFace(1, 0, 0, SensorFace.WEST, 300.0, 0.0f, true)), 1.0e-6f);
        assertEquals(0.5f, SurfaceTextureMapper.mappedDepth(bounds,
                new ExposedGridFace(0, 1, 0, SensorFace.UP, 300.0, 0.0f, true)), 1.0e-6f);
        assertEquals(0.25f, SurfaceTextureMapper.mappedDepth(bounds,
                new ExposedGridFace(0, 1, 0, SensorFace.DOWN, 300.0, 0.0f, true)), 1.0e-6f);
        assertEquals(0.5f, SurfaceTextureMapper.mappedDepth(bounds,
                new ExposedGridFace(0, 0, 1, SensorFace.SOUTH, 300.0, 0.0f, true)), 1.0e-6f);
        assertEquals(0.25f, SurfaceTextureMapper.mappedDepth(bounds,
                new ExposedGridFace(0, 0, 1, SensorFace.NORTH, 300.0, 0.0f, true)), 1.0e-6f);
    }

    @Test
    void explicitDepthRemainsAnAdditionalInwardInset() {
        assertEquals(0.75f, SurfaceTextureMapper.mappedDepth(LOCAL_BOUNDS,
                new ExposedGridFace(0, 0, 0, SensorFace.EAST, 300.0, 0.25f, true)), 1.0e-6f);
    }

    @Test
    void incrementalSurfacePatchStoresDerivedDepthForBothSensors() {
        LodWorld world = new LodWorld("surface-depth", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 4.0, 4.0)
        );
        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1", bounds,
                List.of(new ExposedGridFace(
                        1, 0, 0, SensorFace.EAST, 300.0, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                )),
                List.of(), 4
        ));

        FaceSignalTexture east = onlyEntity(world).texture().face(SensorFace.EAST);
        assertEquals(0.5f, east.visibleDepthAt(0, 0), 1.0e-6f);
        assertTrue(east.visibleBandRadianceAt(0, 0, IrBand.LWIR) > 0.0f);
        assertTrue(east.radarCrossSectionAt(0, 0) > 0.0f);
        assertEquals(0.5, east.radarFootprint().centroidDepth(), 1.0e-6);
    }

    @Test
    void nearestSurfaceLayerWinsWhenSeveralFacesShareOneTexel() {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 1.0, 1.0)
        );
        ExposedGridFace rearCoolFace = new ExposedGridFace(
                1, 0, 0, SensorFace.EAST, 300.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID
        );
        ExposedGridFace frontHotFace = new ExposedGridFace(
                3, 0, 0, SensorFace.EAST, 668.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID
        );

        for (List<ExposedGridFace> insertionOrder : List.of(
                List.of(rearCoolFace, frontHotFace),
                List.of(frontHotFace, rearCoolFace)
        )) {
            LodWorld world = new LodWorld("front-layer", 4.0, () -> {});
            world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                    "ship-1", bounds, insertionOrder, 1
            ));

            FaceSignalTexture east = onlyEntity(world).texture().face(SensorFace.EAST);
            assertEquals(0.0f, east.visibleDepthAt(0, 0), 1.0e-6f);
            assertEquals(668.0, east.temperatureKelvinAt(0, 0), 1.0e-6);
            assertEquals(1.0f, east.surfaceAreaAt(0, 0), 1.0e-6f);
            assertEquals(1.0f, east.radarCrossSectionAt(0, 0), 1.0e-6f);
        }
    }

    @Test
    void removingFrontSurfaceLayerRevealsTheNextLayer() {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 1.0, 1.0)
        );
        ExposedGridFace rearCoolFace = new ExposedGridFace(
                1, 0, 0, SensorFace.EAST, 300.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID
        );
        ExposedGridFace frontHotFace = new ExposedGridFace(
                3, 0, 0, SensorFace.EAST, 668.0, 0.0f, true,
                SensorMaterialProfile.METAL_ID
        );
        LodWorld world = new LodWorld("front-layer-removal", 4.0, () -> {});
        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1", bounds, List.of(rearCoolFace, frontHotFace), List.of(), 1
        ));

        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1", bounds, List.of(),
                List.of(ExposedGridFaceKey.of(frontHotFace)), 1
        ));

        FaceSignalTexture east = onlyEntity(world).texture().face(SensorFace.EAST);
        assertEquals(0.5f, east.visibleDepthAt(0, 0), 1.0e-6f);
        assertEquals(300.0, east.temperatureKelvinAt(0, 0), 1.0e-6);
        assertEquals(1.0f, east.radarCrossSectionAt(0, 0), 1.0e-6f);
    }

    @Test
    void surfacePatchAddsAndRemovesOnlyAddressedFaces() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        ExposedGridFace north = new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 303.0, 0.0f, true);
        ExposedGridFace south = new ExposedGridFace(1, 0, 0, SensorFace.SOUTH, 305.0, 0.0f, true);

        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(north, south),
                List.of(),
                2
        ));

        SixFaceSignalTexture initial = onlyEntity(world).texture();
        assertTrue(initial.face(SensorFace.NORTH).totalThermalSignal() > 0.0f);
        assertTrue(initial.face(SensorFace.SOUTH).totalThermalSignal()
                > initial.face(SensorFace.NORTH).totalThermalSignal());
        assertEquals(List.of(north, south), onlyEntity(world).rawFaces());

        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(),
                List.of(ExposedGridFaceKey.of(north)),
                2
        ));

        SixFaceSignalTexture updated = onlyEntity(world).texture();
        assertEquals(0.0f, updated.face(SensorFace.NORTH).totalThermalSignal());
        assertTrue(updated.face(SensorFace.SOUTH).totalThermalSignal() > 0.0f);
        assertEquals(List.of(south), onlyEntity(world).rawFaces());
    }

    @Test
    void surfacePatchBoundsGrowthKeepsExistingFaces() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        BodyBounds threeBlockBounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(3.0, 1.0, 1.0)
        );
        BodyBounds fourBlockBounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 1.0, 1.0)
        );
        List<ExposedGridFace> initialFaces = List.of(
                new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(1, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(2, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true)
        );

        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1",
                threeBlockBounds,
                initialFaces,
                List.of(),
                4
        ));
        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1",
                fourBlockBounds,
                List.of(new ExposedGridFace(3, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true)),
                List.of(),
                4
        ));

        PhysicalCubeEntity entity = onlyEntity(world);
        assertEquals(4, entity.rawFaces().size());
        assertTrue(entity.texture().face(SensorFace.NORTH).totalThermalSignal() > 0.0f);
    }

    @Test
    void surfacePatchEntityStillAcceptsPoseUpdates() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        ExposedGridFace north = new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 303.0, 0.0f, true);

        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(north),
                List.of(),
                2
        ));

        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship-1",
                new Vec3d(10.0, 20.0, 30.0),
                Matrix3d.IDENTITY
        ));

        PhysicalCubeEntity entity = onlyEntity(world);
        assertEquals(new Vec3d(10.0, 20.0, 30.0), entity.transform().position());
        assertEquals(List.of(north), entity.rawFaces());
        assertTrue(entity.texture().face(SensorFace.NORTH).totalThermalSignal() > 0.0f);
    }

    @Test
    void reregisteringShapeReplacesFaceDataAndKeepsPose() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 301.0, 0.25f, true)),
                2
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput("ship-1", new Vec3d(5.0, 6.0, 7.0), Matrix3d.IDENTITY));

        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "ship-1",
                LOCAL_BOUNDS,
                List.of(new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 305.0, 0.25f, true)),
                2
        ));

        PhysicalCubeEntity entity = onlyEntity(world);
        assertEquals(new Vec3d(5.0, 6.0, 7.0), entity.transform().position());
        assertEquals(305.0,
                entity.texture().face(SensorFace.NORTH).temperatureKelvinAt(0, 0), 1.0e-6);
    }

    @Test
    void keepsRawPerBlockFacesForDebugShapeReconstruction() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        ExposedGridFace rawFace = new ExposedGridFace(1, 2, 3, SensorFace.SOUTH, 307.0, 0.4f, true);

        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("ship-1", LOCAL_BOUNDS, List.of(rawFace), 2));

        PhysicalCubeEntity entity = onlyEntity(world);
        assertEquals(List.of(rawFace), entity.rawFaces());
    }

    @Test
    void dynamicFaceTextureResolutionPreservesFaceAspectRatio() {
        BodyBounds shipBounds = new BodyBounds(
                new Vec3d(-50.0, -15.0, -20.0),
                new Vec3d(50.0, 15.0, 20.0)
        );
        LodWorld world = new LodWorld("test", 4.0, () -> {});

        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("ship-1", shipBounds, List.of(), 16));

        SixFaceSignalTexture texture = onlyEntity(world).texture();
        assertEquals(16, texture.face(SensorFace.NORTH).width());
        assertEquals(5, texture.face(SensorFace.NORTH).height());
        assertEquals(16, texture.face(SensorFace.UP).width());
        assertEquals(7, texture.face(SensorFace.UP).height());
        assertEquals(16, texture.face(SensorFace.EAST).width());
        assertEquals(12, texture.face(SensorFace.EAST).height());
    }

    @Test
    void buildsMultipleTextureLodsAndSelectsByDistance() {
        BodyBounds shipBounds = new BodyBounds(
                new Vec3d(-50.0, -15.0, -20.0),
                new Vec3d(50.0, 15.0, 20.0)
        );
        LodWorld world = new LodWorld("test", 4.0, () -> {});

        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("ship-1", shipBounds, List.of(), 64));

        PhysicalCubeEntity entity = onlyEntity(world);
        assertEquals(List.of(64, 32, 16, 8, 4, 2, 1), entity.textureLods().stream()
                .map(SixFaceSignalTexture::resolution)
                .toList());
        assertEquals(64, entity.textureForDistance(100.0).resolution());
        assertEquals(16, entity.textureForDistance(1200.0).resolution());
        assertEquals(4, entity.textureForDistance(4800.0).resolution());
    }

    @Test
    void irFrameSurvivesCameraCoincidentWithPhysicalSurfaceSample() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        BodyBounds shipBounds = new BodyBounds(
                new Vec3d(0.0, 0.0, 0.0),
                new Vec3d(4.0, 4.0, 4.0)
        );
        List<ExposedGridFace> faces = List.of(
                new ExposedGridFace(0, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(1, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(2, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(3, 0, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(0, 1, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(1, 1, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(2, 1, 0, SensorFace.NORTH, 300.0, 0.0f, true),
                new ExposedGridFace(3, 1, 0, SensorFace.NORTH, 300.0, 0.0f, true)
        );
        Vec3d originOnRepresentativeSample = new Vec3d(0.5, 0.5, 0.0);

        world.applyPhysicalEntitySurfacePatch(new PhysicalEntitySurfacePatchInput(
                "ship-1",
                shipBounds,
                faces,
                List.of(),
                4
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "debug-ir",
                originOnRepresentativeSample,
                new Vec3d(1.5, 1.5, 2.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(60.0),
                128.0,
                16,
                16,
                4,
                16,
                256,
                null,
                OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD
        ));

        assertEquals(16 * 16, result.radiance().length);
    }

    @Test
    void volumetricThermalSourceBatchIsStoredSeparatelyFromPhysicalBodies() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("vs:ship-1", LOCAL_BOUNDS, List.of(), 1));

        VolumetricThermalSource source = volumetricThermalSource("mc:entity-1", new Vec3d(10.0, 0.0, 0.0));
        world.updateVolumetricThermalSources("mc:", List.of(source), List.of());

        RenderedLodWorldSnapshot snapshot = world.renderSnapshot(2);
        assertEquals(1, world.physicalEntityCount());
        assertEquals(1, world.volumetricThermalSourceCount());
        assertEquals(1, snapshot.physicalEntityCount());
        assertEquals(1, snapshot.volumetricThermalSourceCount());
        assertEquals(2, snapshot.entities().size());

        world.updateVolumetricThermalSources("mc:", List.of(), List.of("mc:entity-1"));

        assertEquals(1, world.physicalEntityCount());
        assertEquals(0, world.volumetricThermalSourceCount());
        assertEquals(1, world.renderSnapshot(2).entities().size());
    }

    @Test
    void volumetricThermalSourceDoesNotEnterDynamicOcclusionIndex() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.updateVolumetricThermalSources("mc:", List.of(volumetricThermalSource("mc:entity-1", new Vec3d(0.0, 0.0, 10.0))), List.of());

        OcclusionRayResult throughMinecraftEntity = world.queryOcclusionBatch(new OcclusionBatchInput(List.of(
                new OcclusionRayInput("ray", Vec3d.ZERO, new Vec3d(0.0, 0.0, 20.0), "", "")
        ), OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD)).results().get(0);

        assertEquals(false, throughMinecraftEntity.blocked());

        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("vs:blocker", LOCAL_BOUNDS, List.of(), 1));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput("vs:blocker", new Vec3d(0.0, 0.0, 10.0), Matrix3d.IDENTITY));

        OcclusionRayResult throughPhysicalBody = world.queryOcclusionBatch(new OcclusionBatchInput(List.of(
                new OcclusionRayInput("ray", Vec3d.ZERO, new Vec3d(0.0, 0.0, 20.0), "", "")
        ), OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD)).results().get(0);

        assertEquals(true, throughPhysicalBody.blocked());
    }

    private static PhysicalCubeEntity onlyEntity(LodWorld world) {
        List<PhysicalCubeEntity> entities = world.renderSnapshot(2).entities();
        assertEquals(1, entities.size());
        return entities.get(0);
    }

    @Test
    void engineVolumetricOverloadHonoursCustomEntityIdPrefix() {
        com.verr1.simlib.core.world.LodWorldEngine engine =
                com.verr1.simlib.core.world.LodWorldEngine.createDefault();
        // A custom-namespace backend submits its own prefix; sources outside it are ignored
        // and removals are scoped to it, so it never needs to bypass the queue.
        engine.updateVolumetricThermalSources(
                "test", "mymod:",
                List.of(
                        volumetricThermalSource("mymod:drone-1", new Vec3d(5.0, 0.0, 0.0)),
                        volumetricThermalSource("mc:entity-1", new Vec3d(9.0, 0.0, 0.0))
                ),
                List.of());
        assertEquals(1, engine.world("test").volumetricThermalSourceCount());

        engine.updateVolumetricThermalSources(
                "test", "mymod:", List.of(), List.of("mymod:drone-1", "mc:entity-1"));
        assertEquals(0, engine.world("test").volumetricThermalSourceCount());
    }

    private static VolumetricThermalSource volumetricThermalSource(String entityId, Vec3d position) {
        return new VolumetricThermalSource(
                entityId,
                new BodyBounds(
                        new Vec3d(position.x() - 1.0, position.y() - 1.0, position.z() - 1.0),
                        new Vec3d(position.x() + 1.0, position.y() + 1.0, position.z() + 1.0)
                ),
                Vec3d.ZERO,
                300.0,
                1L
        );
    }
}
