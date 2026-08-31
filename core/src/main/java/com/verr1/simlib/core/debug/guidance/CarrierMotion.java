package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

/**
 * Manually controllable carrier motion: three-axis velocity plus attitude (yaw/pitch/
 * roll) and an optional yaw rate. The three standard launch conditions are presets over
 * the same fields, and the web carrier endpoint accepts every field individually, so a
 * user can dial in any combination by hand.
 *
 * <ul>
 *   <li>{@code static} — zero velocity, fixed attitude.</li>
 *   <li>{@code straight} — constant speed along the heading (velocity follows yaw).</li>
 *   <li>{@code turning} — like straight plus a yaw rate, so the heading (and the
 *       velocity that follows it) sweeps continuously.</li>
 *   <li>{@code custom} — explicit vx/vy/vz and angles; velocity is used verbatim
 *       ({@code followHeading=false}).</li>
 * </ul>
 */
public record CarrierMotion(
        double vxMps, double vyMps, double vzMps,
        double yawDegrees, double pitchDegrees, double rollDegrees,
        double yawRateDegreesPerSec,
        boolean followHeading
) {
    public CarrierMotion {
        vxMps = finite(vxMps);
        vyMps = finite(vyMps);
        vzMps = finite(vzMps);
        yawDegrees = finite(yawDegrees);
        pitchDegrees = clamp(finite(pitchDegrees), -89.0, 89.0);
        rollDegrees = clamp(finite(rollDegrees), -89.0, 89.0);
        yawRateDegreesPerSec = finite(yawRateDegreesPerSec);
    }

    public static CarrierMotion staticHold() {
        return new CarrierMotion(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false);
    }

    public static CarrierMotion straight(double speedMps, double yawDegrees) {
        double yaw = Math.toRadians(finite(yawDegrees));
        double speed = Math.max(0.0, finite(speedMps));
        return new CarrierMotion(
                Math.sin(yaw) * speed, 0.0, Math.cos(yaw) * speed,
                yawDegrees, 0.0, 0.0, 0.0, true
        );
    }

    public static CarrierMotion turning(double speedMps, double yawDegrees, double yawRateDegreesPerSec) {
        CarrierMotion base = straight(speedMps, yawDegrees);
        return new CarrierMotion(
                base.vxMps(), base.vyMps(), base.vzMps(),
                yawDegrees, 0.0, 0.0, finite(yawRateDegreesPerSec), true
        );
    }

    /** Horizontal speed implied by the velocity vector (m/s). */
    public double horizontalSpeedMps() {
        return Math.sqrt(vxMps * vxMps + vzMps * vzMps);
    }

    public Vec3d velocity() {
        return new Vec3d(vxMps, vyMps, vzMps);
    }

    /** Advances yaw by the yaw rate; heading-following velocity is re-derived. */
    public CarrierMotion integrate(double dtSeconds) {
        double yaw = yawDegrees + yawRateDegreesPerSec * dtSeconds;
        if (!followHeading) {
            return withYawDegrees(yaw);
        }
        double speed = horizontalSpeedMps();
        double radians = Math.toRadians(yaw);
        return new CarrierMotion(
                Math.sin(radians) * speed, vyMps, Math.cos(radians) * speed,
                yaw, pitchDegrees, rollDegrees, yawRateDegreesPerSec, true
        );
    }

    public CarrierMotion withYawDegrees(double newYawDegrees) {
        return new CarrierMotion(
                vxMps, vyMps, vzMps,
                finite(newYawDegrees), pitchDegrees, rollDegrees,
                yawRateDegreesPerSec, followHeading
        );
    }

    /** Attitude matrix R = Ry(yaw) · Rx(pitch) · Rz(roll), row-major. */
    public Matrix3d attitude() {
        double cy = Math.cos(Math.toRadians(yawDegrees));
        double sy = Math.sin(Math.toRadians(yawDegrees));
        double cp = Math.cos(Math.toRadians(pitchDegrees));
        double sp = Math.sin(Math.toRadians(pitchDegrees));
        double cr = Math.cos(Math.toRadians(rollDegrees));
        double sr = Math.sin(Math.toRadians(rollDegrees));
        return Matrix3d.fromRowMajor(new double[]{
                cy * cr + sy * sp * sr, -cy * sr + sy * sp * cr, sy * cp,
                cp * sr, cp * cr, -sp,
                -sy * cr + cy * sp * sr, sy * sr + cy * sp * cr, cy * cp
        });
    }

    private static double finite(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
