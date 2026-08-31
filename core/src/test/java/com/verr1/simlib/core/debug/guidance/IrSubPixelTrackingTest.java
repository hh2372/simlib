package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sub-pixel track-before-detect regression: the world-anchored track must hold its
 * target through seeker rotation, reject stronger distractors outside the gate, and
 * coast on the anchor direction when the blob drops out for a few frames.
 */
class IrSubPixelTrackingTest {

    private static PhysicalCubeEntity hotPanel(String id, double x, double z, double kelvin) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-1.0, -1.0, -1.0), new Vec3d(1.0, 1.0, 1.0)),
                BodyTransformSnapshot.identity(new Vec3d(x, 0.0, z)),
                SixFaceSignalTexture.blank(1),
                List.of(new ExposedGridFace(
                        0, 0, -1, SensorFace.NORTH, kelvin, 0.0f, true,
                        SensorMaterialProfile.METAL_ID
                ))
        );
    }

    private static LodIrSeeker seeker(LodWorld world) {
        IrSeekerConfig config = new IrSeekerConfig(
                16, Math.toRadians(5.0), 15_000.0,
                1.0e-6, IrSensorProfile.gameplayBalancedLwir(), 16, 16, 0.05
        );
        return new LodIrSeeker("track-test", config, null, world::queryIrSeekerFrame);
    }

    private static double offAxisDegrees(Vec3d direction, Vec3d target) {
        Vec3d d = GuidanceMath.normalize(direction, new Vec3d(0.0, 0.0, 1.0));
        Vec3d t = GuidanceMath.normalize(target, new Vec3d(0.0, 0.0, 1.0));
        return Math.toDegrees(Math.acos(
                Math.max(-1.0, Math.min(1.0, GuidanceMath.dot(d, t)))
        ));
    }

    @Test
    void trackRejectsStrongerDistractorOutsideGate() {
        LodWorld world = new LodWorld("ir-track-distractor", 4.0, () -> {});
        world.putPhysicalEntity(hotPanel("weak", 0.0, 400.0, 500.0));
        LodIrSeeker seeker = seeker(world);
        Vec3d forward = new Vec3d(0.0, 0.0, 1.0);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        IrSeekerOutput output = null;
        for (int i = 0; i < 6; i++) {
            output = seeker.update(Vec3d.ZERO, forward, up, 1_000_000_000L);
        }
        assertNotNull(output);
        assertTrue(output.hasTarget(), "must acquire the lone hot panel");
        assertEquals("TRACKING", output.status());

        // A much stronger distractor appears 4.3 degrees off-axis (6.9 px from the
        // tracked target at 16 px / 10 deg, outside the 4 px gate): the global-best
        // rule would jump to it; the track gate must keep the original target.
        world.putPhysicalEntity(hotPanel("strong", 30.0, 400.0, 900.0));
        for (int i = 0; i < 6; i++) {
            output = seeker.update(Vec3d.ZERO, forward, up, 1_000_000_000L);
            assertTrue(output.hasTarget(), "track dropped at distractor frame " + i);
            double offAxis = offAxisDegrees(output.targetDirection(), new Vec3d(0.0, 0.0, 400.0));
            assertTrue(offAxis < 2.0,
                    "track jumped to the distractor: off-axis " + offAxis
                            + " deg at frame " + i);
        }
    }

    @Test
    void worldAnchorKeepsTrackThroughSeekerRotation() {
        LodWorld world = new LodWorld("ir-track-rotate", 4.0, () -> {});
        world.putPhysicalEntity(hotPanel("panel", 0.0, 400.0, 700.0));
        LodIrSeeker seeker = seeker(world);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        IrSeekerOutput output = null;
        for (int i = 0; i < 6; i++) {
            output = seeker.update(Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), up, 1_000_000_000L);
        }
        assertNotNull(output);
        assertEquals("TRACKING", output.status());

        // Rotate the seeker ~2.9 degrees: the target swings ~4.6 px in a 16 px / 10 deg
        // frame, beyond any per-pixel smoothing gate. The world anchor must reproject
        // the prediction onto the target's new position and keep the lock.
        Vec3d rotated = GuidanceMath.normalize(new Vec3d(0.05, 0.0, 1.0), new Vec3d(0.0, 0.0, 1.0));
        for (int i = 0; i < 4; i++) {
            output = seeker.update(Vec3d.ZERO, rotated, up, 1_000_000_000L);
            assertTrue(output.hasTarget(), "track lost after rotation at frame " + i);
            double offAxis = offAxisDegrees(output.targetDirection(), new Vec3d(0.0, 0.0, 400.0));
            assertTrue(offAxis < 2.0,
                    "direction wrong after rotation: " + offAxis + " deg at frame " + i);
        }
    }

    @Test
    void coastOutputsWorldAnchorWhenBlobDropsOut() {
        LodWorld world = new LodWorld("ir-track-coast", 4.0, () -> {});
        world.putPhysicalEntity(hotPanel("panel", 0.0, 400.0, 700.0));
        LodIrSeeker seeker = seeker(world);
        Vec3d forward = new Vec3d(0.0, 0.0, 1.0);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        IrSeekerOutput output = null;
        for (int i = 0; i < 6; i++) {
            output = seeker.update(Vec3d.ZERO, forward, up, 1_000_000_000L);
        }
        assertNotNull(output);
        assertEquals("TRACKING", output.status());

        world.removePhysicalEntity("panel");
        int coastFrames = 0;
        for (int i = 0; i < 6; i++) {
            output = seeker.update(Vec3d.ZERO, forward, up, 1_000_000_000L);
            if (!output.hasTarget()) {
                break;
            }
            assertEquals("COASTING", output.status());
            double offAxis = offAxisDegrees(output.targetDirection(), new Vec3d(0.0, 0.0, 400.0));
            assertTrue(offAxis < 2.0,
                    "coast direction drifted: " + offAxis + " deg at coast frame " + i);
            coastFrames++;
        }
        assertTrue(coastFrames >= 1 && coastFrames < 6,
                "must coast a few frames then drop, coasted=" + coastFrames);
    }
}
