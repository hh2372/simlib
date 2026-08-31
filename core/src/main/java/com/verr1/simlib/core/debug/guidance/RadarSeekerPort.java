package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarPlatformState;

/** Radar seeker head port: outputs raw bearing measurements, never prediction. */
public interface RadarSeekerPort {
    RadarSeekerOutput update(RadarPlatformState platform, long nowNanos);

    RadarSeekerConfig config();

    String seekerId();

    /** Convenience for the missile loop: steering snapshot with the missile as platform. */
    default MissileSeekerFrame toMissileFrame(RadarSeekerOutput output) {
        return toMissileFrame(output, SeekerKind.RADAR);
    }

    /** Same frame conversion but tagged with the actual seeker kind (SARH/PASSIVE). */
    default MissileSeekerFrame toMissileFrame(RadarSeekerOutput output, SeekerKind kind) {
        return new MissileSeekerFrame(
                kind,
                output.hasTarget(),
                output.hasTarget() ? output.targetDirection() : Vec3d.ZERO,
                output.targetId(),
                output.signalStrength(),
                output.status()
        );
    }
}
