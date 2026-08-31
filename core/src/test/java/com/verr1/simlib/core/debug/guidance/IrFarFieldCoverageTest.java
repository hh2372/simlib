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
 * Far-field raw-face coverage regression: a block ship viewed through the same fully
 * sampled 64x64 / 70-degree path the web viewer uses must keep a positive contrast
 * deposit from 500 m out to the 4800 m frame range. The previous slot-count coverage
 * ({@code coveredSamples / samplesPerPixel}) overstated the pixel coverage of sub-pixel
 * sliver faces by up to 16x per slot, so the baseline subtraction in the composite
 * pushed distant ships below the background and the hot signal disappeared (negative
 * contrast) until the user zoomed in enough for quads to exceed one pixel.
 */
class IrFarFieldCoverageTest {

    @Test
    void seekerLocksClearLineOfSightShipAtLongRange() {
        // The sensitivity-floor fix (2026-08-17): with terrain contrast structurally
        // zero, the old background+8K physical gate only suppressed genuine distant
        // targets. A clear-LOS block ship at 2.4 km must now lock through the full
        // LodIrSeeker chain, not just deposit contrast.
        VesselBlueprint.Model ship = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        LodWorld world = new LodWorld("ir-far-lock", 4.0, () -> {});
        world.applyPhysicalEntitySurfacePatch(
                new PhysicalEntitySurfacePatchInput(
                        "ship", ship.bounds(), ship.exposedFaces(), List.of(), 16
                ),
                new PhysicalEntityPoseInput(
                        "ship", Vec3d.ZERO, Matrix3d.IDENTITY, Vec3d.ZERO, Vec3d.ZERO
                )
        );
        LodIrSeeker seeker = new LodIrSeeker(
                "far-lock", IrSeekerConfig.defaults().withResolution(64),
                null, world::queryIrSeekerFrame
        );
        Vec3d origin = new Vec3d(0.0, 6.0, -2400.0);
        Vec3d forward = new Vec3d(0.0, 0.0, 1.0);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        IrSeekerOutput output = null;
        for (int i = 0; i < 8; i++) {
            output = seeker.update(origin, forward, up, 1_000_000_000L);
        }
        assertTrue(output != null && output.hasTarget(),
                "clear-LOS ship at 2.4 km must lock, got "
                        + (output == null ? "null" : output.status()));
        assertTrue(GuidanceMath.dot(output.targetDirection(), forward) > Math.cos(
                        Math.toRadians(5.0)),
                "locked direction must point at the ship");
    }

    @Test
    void farShipKeepsPositiveContrastAtEveryRange() {
        VesselBlueprint.Model ship = VesselBlueprint.forArchetype(VesselArchetype.SHIP);
        LodWorld world = new LodWorld("ir-far-repro", 4.0, () -> {});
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
        double previousContrast = Double.NaN;
        for (int distance = 500; distance <= 4500; distance += 250) {
            IrSeekerFrameQuery query = seeker.query(
                    new Vec3d(0.0, 6.0, -distance),
                    new Vec3d(0.0, 0.0, 1.0),
                    new Vec3d(0.0, 1.0, 0.0),
                    halfAngle, 4800.0, 16, 16,
                    null, 0.5, 0L
            );
            IrSeekerFrameResult frame = world.queryIrSeekerFrame(query);
            assertEquals(9, frame.diagnostics().targetMaintenanceRays(),
                    "forced verdict rays missing at distance=" + distance);
            assertEquals(9, frame.diagnostics().targetMaintenanceHits(),
                    "forced verdict rays must hit the visible ship at distance=" + distance);
            float[] radiance = frame.radiance();
            float[] background = frame.background();
            float contrastPeak = 0.0f;
            for (int i = 0; i < radiance.length; i++) {
                contrastPeak = Math.max(contrastPeak, radiance[i] - background[i]);
            }
            assertTrue(contrastPeak > 1.0e-6,
                    "ship hot signal vanished at distance=" + distance
                            + " contrastPeak=" + contrastPeak
                            + " (sub-pixel coverage must deposit value x exact area)");
            if (Double.isFinite(previousContrast)) {
                assertTrue(contrastPeak < previousContrast * 1.5,
                        "contrast must shrink smoothly with range, not jump: "
                                + previousContrast + " -> " + contrastPeak
                                + " at distance=" + distance);
            }
            previousContrast = contrastPeak;
        }
    }
}
