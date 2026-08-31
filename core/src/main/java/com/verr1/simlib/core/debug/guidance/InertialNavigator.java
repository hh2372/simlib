package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * Simulated inertial navigation system for a seekerless missile: it integrates its own
 * position from the launch alignment fix and the commanded velocity, so the missile
 * always knows where it is without any external position source. The constant-velocity
 * flight model integrates exactly (INS position equals truth); drift/error models
 * belong to downstream guidance-fidelity work — the point of this layer is that the
 * guidance law only ever reads the missile's <em>own</em> position estimate, never
 * world truth.
 */
public final class InertialNavigator {
    private Vec3d position;

    /** Aligns the INS at the launch fix. */
    public InertialNavigator(Vec3d launchFix) {
        this.position = launchFix == null ? Vec3d.ZERO : launchFix;
    }

    /** Latest inertial position estimate. */
    public Vec3d position() {
        return position;
    }

    /** One integration step with the missile's commanded velocity. */
    public void step(Vec3d direction, double speedMps, double dtSeconds) {
        position = GuidanceMath.add(
                position,
                GuidanceMath.scale(direction, speedMps * Math.max(0.0, dtSeconds))
        );
    }
}
