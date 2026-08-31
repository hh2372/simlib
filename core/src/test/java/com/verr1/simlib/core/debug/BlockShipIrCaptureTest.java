package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockShipIrCaptureTest {
    @Test
    void captureMatrixCoversTwentySixDistinctAngles() {
        List<BlockShipIrCaptureSupport.CaptureView> views =
                BlockShipIrCaptureSupport.allViews();

        assertEquals(26, views.size());
        assertEquals(26, new HashSet<>(views.stream()
                .map(BlockShipIrCaptureSupport.CaptureView::id).toList()).size());
        assertTrue(views.stream().anyMatch(view -> view.id().equals("top")));
        assertTrue(views.stream().anyMatch(view -> view.id().equals("bottom")));
    }

    @Test
    void productionRawFaceFrameMatchesIndependentUnitFaceTheory() {
        BlockShipIrCaptureSupport.ComparisonRun result =
                BlockShipIrCaptureSupport.compareInMemory(96, List.of(
                        "elev_p00_az_000",
                        "elev_p30_az_045",
                        "elev_m30_az_225",
                        "top",
                        "bottom"
                ));

        assertTrue(result.pass());
        assertEquals(2_540, result.theoreticalFaces());
        assertEquals(377, result.surfacePatches());
        assertEquals(0, result.actualOnlyPixels());
        assertEquals(0, result.theoryOnlyPixels());
        assertEquals(0, result.darkInteriorPixels());
        assertEquals(0, result.negativeContrastPixels());
        assertEquals(0, result.interiorRadianceMismatchPixels());
        assertTrue(result.normalizedRmse() < 1.0e-5);
    }

    @Test
    void blockShipBoundingBoxNeverReplacesContrastingBackdropWithSky() {
        IrSeekerFrameResult control = contrastingBackdropFrame(false);
        IrSeekerFrameResult withBlockShip = contrastingBackdropFrame(true);

        int mismatches = 0;
        float maximumError = 0.0f;
        for (int pixel = 0; pixel < control.background().length; pixel++) {
            float error = Math.abs(control.background()[pixel] - withBlockShip.background()[pixel]);
            maximumError = Math.max(maximumError, error);
            if (error > 1.0e-8f) {
                mismatches++;
            }
        }
        assertEquals(
                0, mismatches,
                "the 2540-face block ship OBB must not punch sky-coloured pixels through "
                        + "the contrasting backdrop; maximumError=" + maximumError
        );
        assertTrue(
                withBlockShip.samplesProjected() > 1_000,
                "the regression view must contain a resolved block-ship silhouette"
        );
    }

    @Test
    void opaqueBlockShipInteriorDoesNotFollowBackdropTemperature() {
        IrSeekerFrameResult coldBackdrop = contrastingBackdropFrame(true, 240.0f);
        IrSeekerFrameResult warmBackdrop = contrastingBackdropFrame(true, 320.0f);
        int center = 96 * coldBackdrop.width() + 96;

        assertTrue(
                Math.abs(coldBackdrop.background()[center] - warmBackdrop.background()[center])
                        > 1.0e-4f,
                "the control backdrops must differ behind the real block ship"
        );
        assertEquals(
                coldBackdrop.radiance()[center],
                warmBackdrop.radiance()[center],
                1.0e-8f,
                "the 2540-face ship's opaque center must not reproduce the rear backdrop"
        );
    }

    private static IrSeekerFrameResult contrastingBackdropFrame(boolean includeBlockShip) {
        return contrastingBackdropFrame(includeBlockShip, 288.0f);
    }

    private static IrSeekerFrameResult contrastingBackdropFrame(
            boolean includeBlockShip,
            float backdropKelvin
    ) {
        LodWorld world = new LodWorld("block-ship-contrasting-backdrop", 4.0, () -> {});
        if (includeBlockShip) {
            VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
            world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(
                    "block-ship", model.bounds(), model.exposedFaces(), 64
            ));
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    "block-ship", new Vec3d(0.0, 8.0, 50.0), Matrix3d.IDENTITY
            ));
        }

        SixFaceSignalTexture backdropTexture = SixFaceSignalTexture.blank(1);
        backdropTexture.face(SensorFace.NORTH).fillUniformTemperature(
                backdropKelvin, 0.0f, true
        );
        world.putPhysicalEntity(new PhysicalCubeEntity(
                "warm-backdrop",
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-60.0, -60.0, -1.0), new Vec3d(60.0, 60.0, 1.0)),
                BodyTransformSnapshot.fromRotationMatrix(
                        new Vec3d(0.0, 0.0, 100.0), Matrix3d.IDENTITY,
                        Vec3d.ZERO, Vec3d.ZERO
                ),
                backdropTexture,
                List.of()
        ));

        Vec3d origin = new Vec3d(45.0, 35.0, 0.0);
        Vec3d forward = normalize(new Vec3d(-45.0, -27.0, 50.0));
        IrSensorProfile profile = new IrSensorProfile(
                "block-ship-backdrop-profile", true, IrBand.LWIR,
                0.0, 0.0, 240.0, 288.0, 285.0, 1.0e-3
        );
        return world.queryIrSeekerFrame(new IrSeekerFrameQuery(
                "block-ship-backdrop-seeker",
                origin, forward, new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0), 200.0,
                192, 192,
                4, 16, 192 * 192,
                "camera", 0.5, profile, 0L
        ));
    }

    private static Vec3d normalize(Vec3d vector) {
        double length = Math.sqrt(
                vector.x() * vector.x() + vector.y() * vector.y() + vector.z() * vector.z()
        );
        return new Vec3d(vector.x() / length, vector.y() / length, vector.z() / length);
    }
}
