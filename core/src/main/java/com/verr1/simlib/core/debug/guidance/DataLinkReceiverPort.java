package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * Missile data-terminal port: reads the shared fire-control data link (information
 * platform) for the designated target. The output is raw uplink data — target
 * id/position/velocity and link age — never a solved intercept; the conversion into a
 * steering direction happens in {@link #toMissileFrame}, mirroring the seeker ports.
 */
public interface DataLinkReceiverPort {
    /** One receiver poll against the shared data link. */
    DataLinkReceiverOutput update(String preferredTargetId, long nowNanos);

    String receiverId();

    /**
     * Converts one receiver poll into the unified seeker frame: given the missile's own
     * (inertial) position, steer toward the uplink target extrapolated to now. With no
     * fresh uplink the frame carries no target and the missile continues inertially.
     */
    default MissileSeekerFrame toMissileFrame(
            DataLinkReceiverOutput output,
            Vec3d ownInertialPosition,
            long nowNanos
    ) {
        if (!output.hasMessage()) {
            return MissileSeekerFrame.none(SeekerKind.DATALINK, output.status());
        }
        Vec3d target = output.message() == null
                ? null : output.message().extrapolatedPosition(nowNanos);
        if (target == null) {
            return MissileSeekerFrame.none(SeekerKind.DATALINK, output.status());
        }
        Vec3d direction = GuidanceMath.normalize(
                GuidanceMath.subtract(target, ownInertialPosition),
                Vec3d.ZERO
        );
        return new MissileSeekerFrame(
                SeekerKind.DATALINK,
                true,
                direction,
                output.message().targetId(),
                output.message().quality(),
                output.status()
        );
    }
}
