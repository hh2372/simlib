package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * IR seeker head port: output comes only from the sensor's radiance/background dot
 * matrices (accepted-component weighted centroid -> direction vector). There is
 * deliberately no target id and no target position in this port.
 */
public interface IrSeekerPort {
    IrSeekerOutput update(Vec3d origin, Vec3d forward, Vec3d up, long nowNanos);

    IrSeekerConfig config();

    String seekerId();

    /** Convenience for the missile loop: steering snapshot. */
    default MissileSeekerFrame toMissileFrame(IrSeekerOutput output) {
        return new MissileSeekerFrame(
                SeekerKind.IR,
                output.hasTarget(),
                output.hasTarget() ? output.targetDirection() : Vec3d.ZERO,
                null,
                output.signalStrength(),
                output.status()
        );
    }
}
