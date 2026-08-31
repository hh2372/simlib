package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/** Terminal result of one guidance run, exported in the run file and the matrix report. */
public record MissileOutcome(
        boolean hit,
        String hitVesselId,
        long hitNanos,
        Vec3d hitPoint,
        MissReason missReason,
        double minApproachMeters,
        String closestVesselId,
        long flightNanos,
        int seekerLostEvents
) {
    public enum MissReason {
        NONE,
        TARGET_LOST,
        TIMEOUT,
        TERRAIN
    }

    public MissileOutcome {
        missReason = missReason == null ? MissReason.NONE : missReason;
        minApproachMeters = Double.isFinite(minApproachMeters)
                ? Math.max(0.0, minApproachMeters) : 0.0;
        flightNanos = Math.max(0L, flightNanos);
        seekerLostEvents = Math.max(0, seekerLostEvents);
    }
}
