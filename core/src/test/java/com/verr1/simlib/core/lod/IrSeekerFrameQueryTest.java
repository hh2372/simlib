package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.infrared.InfraredRadianceLut;
import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.infrared.OmniThermalSource;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.GlowingCollisionBox;
import com.verr1.simlib.core.world.LodBlock;
import com.verr1.simlib.core.world.LodBlockPos;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrSeekerFrameQueryTest {
    private static final BodyBounds BOX = new BodyBounds(
            new Vec3d(-1.0, -1.0, -1.0),
            new Vec3d(1.0, 1.0, 1.0)
    );

    @Test
    void emptyWorldSupports1024By1024Frame() {
        LodWorld world = new LodWorld("max-n-empty", 4.0, () -> {});
        InfraredSeeker seeker = new InfraredSeeker(
                "max-n-seeker", 1024, IrSensorProfile.gameplayBalancedLwir()
        );

        IrSeekerFrameResult result = world.queryIrSeekerFrame(seeker.query(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                4800.0,
                4,
                4,
                "source",
                0.5,
                0L
        ));

        assertEquals(1024, result.width());
        assertEquals(1024, result.height());
        assertEquals(1024 * 1024, result.radiance().length);
        assertEquals(1024 * 1024, result.occlusionRaysUsed());
    }

    @Test
    void emptyWorldReturnsBlankFrame() {
        LodWorldEngine engine = LodWorldEngine.createDefault();

        IrSeekerFrameResult result = engine.queryIrSeekerFrame("missing", query());

        assertEquals(9, result.width());
        assertEquals(9, result.height());
        assertEquals(0.0f, result.totalRadiance());
        assertEquals(0, result.targetsConsidered());
    }

    @Test
    void projectsVisibleRadianceOntoCenterOfSeekerPlane() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 1000.0f);

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.radianceAt(4, 4) > 0.0f);
        assertTrue(result.hasCentroid());
        assertEquals(0.5, result.centroidU(), 0.08);
        assertEquals(0.5, result.centroidV(), 0.08);
        assertEquals(4.5, result.centroidPixelX(), 0.75);
        assertEquals(4.5, result.centroidPixelY(), 0.75);
        assertEquals(0.0, result.centroidCenterDistancePixels(), 0.75);
        assertTrue(result.centroidOffAxisAngleDegrees(Math.toRadians(25.0)) >= 0.0);
        assertTrue(result.centroidOffAxisAngleDegrees(Math.toRadians(25.0)) < 25.0);
        assertEquals(1, result.targetsConsidered());
        assertTrue(result.samplesProjected() >= 1);
    }

    @Test
    void physicalRasterizationHonorsHardOcclusionRayBudget() {
        LodWorld world = new LodWorld("budget", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "large-hot-target",
                new BodyBounds(new Vec3d(-8.0, -8.0, -1.0), new Vec3d(8.0, 8.0, 1.0)),
                java.util.stream.IntStream.range(0, 64)
                        .mapToObj(index -> new ExposedGridFace(
                                index % 8 - 4, index / 8 - 4, -1,
                                SensorFace.NORTH, 388.0, 0.0f, true
                        ))
                        .toList(),
                8
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "large-hot-target", new Vec3d(0.0, 0.0, 40.0), Matrix3d.IDENTITY
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "budget-seeker", Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(30.0), 100.0, 16, 16,
                4, 8, 3, "seeker-body", 0.5
        ));

        assertTrue(result.occlusionRaysUsed() <= 3);
        assertTrue(result.samplesProjected() <= 8);
    }

    @Test
    void blockedRadianceDoesNotReachSeekerPlane() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        registerSignalBox(world, "blocker", new Vec3d(0.0, 2.0, 10.0), 0.0f);
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 1000.0f);

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertEquals(0.0f, result.totalRadiance());
        assertEquals(0.0f, result.peakRadiance());
        assertEquals(false, result.hasCentroid());
        assertEquals(-1.0, result.centroidU());
        assertEquals(-1.0, result.centroidV());
        assertEquals(-1.0, result.centroidCenterDistancePixels());
        assertEquals(-1.0, result.centroidOffAxisAngleDegrees(Math.toRadians(25.0)));
    }

    @Test
    void terrainShellCellContainingSeekerDoesNotSelfOccludeIrFrame() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.loadTerrainChunks(List.of(new LodTerrainChunk(
                "test",
                0,
                0,
                LodTerrainChunk.DEFAULT_CELL_SIZE,
                1L,
                List.of(terrainCell(0, 0, 0, 1.0f))
        )));
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 1000.0f);

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.radianceAt(4, 4) > 0.0f);
    }

    @Test
    void dynamicBodyContainingSeekerDoesNotSelfOccludeIrFrame() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "source-ship",
                new BodyBounds(
                        new Vec3d(-2.0, 0.0, -2.0),
                        new Vec3d(2.0, 4.0, 2.0)
                ),
                List.of(),
                4
        ));
        registerSignalBox(world, "target", new Vec3d(0.0, 2.0, 20.0), 1000.0f);

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.radianceAt(4, 4) > 0.0f);
    }

    @Test
    void terrainOcclusionIgnoresOutOfCompactRangeDynamicTargetInsteadOfFailingFrame() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.loadTerrainChunks(List.of(new LodTerrainChunk(
                "test",
                0,
                0,
                LodTerrainChunk.DEFAULT_CELL_SIZE,
                1L,
                List.of(terrainCell(0, 0, 0, 1.0f))
        )));
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "shipyard-target",
                new BodyBounds(
                        new Vec3d(-28_624_896.0, 128.0, 12_290_046.0),
                        new Vec3d(-28_624_892.0, 133.0, 12_290_052.0)
                ),
                List.of(new ExposedGridFace(-28_624_894, 130, 12_290_046, SensorFace.NORTH, 1000.0f, 0.0f, true)),
                8
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "seeker",
                Vec3d.ZERO,
                new Vec3d(-0.919, 0.0, 0.394),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                40_000_000.0,
                9,
                9,
                8,
                16,
                32,
                "seeker-body",
                0.5
        ));

        assertEquals(1, result.targetsConsidered());
    }

    @Test
    void simulatedVsUnderShipBlockPlacementRemainsVisibleToNearbyIrSeekerThroughFiveBlocks() {
        String worldId = "vs-placement";
        LodWorldServer server = LodWorldServer.createDefault();
        server.start();
        String shipId = "vs:ship:test";
        int baseX = -28_624_896;
        int baseY = 128;
        int baseZ = 12_290_046;
        Vec3d shipWorldCenter = new Vec3d(-21.0, -57.5, -333.0);
        Vec3d seeker = new Vec3d(-31.0, -57.5, -333.0);
        Vec3d forward = new Vec3d(1.0, 0.0, 0.0);

        try {
            long version = server.worldVersion(worldId);
            assertTrue(server.submit(engine -> engine.world(worldId).loadTerrainChunks(List.of(new LodTerrainChunk(
                    worldId,
                    0,
                    0,
                    LodTerrainChunk.DEFAULT_CELL_SIZE,
                    1L,
                    List.of(terrainCell(0, 0, 0, 1.0f))
            )))));
            version = server.awaitWorldVersion(worldId, version, 2000L);

            for (int placedBlocks = 1; placedBlocks <= 5; placedBlocks++) {
                BodyBounds bounds = new BodyBounds(
                        new Vec3d(baseX, baseY - 1.0, baseZ),
                        new Vec3d(baseX + Math.max(4, placedBlocks), baseY + 5.0, baseZ + 6.0)
                );
                PhysicalEntitySurfacePatchInput patch = new PhysicalEntitySurfacePatchInput(
                        shipId,
                        bounds,
                        underShipFaces(baseX, baseY - 1, baseZ + 2, placedBlocks),
                        List.of(),
                        16
                );
                PhysicalEntityPoseInput pose = new PhysicalEntityPoseInput(shipId, shipWorldCenter, Matrix3d.IDENTITY);
                assertTrue(server.submit(engine -> {
                    engine.applyPhysicalEntitySurfacePatch(worldId, patch, pose);
                }));
                version = server.awaitWorldVersion(worldId, version, 2000L);

                IrSeekerFrameResult result = server.queryIrSeekerFrame(worldId, new IrSeekerFrameQuery(
                        "nearby-ir",
                        seeker,
                        forward,
                        new Vec3d(0.0, 1.0, 0.0),
                        Math.toRadians(35.0),
                        100.0,
                        16,
                        16,
                        8,
                        32,
                        128,
                        "seeker-body",
                        0.5
                ));

                String message = "placedBlocks=" + placedBlocks
                        + " candidates=" + result.diagnostics().targetCandidates()
                        + " accepted=" + result.diagnostics().targetAccepted()
                        + " physical=" + result.diagnostics().physicalTargets()
                        + " texels=" + result.diagnostics().physicalPositiveTexels()
                        + " rejectedFacing=" + result.diagnostics().physicalRejectedFacing()
                        + " rejectedProjection=" + result.diagnostics().physicalRejectedProjection()
                        + " rejectedOcclusion=" + result.diagnostics().physicalRejectedOcclusion()
                        + " samples=" + result.samplesProjected()
                        + " radiance=" + result.totalRadiance();
                assertEquals(1, result.targetsConsidered(), message);
                assertTrue(result.samplesProjected() > 0, message);
                assertTrue(result.totalRadiance() > 0.0f, message);
                assertTrue(result.peakRadiance() > 0.0f, message);
            }
        } finally {
            server.close();
        }
    }

    @Test
    void fullyBlockedLargeTargetRemainsAbsentFromPixelRayScreen() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        BodyBounds blockerBounds = new BodyBounds(
                new Vec3d(-20.0, -20.0, -2.0),
                new Vec3d(20.0, 20.0, 2.0)
        );
        BodyBounds targetBounds = new BodyBounds(
                new Vec3d(-8.0, -8.0, -8.0),
                new Vec3d(8.0, 8.0, 8.0)
        );
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput("blocker", blockerBounds, List.of(), 1));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput("blocker", new Vec3d(0.0, 2.0, 10.0), Matrix3d.IDENTITY));
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "target",
                targetBounds,
                List.of(new ExposedGridFace(0, 0, -8, SensorFace.NORTH, 1000.0f, 0.0f, true)),
                16
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput("target", new Vec3d(0.0, 2.0, 30.0), Matrix3d.IDENTITY));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertEquals(0.0f, result.totalRadiance());
        assertEquals(0, result.samplesProjected());
        assertEquals(32, result.occlusionRaysUsed());
    }

    @Test
    void projectsOmniThermalSourceAsPointRadiance() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.putOmniThermalSource(new OmniThermalSource("flare", new Vec3d(0.0, 2.0, 20.0), 0.5, 1000.0f, 100.0, 1L));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.radianceAt(4, 4) > 0.0f);
        assertEquals(1, result.targetsConsidered());
    }

    @Test
    void glowingCollisionBoxIsIrTarget() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-1.0, 1.0, 19.0),
                new Vec3d(1.0, 3.0, 21.0)
        );
        world.putGlowingBox(GlowingCollisionBox.at("glow", bounds, 1000.0f));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertEquals(1, result.targetsConsidered());
    }

    @Test
    void lodBlockIsIrTargetAndInvalidatesEmptyTargetCache() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        assertEquals(0, world.queryIrSeekerFrame(query()).targetsConsidered());

        world.putBlock(new LodBlockPos(0, 0, 5), new LodBlock(1000.0f, 0.0f, 1.0f, 1.0f));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertEquals(1, result.targetsConsidered());
    }

    @Test
    void radianceFallsOffWithDistanceSquared() {
        LodWorld nearWorld = new LodWorld("near", 4.0, () -> {});
        nearWorld.putOmniThermalSource(new OmniThermalSource("flare", new Vec3d(0.0, 2.0, 20.0), 0.5, 1000.0f, 100.0, 1L));
        LodWorld farWorld = new LodWorld("far", 4.0, () -> {});
        farWorld.putOmniThermalSource(new OmniThermalSource("flare", new Vec3d(0.0, 2.0, 40.0), 0.5, 1000.0f, 100.0, 1L));

        IrSeekerFrameResult near = nearWorld.queryIrSeekerFrame(query());
        IrSeekerFrameResult far = farWorld.queryIrSeekerFrame(query());

        assertTrue(near.totalRadiance() > far.totalRadiance() * 3.5f);
    }

    @Test
    void omniRadianceAtSeekerOriginProjectsToFrameCenter() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.putOmniThermalSource(new OmniThermalSource("flare", new Vec3d(0.0, 2.0, 0.0), 0.5, 1000.0f, 100.0, 1L));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.radianceAt(4, 4) > 0.0f);
    }

    @Test
    void physicalDebugBoxInFrontOfSeekerProducesIrRadiance() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-50.0, -15.0, 18.0),
                new Vec3d(50.0, 15.0, 58.0)
        );
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "debug-box",
                bounds,
                List.of(
                        new ExposedGridFace(0, 0, 18, SensorFace.NORTH, 448.0, 0.08f, true),
                        new ExposedGridFace(0, 0, 58, SensorFace.SOUTH, 448.0, 0.08f, true)
                ),
                16
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.peakRadiance() > 0.0f);
        assertEquals(1, result.targetsConsidered());
    }

    @Test
    void physicalRadianceStillProjectsWhenSeekerIsInsideBounds() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-10.0, -8.0, -10.0),
                new Vec3d(10.0, 8.0, 10.0)
        );
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "debug-box",
                bounds,
                List.of(
                        new ExposedGridFace(0, 0, 10, SensorFace.SOUTH, 448.0, 0.08f, true),
                        new ExposedGridFace(0, 0, -10, SensorFace.NORTH, 448.0, 0.08f, true)
                ),
                16
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(result.peakRadiance() > 0.0f);
    }

    @Test
    void longFaceCrossingCameraPlaneDoesNotSpikeTowardScreenOrigin() {
        LodWorld world = new LodWorld("near-plane-clipping", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-1.0, -2.0, -20.0),
                new Vec3d(1.0, 2.0, 20.0)
        );
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(1);
        texture.face(SensorFace.WEST).fillUniformTemperature(1000.0, 0.0f, true);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "long-hot-side",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(5.0, 2.0, 10.0), Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                texture
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "near-plane-seeker",
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(45.0),
                100.0,
                32,
                32,
                8,
                16,
                1024,
                "seeker-body",
                0.5
        ));

        assertTrue(
                regionContrast(result, result.width() / 2, result.width(), 0, result.height()) > 0.0f,
                "the visible part of the hot side must remain on the right half"
        );
        assertEquals(
                0.0f,
                regionContrast(result, 0, result.width() / 2, 0, result.height()),
                "behind-camera corners must not be converted into a top-left screen vertex"
        );
    }

    @Test
    void projectionOrientationMatchesCameraScreenAxes() {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        world.putOmniThermalSource(new OmniThermalSource("right", new Vec3d(4.0, 2.0, 20.0), 0.5, 1000.0f, 100.0, 1L));
        world.putOmniThermalSource(new OmniThermalSource("up", new Vec3d(0.0, 6.0, 20.0), 0.5, 1000.0f, 100.0, 1L));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());

        assertTrue(rightHalfRadiance(result) > leftHalfRadiance(result));
        assertTrue(topHalfRadiance(result) > bottomHalfRadiance(result));
        assertTrue(result.centroidU() > 0.5);
        assertTrue(result.centroidV() < 0.5);
        assertTrue(result.centroidCenterDistancePixels() > 0.0);
        assertTrue(result.centroidOffAxisAngleDegrees(Math.toRadians(25.0)) > 0.0);
    }

    @Test
    void physicalRadiancePositionMovesInwardAccordingToDepth() {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-10.0, -2.0, -4.0),
                new Vec3d(10.0, 2.0, 4.0)
        );
        IrSeekerFrameResult surface = querySideFaceAtDepth(bounds, 0.0f);
        IrSeekerFrameResult recessed = querySideFaceAtDepth(bounds, 0.75f);

        assertTrue(surface.hasCentroid());
        assertTrue(recessed.hasCentroid());
        assertTrue(
                surface.centroidU() > recessed.centroidU() + 0.05,
                "surfaceU=" + surface.centroidU() + " recessedU=" + recessed.centroidU()
        );
    }

    @Test
    void physicalTexelFootprintRemainsVisibleWhileOnlyItsEdgeIntersectsFrame() {
        LodWorld world = new LodWorld("edge-clipping", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-4.0, -2.0, -2.0),
                new Vec3d(4.0, 2.0, 2.0)
        );
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(1);
        texture.fillUniformTemperature(1000.0f, 0.0f, true);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "edge-target",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(12.0, 2.0, 20.0), Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                ),
                texture
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "edge-seeker",
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0),
                100.0,
                32,
                32,
                8,
                16,
                1024,
                "seeker-body",
                0.5
        ));

        assertEquals(1, result.targetsConsidered());
        assertTrue(result.totalRadiance() > 0.0f);
        assertTrue(regionRadiance(result, result.width() - 1, result.width(), 0, result.height()) > 0.0f);
    }

    private static IrSeekerFrameQuery query() {
        return new IrSeekerFrameQuery(
                "seeker",
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0),
                100.0,
                9,
                9,
                8,
                16,
                32,
                "seeker-body",
                0.5
        );
    }

    private static void registerSignalBox(
            LodWorld world, String entityId, Vec3d position, double temperatureKelvin
    ) {
        List<ExposedGridFace> faces = temperatureKelvin <= 0.0
                ? List.of()
                : List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, temperatureKelvin, 0.0f, true
                ));
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(entityId, BOX, faces, 1));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(entityId, position, Matrix3d.IDENTITY));
    }

    private static IrSeekerFrameResult querySideFaceAtDepth(BodyBounds bounds, float depth) {
        LodWorld world = new LodWorld("depth-" + depth, 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "depth-target",
                bounds,
                List.of(new ExposedGridFace(9, 0, 0, SensorFace.EAST, 1000.0f, depth, true)),
                16
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "depth-target",
                new Vec3d(0.0, 2.0, 40.0),
                Matrix3d.IDENTITY
        ));
        return world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "depth-seeker",
                new Vec3d(30.0, 2.0, 0.0),
                new Vec3d(-30.0, 0.0, 40.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                100.0,
                101,
                51,
                8,
                32,
                64,
                "seeker-body",
                0.5
        ));
    }

    private static float leftHalfRadiance(IrSeekerFrameResult result) {
        return regionRadiance(result, 0, result.width() / 2, 0, result.height());
    }

    private static float rightHalfRadiance(IrSeekerFrameResult result) {
        return regionRadiance(result, result.width() / 2 + 1, result.width(), 0, result.height());
    }

    private static float topHalfRadiance(IrSeekerFrameResult result) {
        return regionRadiance(result, 0, result.width(), 0, result.height() / 2);
    }

    private static float bottomHalfRadiance(IrSeekerFrameResult result) {
        return regionRadiance(result, 0, result.width(), result.height() / 2 + 1, result.height());
    }

    private static float regionRadiance(IrSeekerFrameResult result, int minU, int maxU, int minV, int maxV) {
        float total = 0.0f;
        for (int v = minV; v < maxV; v++) {
            for (int u = minU; u < maxU; u++) {
                total += result.radianceAt(u, v);
            }
        }
        return total;
    }

    private static float regionContrast(IrSeekerFrameResult result, int minU, int maxU, int minV, int maxV) {
        float[] contrast = result.contrastRadiance();
        float total = 0.0f;
        for (int v = minV; v < maxV; v++) {
            for (int u = minU; u < maxU; u++) {
                total += contrast[v * result.width() + u];
            }
        }
        return total;
    }

    @Test
    void aggregateSplatFootprintFollowsHotTexelsInsteadOfBoundingBoxFace() {
        LodWorld world = new LodWorld("hot-region", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "quarter-hot",
                new BodyBounds(new Vec3d(-4.0, -2.0, -2.0), new Vec3d(4.0, 2.0, 2.0)),
                quarterHotNorthFaces(),
                16
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "quarter-hot", new Vec3d(0.0, 0.0, 80.0), Matrix3d.IDENTITY
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(hotRegionQuery());

        float[] contrast = result.contrastRadiance();
        assertTrue(contrast[8 * 16 + 7] > 0.0f, "hot texel region must receive signal");
        assertEquals(
                0.0f, contrast[8 * 16 + 8],
                "bounding-box texels without any mapped surface must stay dark"
        );
        assertTrue(result.hasCentroid());
        assertTrue(result.centroidU() < 0.5, "centroid must sit over the hot left region");
    }

    @Test
    void emptyBoundingBoxTexelsStayTransparentInsteadOfPaintingBlack() {
        LodWorld world = new LodWorld("transparent-shell", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "quarter-hot",
                new BodyBounds(new Vec3d(-4.0, -2.0, -2.0), new Vec3d(4.0, 2.0, 2.0)),
                quarterHotNorthFaces(),
                16
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "quarter-hot", new Vec3d(0.0, 0.0, 80.0), Matrix3d.IDENTITY
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(
                hotRegionQuery().withSensorProfile(IrSensorProfile.gameplayBalancedLwir(), 1L)
        );

        float[] contrast = result.contrastRadiance();
        assertEquals(0.0f, contrast[8 * 16 + 8], "empty texels must not add contrast");
        assertTrue(
                result.radianceAt(8, 8) > 1.5e-4f,
                "empty texels must show the sky background, not a black face: "
                        + result.radianceAt(8, 8)
        );
        assertTrue(contrast[8 * 16 + 7] > 0.0f, "hot texel region must receive signal");
    }

    @Test
    void rawBlockEntityBoundingBoxDoesNotLeakIntoAbsoluteIrScene() {
        LodWorld world = new LodWorld("no-obb-scene-leak", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "single-block-face",
                new BodyBounds(new Vec3d(-8.0, -8.0, -1.0), new Vec3d(8.0, 8.0, 1.0)),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, 1000.0f, 0.0f, true
                )),
                1
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "single-block-face", new Vec3d(0.0, 0.0, 40.0), Matrix3d.IDENTITY
        ));
        IrSensorProfile noiseless = new IrSensorProfile(
                "noiseless-scene-leak-test", true, IrBand.LWIR,
                0.0, 0.0, 240.0, 288.0, 285.0, 1.0e-3
        );

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "scene-leak-seeker",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                100.0,
                64,
                64,
                8,
                16,
                4_096,
                "seeker-body",
                0.5,
                noiseless,
                0L
        ));

        float expectedSky = (float) (
                InfraredRadianceLut.relativeRadiance(
                        noiseless.skyTemperatureKelvin(), noiseless.band()
                ) * noiseless.backgroundScale()
        );
        assertEquals(
                expectedSky,
                result.radianceAt(24, 32),
                1.0e-8f,
                "a pixel inside the OBB plane but outside the real block face must remain sky"
        );
        assertEquals(0.0f, result.contrastRadiance()[32 * result.width() + 24]);
        assertTrue(positiveContrastPixels(result) > 0, "the real block face must remain visible");
    }

    @Test
    void rawBlockEntityBoundingBoxDoesNotEraseWarmerSurfaceBehindIt() {
        LodWorld world = new LodWorld("no-obb-background-hole", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "single-block-face",
                new BodyBounds(new Vec3d(-8.0, -8.0, -1.0), new Vec3d(8.0, 8.0, 1.0)),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, 1000.0f, 0.0f, true
                )),
                1
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "single-block-face", new Vec3d(0.0, 0.0, 40.0), Matrix3d.IDENTITY
        ));

        SixFaceSignalTexture backdropTexture = SixFaceSignalTexture.blank(1);
        backdropTexture.face(SensorFace.NORTH).fillUniformTemperature(288.0f, 0.0f, true);
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "warm-backdrop",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-20.0, -20.0, -1.0), new Vec3d(20.0, 20.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 70.0), Matrix3d.IDENTITY,
                        Vec3d.ZERO, Vec3d.ZERO
                ),
                backdropTexture,
                List.of()
        ));
        IrSensorProfile noiseless = new IrSensorProfile(
                "noiseless-background-hole-test", true, IrBand.LWIR,
                0.0, 0.0, 240.0, 288.0, 285.0, 1.0e-3
        );

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "background-hole-seeker",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                100.0,
                64,
                64,
                8,
                16,
                4_096,
                "seeker-body",
                0.5,
                noiseless,
                0L
        ));

        int controlPixel = 32 * result.width() + 20;
        int emptyObbPixel = 32 * result.width() + 24;
        assertTrue(
                result.background()[controlPixel] > 2.0f * InfraredRadianceLut.relativeRadiance(
                        noiseless.skyTemperatureKelvin(), noiseless.band()
                ) * noiseless.backgroundScale(),
                "the control ray must hit the warm backdrop"
        );
        assertEquals(
                result.background()[controlPixel],
                result.background()[emptyObbPixel],
                1.0e-8f,
                "an empty point inside the raw entity OBB must retain the warm surface behind it"
        );
        assertEquals(
                result.background()[emptyObbPixel],
                result.radiance()[emptyObbPixel],
                1.0e-8f,
                "the empty OBB point must not become a sky-coloured phantom target surface"
        );
    }

    @Test
    void opaqueRawMetalFaceDoesNotCopyTheSurfaceBehindIt() {
        IrSeekerFrameResult coldBackdrop = opaqueRawMetalFaceFrame(240.0f);
        IrSeekerFrameResult warmBackdrop = opaqueRawMetalFaceFrame(320.0f);
        int center = 32 * coldBackdrop.width() + 32;

        assertTrue(
                Math.abs(coldBackdrop.background()[center] - warmBackdrop.background()[center])
                        > 1.0e-4f,
                "the control backdrops must have strongly different radiance: cold="
                        + coldBackdrop.background()[center] + ", warm="
                        + warmBackdrop.background()[center]
        );
        assertEquals(
                coldBackdrop.radiance()[center],
                warmBackdrop.radiance()[center],
                1.0e-8f,
                "zero-transmission metal must emit/reflect its environment, not reproduce "
                        + "the line-of-sight surface behind it"
        );
        double expectedOpaqueMetal = (
                0.20 * InfraredRadianceLut.relativeRadiance(293.15, IrBand.LWIR)
                        + 0.80 * InfraredRadianceLut.relativeRadiance(288.0, IrBand.LWIR)
        ) * 1.0e-3;
        assertEquals(
                expectedOpaqueMetal,
                coldBackdrop.radiance()[center],
                1.0e-8,
                "opaque metal must combine its own emission with the diffuse environment"
        );
    }

    private static IrSeekerFrameResult opaqueRawMetalFaceFrame(float backdropKelvin) {
        LodWorld world = new LodWorld("opaque-metal-" + backdropKelvin, 4.0, () -> {});
        List<ExposedGridFace> metalFaces = new ArrayList<>();
        for (int blockY = -2; blockY < 2; blockY++) {
            for (int blockX = -2; blockX < 2; blockX++) {
                metalFaces.add(new ExposedGridFace(
                        blockX, blockY, -1, SensorFace.NORTH,
                        293.15f, 0.0f, true, SensorMaterialProfile.METAL_ID
                ));
            }
        }
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "opaque-metal-face",
                new BodyBounds(new Vec3d(-2.0, -2.0, -1.0), new Vec3d(2.0, 2.0, 1.0)),
                metalFaces,
                4
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "opaque-metal-face", new Vec3d(0.0, 0.0, 20.0), Matrix3d.IDENTITY
        ));

        SixFaceSignalTexture backdropTexture = SixFaceSignalTexture.blank(1);
        backdropTexture.face(SensorFace.NORTH).fillUniformTemperature(
                backdropKelvin, 0.0f, true
        );
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "opaque-metal-backdrop",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-20.0, -20.0, -1.0), new Vec3d(20.0, 20.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 40.0), Matrix3d.IDENTITY,
                        Vec3d.ZERO, Vec3d.ZERO
                ),
                backdropTexture,
                List.of()
        ));
        IrSensorProfile noiseless = new IrSensorProfile(
                "opaque-metal-test", true, IrBand.LWIR,
                0.0, 0.0, 240.0, 288.0, 285.0, 1.0e-3
        );
        return world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "opaque-metal-seeker",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                100.0,
                64,
                64,
                8,
                16,
                4_096,
                "seeker-body",
                0.5,
                noiseless,
                0L
        ));
    }

    @Test
    void projectedThermalFaceKeepsRollAngleAndDoesNotFillBoundingRectangleCorners() {
        LodWorld world = new LodWorld("rotated-face", 4.0, () -> {});
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-6.0, -2.0, -0.5),
                new Vec3d(6.0, 2.0, 0.5)
        );
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(1);
        texture.face(SensorFace.NORTH).fillUniformTemperature(1000.0f, 0.0f, true);
        double angle = Math.toRadians(30.0);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        Matrix3d roll = Matrix3d.fromRowMajor(new double[]{
                cos, -sin, 0.0,
                sin, cos, 0.0,
                0.0, 0.0, 1.0
        });
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "rolled-panel",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 40.0), roll, Vec3d.ZERO, Vec3d.ZERO
                ),
                texture
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "roll-seeker",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                100.0,
                128,
                128,
                8,
                16,
                16_384,
                "seeker-body",
                0.5
        ));

        float[] contrast = result.contrastRadiance();
        double measuredAngle = contrastPrincipalAxisDegrees(contrast, result.width(), result.height());
        assertTrue(
                Math.abs(measuredAngle + 30.0) < 2.0,
                "projected face angle=" + measuredAngle
        );
        assertEquals(
                0.0f,
                contrast[40 * result.width() + 34],
                "pixel inside the axis-aligned bounds but outside the rotated face must stay dark"
        );
        assertTrue(contrast[64 * result.width() + 64] > 0.0f);
    }

    @Test
    void obliqueNearFieldKeepsAuthoritativeFaceHiddenBehindSameTextureTexel() {
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-2.0, -1.0, -2.0),
                new Vec3d(2.0, 2.0, 2.0)
        );
        ExposedGridFace front = new ExposedGridFace(
                0, 0, -2, SensorFace.NORTH, 1000.0f, 0.0f, true
        );
        ExposedGridFace rear = new ExposedGridFace(
                0, 0, 0, SensorFace.NORTH, 1000.0f, 0.0f, true
        );
        IrSeekerFrameResult frontOnly = queryObliqueRawFaces(bounds, List.of(front));
        IrSeekerFrameResult bothLayers = queryObliqueRawFaces(bounds, List.of(front, rear));

        assertTrue(
                positiveContrastPixels(bothLayers) > positiveContrastPixels(frontOnly),
                "the rear authoritative face must reappear at an oblique angle instead of "
                        + "being permanently discarded by the cardinal texture projection"
        );
    }

    private static IrSeekerFrameResult queryObliqueRawFaces(
            BodyBounds bounds,
            List<ExposedGridFace> faces
    ) {
        LodWorld world = new LodWorld("oblique-layers", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "layered-panel", bounds, faces, 4
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "layered-panel", new Vec3d(0.0, 0.0, 40.0), Matrix3d.IDENTITY
        ));
        return world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "oblique-seeker",
                new Vec3d(12.0, 0.0, 0.0),
                new Vec3d(-12.0, 0.0, 40.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(20.0),
                100.0,
                128,
                128,
                8,
                16,
                16_384,
                "seeker-body",
                0.5
        ));
    }

    private static int positiveContrastPixels(IrSeekerFrameResult result) {
        int count = 0;
        for (float value : result.contrastRadiance()) {
            if (value > 0.0f) {
                count++;
            }
        }
        return count;
    }

    private static double contrastPrincipalAxisDegrees(float[] values, int width, int height) {
        double total = 0.0;
        double meanX = 0.0;
        double meanY = 0.0;
        for (int index = 0; index < values.length; index++) {
            double value = Math.max(0.0, values[index]);
            total += value;
            meanX += (index % width + 0.5) * value;
            meanY += (index / width + 0.5) * value;
        }
        meanX /= total;
        meanY /= total;
        double xx = 0.0;
        double yy = 0.0;
        double xy = 0.0;
        for (int index = 0; index < values.length; index++) {
            double value = Math.max(0.0, values[index]);
            double dx = index % width + 0.5 - meanX;
            double dy = index / width + 0.5 - meanY;
            xx += dx * dx * value;
            yy += dy * dy * value;
            xy += dx * dy * value;
        }
        return Math.toDegrees(0.5 * Math.atan2(2.0 * xy, xx - yy));
    }

    private static List<ExposedGridFace> quarterHotNorthFaces() {
        List<ExposedGridFace> faces = new java.util.ArrayList<>();
        for (int x = -4; x < -2; x++) {
            for (int y = -2; y < 2; y++) {
                faces.add(new ExposedGridFace(x, y, -2, SensorFace.NORTH, 1000.0f, 0.0f, true));
            }
        }
        return faces;
    }

    private static IrSeekerFrameQuery hotRegionQuery() {
        return new IrSeekerFrameQuery(
                "region-seeker",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(20.0),
                200.0,
                16,
                16,
                8,
                16,
                256,
                "seeker-body",
                0.5
        );
    }

    private static LodTerrainCell terrainCell(int gridX, int gridY, int gridZ, float opaqueRatio) {
        return new LodTerrainCell(
                Math.floorDiv(gridX, 4),
                Math.floorDiv(gridZ, 4),
                Math.floorMod(gridX, 4),
                gridY,
                Math.floorMod(gridZ, 4),
                LodTerrainCell.Type.SOLID,
                1.0f,
                opaqueRatio,
                1.0f,
                gridY * LodTerrainChunk.DEFAULT_CELL_SIZE,
                (gridY + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                0.0f
        );
    }

    private static List<ExposedGridFace> underShipFaces(int baseX, int y, int z, int placedBlocks) {
        java.util.ArrayList<ExposedGridFace> faces = new java.util.ArrayList<>();
        for (int i = 0; i < placedBlocks; i++) {
            int x = baseX + i;
            faces.add(new ExposedGridFace(x, y, z, SensorFace.WEST, 298.0, 0.0f, true));
            faces.add(new ExposedGridFace(x, y, z, SensorFace.DOWN, 298.0, 0.0f, true));
            faces.add(new ExposedGridFace(x, y, z, SensorFace.NORTH, 298.0, 0.0f, true));
            faces.add(new ExposedGridFace(x, y, z, SensorFace.SOUTH, 298.0, 0.0f, true));
            faces.add(new ExposedGridFace(x, y, z, SensorFace.UP, 298.0, 0.0f, true));
        }
        return faces;
    }
}
