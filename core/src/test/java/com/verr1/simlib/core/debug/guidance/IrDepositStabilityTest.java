package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression for the live-viewer far-ship flicker: with a static block ship at 2400 m,
 * sub-pixel camera jitter must neither erase the hot pixels nor pump their total excess.
 * The old shared 16-probe budget starved every ship to ~3 probes and the resulting
 * quantised maintenance fraction (0, 1/3, 2/3, 1) erased or dimmed the whole target
 * frame-to-frame; the coverage-weighted pixel referendum + per-target 9-probe budget
 * keeps the deposit continuous.
 */
class IrDepositStabilityTest {

    @Test
    void microJitterNeitherErasesNorPumps() {
        VesselBlueprint.Model ship = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        LodWorld world = new LodWorld("ir-flicker-probe", 4.0, () -> {});
        world.applyPhysicalEntitySurfacePatch(
                new PhysicalEntitySurfacePatchInput(
                        "ship", ship.bounds(), ship.exposedFaces(), List.of(), 16
                ),
                new PhysicalEntityPoseInput(
                        "ship", Vec3d.ZERO, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                )
        );
        InfraredSeeker seeker = new InfraredSeeker(
                "debug-ir", 64, IrSensorProfile.gameplayBalancedLwir()
        );
        double halfAngle = Math.toRadians(35.0);
        double previousSum = Double.NaN;
        for (int step = 0; step <= 20; step++) {
            double dx = step * 0.05;
            IrSeekerFrameQuery query = seeker.query(
                    new Vec3d(dx, 6.0, -2400.0),
                    new Vec3d(0.0, 0.0, 1.0),
                    new Vec3d(0.0, 1.0, 0.0),
                    halfAngle, 4800.0, 16, 16,
                    null, 0.5, 0L
            );
            IrSeekerFrameResult frame = world.queryIrSeekerFrame(query);
            float[] radiance = frame.radiance();
            float[] background = frame.background();
            double sum = 0.0;
            int hotPixels = 0;
            for (int i = 0; i < radiance.length; i++) {
                double c = radiance[i] - background[i];
                if (c > 1.0e-9) {
                    sum += c;
                    hotPixels++;
                }
            }
            assertTrue(hotPixels > 0 && sum > 1.0e-5,
                    "hot pixels erased at jitter dx=" + dx + " sum=" + sum);
            if (Double.isFinite(previousSum)) {
                double ratio = Math.max(sum, previousSum) / Math.min(sum, previousSum);
                assertTrue(ratio < 1.2,
                        "total excess pumped " + previousSum + " -> " + sum
                                + " at dx=" + dx);
            }
            previousSum = sum;
        }
    }

    @Test
    void everyAcceptedTargetGetsItsNineProbes() {
        LodWorld world = new LodWorld("ir-probe-budget", 4.0, () -> {});
        for (int i = 0; i < 5; i++) {
            VesselBlueprint.Model ship = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
            world.applyPhysicalEntitySurfacePatch(
                    new PhysicalEntitySurfacePatchInput(
                            "ship-" + i, ship.bounds(), ship.exposedFaces(), List.of(), 16
                    ),
                    new PhysicalEntityPoseInput(
                            "ship-" + i, new Vec3d((i - 2) * 120.0, 0.0, 0.0),
                            Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                    )
            );
        }
        InfraredSeeker seeker = new InfraredSeeker(
                "debug-ir", 64, IrSensorProfile.gameplayBalancedLwir()
        );
        IrSeekerFrameQuery query = seeker.query(
                new Vec3d(0.0, 200.0, -900.0),
                new Vec3d(0.0, -0.2, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(35.0), 4800.0, 16, 16,
                null, 0.5, 0L
        );
        IrSeekerFrameResult frame = world.queryIrSeekerFrame(query);
        assertEquals(5, frame.diagnostics().targetAccepted(),
                "all five ships must be accepted from the high camera");
        assertEquals(45, frame.diagnostics().targetMaintenanceRays(),
                "each accepted target must receive its full nine forced probes");
    }
}
