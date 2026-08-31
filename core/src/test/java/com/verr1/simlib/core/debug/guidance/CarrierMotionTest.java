package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Matrix3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Carrier motion semantics: presets, manual fields, integration and attitude. */
class CarrierMotionTest {

    @Test
    void presetsCoverTheThreeLaunchConditions() {
        CarrierMotion staticHold = CarrierMotion.staticHold();
        assertEquals(0.0, staticHold.horizontalSpeedMps());
        assertEquals(0.0, staticHold.yawRateDegreesPerSec());
        assertFalse(staticHold.followHeading());

        CarrierMotion straight = CarrierMotion.straight(12.0, 90.0);
        assertEquals(12.0, straight.horizontalSpeedMps(), 1.0e-9);
        assertEquals(12.0, straight.vxMps(), 1.0e-9);
        assertEquals(0.0, straight.vzMps(), 1.0e-9);
        assertTrue(straight.followHeading());

        CarrierMotion turning = CarrierMotion.turning(12.0, 0.0, 8.0);
        assertEquals(8.0, turning.yawRateDegreesPerSec());
        assertEquals(12.0, turning.vzMps(), 1.0e-9);
        assertTrue(turning.followHeading());
    }

    @Test
    void turningIntegratesHeadingAndFollowsVelocity() {
        CarrierMotion motion = CarrierMotion.turning(10.0, 0.0, 90.0);
        CarrierMotion after = motion.integrate(1.0);
        assertEquals(90.0, after.yawDegrees(), 1.0e-9);
        // After 90 degrees of yaw the heading-following velocity points along +X.
        assertEquals(10.0, after.vxMps(), 1.0e-9);
        assertEquals(0.0, after.vzMps(), 1.0e-9);
    }

    @Test
    void manualMotionKeepsExplicitVelocityAndRates() {
        CarrierMotion manual = new CarrierMotion(3.0, 1.5, -4.0, 20.0, 5.0, -7.0, 12.0, false);
        CarrierMotion after = manual.integrate(0.5);
        assertEquals(3.0, after.vxMps(), "manual velocity must be used verbatim");
        assertEquals(-4.0, after.vzMps(), 1.0e-9);
        assertEquals(26.0, after.yawDegrees(), 1.0e-9, "yaw rate still integrates");
    }

    @Test
    void attitudeIsOrthonormalAndYawOnlyMatchesHeadingRotation() {
        CarrierMotion yawOnly = new CarrierMotion(0, 0, 10.0, 37.0, 0.0, 0.0, 0.0, false);
        Matrix3d attitude = yawOnly.attitude();
        assertTrue(attitude.isOrthonormal(1.0e-9));
        // yaw=37: forward (+Z body axis) must map to (sin37, 0, cos37).
        var forward = attitude.transform(new com.verr1.simlib.core.math.Vec3d(0.0, 0.0, 1.0));
        assertEquals(Math.sin(Math.toRadians(37.0)), forward.x(), 1.0e-9);
        assertEquals(0.0, forward.y(), 1.0e-9);
        assertEquals(Math.cos(Math.toRadians(37.0)), forward.z(), 1.0e-9);

        CarrierMotion full = new CarrierMotion(0, 0, 0, 12.0, 8.0, -15.0, 0.0, false);
        assertTrue(full.attitude().isOrthonormal(1.0e-9));
    }

    @Test
    void pitchAndRollAreClampedAndNonFiniteFieldsSanitized() {
        CarrierMotion motion = new CarrierMotion(
                Double.NaN, Double.POSITIVE_INFINITY, 5.0, 900.0, 120.0, -95.0, Double.NaN, false);
        assertEquals(0.0, motion.vxMps());
        assertEquals(0.0, motion.vyMps());
        assertEquals(89.0, motion.pitchDegrees(), 1.0e-9);
        assertEquals(-89.0, motion.rollDegrees(), 1.0e-9);
    }
}
