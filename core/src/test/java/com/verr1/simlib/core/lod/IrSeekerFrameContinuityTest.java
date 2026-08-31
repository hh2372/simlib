package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.IrRadianceMatrixMetrics;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression for the approach discontinuity report: closing on a hot ship in fixed gaze
 * must move the contrast centroid and the received contrast continuously. The old pipeline
 * jumped when the first ray hit a hot texel (model switch), when the projected footprint
 * crossed an integer pixel boundary, and when the surface texture switched LOD.
 */
class IrSeekerFrameContinuityTest {
    private static final BodyBounds SHIP = new BodyBounds(
            new Vec3d(-12.0, -6.0, -12.0),
            new Vec3d(12.0, 6.0, 12.0)
    );

    @Test
    void approachingHotShipMovesCentroidAndContrastContinuously() {
        LodWorld world = new LodWorld("ir-continuity", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "ship", SHIP, hotFaces(8), 16
        ));

        double previousX = Double.NaN;
        double previousY = Double.NaN;
        double previousContrast = Double.NaN;
        double maxCentroidStep = 0.0;
        double maxContrastRatio = 1.0;
        for (int distance = 600; distance >= 200; distance -= 5) {
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "ship", new Vec3d(0.0, 0.0, distance), Matrix3d.IDENTITY
            ));
            IrSeekerFrameResult result = world.queryIrSeekerFrame(query());
            IrRadianceMatrixMetrics metrics = result.contrastMetrics();
            assertTrue(metrics.hasCentroid(), "no centroid at distance=" + distance);
            double x = metrics.centroidPixelX();
            double y = metrics.centroidPixelY();
            double contrast = metrics.totalWeight();
            assertTrue(contrast > 0.0, "no contrast at distance=" + distance);
            // Fixed gaze on the ship axis: the centroid stays near the frame center.
            assertTrue(
                    Math.abs(x - 8.0) < 1.5 && Math.abs(y - 8.0) < 1.5,
                    "centroid off center at distance=" + distance + " x=" + x + " y=" + y
            );
            if (Double.isFinite(previousX)) {
                maxCentroidStep = Math.max(
                        maxCentroidStep, Math.hypot(x - previousX, y - previousY)
                );
                maxContrastRatio = Math.max(
                        maxContrastRatio,
                        Math.max(contrast / previousContrast, previousContrast / contrast)
                );
            }
            previousX = x;
            previousY = y;
            previousContrast = contrast;
        }
        // Old pipeline: 1.80px max single-step centroid jump, 10.71x max contrast step.
        assertTrue(
                maxCentroidStep < 0.5,
                "centroid jumped " + maxCentroidStep + "px in a single 5m step"
        );
        assertTrue(
                maxContrastRatio < 1.5,
                "contrast stepped " + maxContrastRatio + "x in a single 5m step"
        );
    }

    @Test
    void subpixelShipKeepsSubpixelCentroidPrecision() {
        LodWorld world = new LodWorld("ir-continuity-far", 4.0, () -> {});
        world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                "ship", SHIP, hotFaces(8), 16
        ));
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                "ship", new Vec3d(0.0, 0.0, 600.0), Matrix3d.IDENTITY
        ));

        IrSeekerFrameResult result = world.queryIrSeekerFrame(query());
        IrRadianceMatrixMetrics metrics = result.contrastMetrics();

        assertTrue(metrics.hasCentroid());
        // At 600m the ship covers well under one 16x16 pixel; the centroid must still sit
        // on the geometric projection (frame center) instead of a pixel center.
        assertTrue(
                Math.abs(metrics.centroidPixelX() - 8.0) < 0.25,
                "subpixel centroid x=" + metrics.centroidPixelX()
        );
        assertTrue(
                Math.abs(metrics.centroidPixelY() - 8.0) < 0.25,
                "subpixel centroid y=" + metrics.centroidPixelY()
        );
    }

    private static IrSeekerFrameQuery query() {
        return new IrSeekerFrameQuery(
                "seeker",
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0),
                1200.0,
                16,
                16,
                8,
                16,
                256,
                "seeker-body",
                0.5
        );
    }

    private static List<ExposedGridFace> hotFaces(int patchResolution) {
        // One centered, contiguous patchResolution×patchResolution block patch on each
        // outer face. Adjacent unit cells merge into a single planar SurfaceFacePatch,
        // which is what the near/far continuity assertion is designed to exercise.
        List<ExposedGridFace> faces = new ArrayList<>(patchResolution * patchResolution * 6);
        for (SensorFace face : SensorFace.values()) {
            for (int v = 0; v < patchResolution; v++) {
                for (int u = 0; u < patchResolution; u++) {
                    int centerX = -patchResolution / 2 + u;
                    int centerY = -patchResolution / 2 + v;
                    int centerZ = -patchResolution / 2 + u;
                    int blockX = switch (face) {
                        case EAST -> (int) Math.floor(SHIP.max().x()) - 1;
                        case WEST -> (int) Math.floor(SHIP.min().x());
                        case UP, DOWN -> centerX;
                        case SOUTH, NORTH -> centerX;
                    };
                    int blockY = switch (face) {
                        case EAST, WEST -> centerY;
                        case UP -> (int) Math.floor(SHIP.max().y()) - 1;
                        case DOWN -> (int) Math.floor(SHIP.min().y());
                        case SOUTH, NORTH -> centerY;
                    };
                    int blockZ = switch (face) {
                        case EAST, WEST -> centerZ;
                        case UP, DOWN -> centerZ;
                        case SOUTH -> (int) Math.floor(SHIP.max().z()) - 1;
                        case NORTH -> (int) Math.floor(SHIP.min().z());
                    };
                    faces.add(new ExposedGridFace(
                            blockX, blockY, blockZ, face, 420.0, 0.0f, true
                    ));
                }
            }
        }
        return faces;
    }
}
