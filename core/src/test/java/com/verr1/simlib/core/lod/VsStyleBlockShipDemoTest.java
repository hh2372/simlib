package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.debug.VsStyleBlockShipDemo;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceFacePatchBuilder;
import com.verr1.simlib.core.surface.SurfacePatchAudit;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VsStyleBlockShipDemoTest {
    @Test
    void buildsExposedBlockFacesForTheAuthoritativeSurfacePatchPath() {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();

        assertTrue(model.blockCount() > 2_000);
        assertTrue(model.exposedFaces().size() > 1_000);
        assertTrue(model.bounds().sizeX() >= 49.0);
        assertTrue(model.bounds().sizeY() >= 18.0);
        assertTrue(model.bounds().sizeZ() >= 15.0);
        assertTrue(model.surfaceAudit().matches());
        assertEquals(model.exposedFaces().size(), model.surfaceAudit().theoreticalFaces());

        Set<ExposedGridFaceKey> unique = new HashSet<>();
        double minTemperature = Double.POSITIVE_INFINITY;
        double maxTemperature = 0.0;
        Set<String> materials = new HashSet<>();
        for (ExposedGridFace face : model.exposedFaces()) {
            assertTrue(unique.add(ExposedGridFaceKey.of(face)), "duplicate exposed face");
            minTemperature = Math.min(minTemperature, face.temperatureKelvin());
            maxTemperature = Math.max(maxTemperature, face.temperatureKelvin());
            materials.add(face.materialId());
        }

        assertEquals(InfraredThermalModel.blockLightToKelvin(0), minTemperature, 1.0e-9);
        assertEquals(InfraredThermalModel.blockLightToKelvin(15), maxTemperature, 1.0e-9);
        assertTrue(materials.contains(SensorMaterialProfile.METAL_ID));
        assertTrue(materials.contains(SensorMaterialProfile.COMPOSITE_ID));
        assertTrue(materials.contains(SensorMaterialProfile.GLASS_ID));
    }

    @Test
    void auditsProjectionLossSeparatelyFromVsSurfaceExtraction() {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        SixFaceSignalTexture texture = SurfaceTextureMapper.mapLods(
                model.bounds(), model.exposedFaces(), List.of(64),
                new SensorMaterialRegistry()
        ).get(0);

        SurfacePatchAudit.ProjectionResult projection = SurfacePatchAudit.compareProjection(
                model.bounds(), model.exposedFaces(), texture
        );

        assertEquals(2_540, projection.submittedFaces());
        assertEquals(2_384, projection.addressedTexels());
        assertEquals(156, projection.texelCollisions());
        assertEquals(156, projection.hiddenByProjection().size());
        assertEquals(0, projection.extraTexels());
        assertTrue(projection.positionMismatches().isEmpty());
    }

    @Test
    void exactPatchMeshRetainsEveryFaceWithoutBridgingVoidCells() {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();

        SurfacePatchAudit.PatchResult patches = SurfacePatchAudit.comparePatches(
                model.bounds(), model.exposedFaces(),
                SurfaceFacePatchBuilder.build(model.bounds(), model.exposedFaces())
        );

        assertTrue(patches.matches());
        assertEquals(2_540, patches.submittedFaces());
        assertEquals(2_540, patches.patchedFaces());
        assertEquals(377, patches.patchCount());
        assertEquals(0, patches.phantomCells());
        assertEquals(0, patches.outOfRectangleFaces());
        assertEquals(0, patches.positionMismatchFaces());
        assertEquals(0, patches.attributeMismatchFaces());
    }

    @Test
    void bottomIrViewContainsEveryVisibleHullColumnAndNoVoidSurface() {
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        LodWorld world = new LodWorld("block-ship-bottom-ir", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "block-ship", model.bounds(), model.exposedFaces(), 64
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "block-ship", Vec3d.ZERO, Matrix3d.IDENTITY
        ));

        int resolution = 192;
        Vec3d origin = new Vec3d(0.0, -60.0, 0.0);
        double halfAngle = Math.toRadians(35.0);
        IrSensorProfile noiseless = new IrSensorProfile(
                "block-ship-bottom-noiseless", true, IrBand.LWIR,
                0.0, 0.0, 240.0, 288.0, 285.0, 1.0e-3
        );
        IrSeekerFrameResult frame = world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "bottom-seeker", origin,
                new Vec3d(0.0, 1.0, 0.0), new Vec3d(0.0, 0.0, 1.0),
                halfAngle, 200.0, resolution, resolution,
                4, 16, resolution * resolution, "seeker-body", 0.5,
                noiseless, 0L
        ));

        Map<String, ExposedGridFace> nearestBottomByColumn = new HashMap<>();
        for (ExposedGridFace face : model.exposedFaces()) {
            if (face.face() != com.verr1.simlib.core.signal.SensorFace.DOWN) {
                continue;
            }
            String key = face.blockX() + "," + face.blockZ();
            nearestBottomByColumn.merge(key, face, (left, right) ->
                    SurfaceTextureMapper.rawFacePlane(model.bounds(), left)
                            <= SurfaceTextureMapper.rawFacePlane(model.bounds(), right)
                            ? left : right
            );
        }

        float[] contrast = frame.contrastRadiance();
        Set<Integer> expectedCenters = new HashSet<>();
        boolean[] allowedPixels = new boolean[resolution * resolution];
        for (ExposedGridFace face : nearestBottomByColumn.values()) {
            double plane = SurfaceTextureMapper.rawFacePlane(model.bounds(), face);
            Vec3d center = model.bounds().center();
            ScreenPoint projectedCenter = projectBottomPoint(
                    face.blockX() + 0.5 - center.x(),
                    plane - center.y(),
                    face.blockZ() + 0.5 - center.z(),
                    origin, halfAngle, resolution
            );
            int centerX = (int) Math.floor(projectedCenter.x());
            int centerY = (int) Math.floor(projectedCenter.y());
            if (centerX >= 0 && centerX < resolution && centerY >= 0 && centerY < resolution) {
                expectedCenters.add(centerY * resolution + centerX);
            }

            ScreenPoint first = projectBottomPoint(
                    face.blockX() - center.x(), plane - center.y(),
                    face.blockZ() - center.z(), origin, halfAngle, resolution
            );
            ScreenPoint second = projectBottomPoint(
                    face.blockX() + 1.0 - center.x(), plane - center.y(),
                    face.blockZ() + 1.0 - center.z(), origin, halfAngle, resolution
            );
            int minX = Math.max(0, (int) Math.floor(Math.min(first.x(), second.x())) - 1);
            int maxX = Math.min(resolution - 1,
                    (int) Math.ceil(Math.max(first.x(), second.x())) + 1);
            int minY = Math.max(0, (int) Math.floor(Math.min(first.y(), second.y())) - 1);
            int maxY = Math.min(resolution - 1,
                    (int) Math.ceil(Math.max(first.y(), second.y())) + 1);
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    allowedPixels[y * resolution + x] = true;
                }
            }
        }

        int visibleCenters = 0;
        for (int centerIndex : expectedCenters) {
            int cx = centerIndex % resolution;
            int cy = centerIndex / resolution;
            boolean visible = false;
            for (int y = Math.max(0, cy - 1); y <= Math.min(resolution - 1, cy + 1); y++) {
                for (int x = Math.max(0, cx - 1); x <= Math.min(resolution - 1, cx + 1); x++) {
                    visible |= contrast[y * resolution + x] > 1.0e-9f;
                }
            }
            if (visible) {
                visibleCenters++;
            }
        }
        int phantomPixels = 0;
        for (int index = 0; index < contrast.length; index++) {
            if (contrast[index] > 1.0e-9f && !allowedPixels[index]) {
                phantomPixels++;
            }
        }

        assertTrue(expectedCenters.size() > 500,
                "the theoretical underside must cover hundreds of distinct screen cells");
        assertEquals(expectedCenters.size(), visibleCenters,
                "every theoretically visible bottom column must carry IR contrast");
        assertEquals(0, phantomPixels,
                "bottom view must not contain heat on void cells outside the block hull");
    }

    private static ScreenPoint projectBottomPoint(
            double worldX,
            double worldY,
            double worldZ,
            Vec3d origin,
            double halfAngle,
            int resolution
    ) {
        double forwardDepth = worldY - origin.y();
        double tanHalfAngle = Math.tan(halfAngle);
        double screenX = -worldX / forwardDepth / tanHalfAngle;
        double screenY = worldZ / forwardDepth / tanHalfAngle;
        return new ScreenPoint(
                (screenX + 1.0) * 0.5 * resolution,
                (1.0 - screenY) * 0.5 * resolution
        );
    }

    private record ScreenPoint(double x, double y) {
    }
}
