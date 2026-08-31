package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * Unified per-frame seeker snapshot used for missile steering and data recording. It is
 * produced from either {@link RadarSeekerOutput} or {@link IrSeekerOutput}; the missile
 * itself only consumes {@code hasTarget} and {@code targetDirection}.
 */
public record MissileSeekerFrame(
        SeekerKind kind,
        boolean hasTarget,
        Vec3d targetDirection,
        String targetId,
        double signalStrength,
        String status
) {
    public MissileSeekerFrame {
        targetDirection = targetDirection == null ? Vec3d.ZERO : targetDirection;
        signalStrength = Double.isFinite(signalStrength) ? Math.max(0.0, signalStrength) : 0.0;
        status = status == null ? "" : status;
    }

    public static MissileSeekerFrame none(SeekerKind kind, String status) {
        return new MissileSeekerFrame(kind, false, null, null, 0.0, status);
    }
}
