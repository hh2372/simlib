package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * Radar seeker output: raw measurements only. {@code targetDirection} is the pure line of
 * sight to the target's currently detected position; core never predicts or leads.
 */
public record RadarSeekerOutput(
        boolean hasTarget,
        Vec3d targetDirection,
        String targetId,
        double signalStrength,
        double measuredRange,
        double radialVelocity,
        double azimuthRadians,
        double elevationRadians,
        boolean coasting,
        String status
) {
    public RadarSeekerOutput {
        signalStrength = Double.isFinite(signalStrength)
                ? Math.max(0.0, Math.min(1.0, signalStrength)) : 0.0;
        status = status == null ? "" : status;
    }

    public static RadarSeekerOutput none(boolean coasting, String targetId, String status) {
        return new RadarSeekerOutput(
                false, null, targetId, 0.0, 0.0, 0.0, 0.0, 0.0, coasting, status
        );
    }
}
