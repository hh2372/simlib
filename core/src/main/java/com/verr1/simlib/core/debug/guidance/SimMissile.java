package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;

/**
 * Constant-speed missile with seeker-driven heading. Rules are deliberately minimal:
 * <ol>
 *   <li>Seeker has a target  -> velocity direction = seeker output direction.</li>
 *   <li>Seeker has no target -> keep the previous direction.</li>
 *   <li>Swept segment vs vessel AABB -> hit, destroy, record.</li>
 * </ol>
 * No gravity, no acceleration, no prediction of any kind.
 */
public final class SimMissile {
    /** Sink for missile-generated events (HIT/TIMEOUT). */
    @FunctionalInterface
    public interface EventSink {
        void accept(MissileEvent event);
    }

    private final String missileId;
    private final double speedMps;
    private final double maxFlightSeconds;
    private Vec3d position;
    private Vec3d direction;
    private long launchedNanos = Long.MIN_VALUE;
    private MissileState state = MissileState.FLYING;
    private String hitVesselId;
    private Vec3d hitPoint;
    private long endNanos;
    private double minApproachMeters = Double.POSITIVE_INFINITY;
    private String closestVesselId;

    public SimMissile(
            String missileId,
            Vec3d position,
            Vec3d direction,
            double speedMps,
            double maxFlightSeconds
    ) {
        if (missileId == null || missileId.isBlank()) {
            throw new IllegalArgumentException("missileId must not be blank");
        }
        if (!Double.isFinite(speedMps) || speedMps <= 0.0) {
            throw new IllegalArgumentException("speedMps must be positive");
        }
        this.missileId = missileId;
        this.position = position;
        this.direction = GuidanceMath.normalize(direction, new Vec3d(0.0, 0.0, 1.0));
        this.speedMps = speedMps;
        this.maxFlightSeconds = Double.isFinite(maxFlightSeconds) && maxFlightSeconds > 0.0
                ? maxFlightSeconds : 120.0;
    }

    public String missileId() {
        return missileId;
    }

    public Vec3d position() {
        return position;
    }

    public Vec3d direction() {
        return direction;
    }

    public double speedMps() {
        return speedMps;
    }

    public MissileState state() {
        return state;
    }

    public String hitVesselId() {
        return hitVesselId;
    }

    public Vec3d hitPoint() {
        return hitPoint;
    }

    public long launchedNanos() {
        return launchedNanos;
    }

    public long endNanos() {
        return endNanos;
    }

    public double minApproachMeters() {
        return minApproachMeters;
    }

    public String closestVesselId() {
        return closestVesselId;
    }

    /** External kill: the missile struck terrain (crash into an island). */
    public void crash(long nowNanos, Vec3d point) {
        if (state != MissileState.FLYING) {
            return;
        }
        position = point;
        hitPoint = point;
        state = MissileState.CRASHED;
        endNanos = nowNanos;
    }

    /** One simulation frame: steer, move with swept collision, then settle timeouts. */
    public void step(
            long nowNanos,
            double dtSeconds,
            MissileSeekerFrame seekerFrame,
            List<VesselSnapshot> vessels,
            EventSink events
    ) {
        if (state != MissileState.FLYING) {
            return;
        }
        if (launchedNanos == Long.MIN_VALUE) {
            launchedNanos = nowNanos;
        }
        if (seekerFrame != null && seekerFrame.hasTarget()) {
            direction = GuidanceMath.normalize(
                    seekerFrame.targetDirection(), direction
            );
        }
        Vec3d next = GuidanceMath.add(
                position, GuidanceMath.scale(direction, speedMps * Math.max(0.0, dtSeconds))
        );
        updateMissDistance(next, vessels);
        Hit hit = sweepHit(position, next, vessels);
        if (hit != null) {
            position = hit.point();
            hitVesselId = hit.vesselId();
            hitPoint = hit.point();
            state = MissileState.HIT;
            endNanos = nowNanos;
            if (events != null) {
                events.accept(new MissileEvent(
                        nowNanos, MissileEventType.HIT, hit.vesselId(), hit.point()
                ));
            }
            return;
        }
        position = next;
        double elapsedSeconds = (nowNanos - launchedNanos) * 1.0e-9;
        if (elapsedSeconds >= maxFlightSeconds) {
            state = MissileState.MISS_TIMEOUT;
            endNanos = nowNanos;
            if (events != null) {
                events.accept(new MissileEvent(
                        nowNanos, MissileEventType.TIMEOUT,
                        "max flight time " + maxFlightSeconds + "s", position
                ));
            }
        }
    }

    private void updateMissDistance(Vec3d next, List<VesselSnapshot> vessels) {
        for (VesselSnapshot vessel : vessels) {
            double distance = vessel.distanceTo(next);
            if (distance < minApproachMeters) {
                minApproachMeters = distance;
                closestVesselId = vessel.id();
            }
        }
    }

    private record Hit(String vesselId, Vec3d point, double t) {
    }

    /** Earliest swept segment-vs-AABB entry across all vessels (slab method). */
    private static Hit sweepHit(Vec3d from, Vec3d to, List<VesselSnapshot> vessels) {
        Hit best = null;
        for (VesselSnapshot vessel : vessels) {
            double t = segmentAabbEntry(from, to, vessel.min(), vessel.max());
            if (t >= 0.0 && (best == null || t < best.t())) {
                Vec3d point = GuidanceMath.add(
                        from, GuidanceMath.scale(GuidanceMath.subtract(to, from), t)
                );
                best = new Hit(vessel.id(), point, t);
            }
        }
        return best;
    }

    /** Entry parameter t in [0,1] of the segment against the AABB, or -1 when it misses. */
    private static double segmentAabbEntry(Vec3d from, Vec3d to, Vec3d min, Vec3d max) {
        double[] origin = {from.x(), from.y(), from.z()};
        double[] dir = {to.x() - from.x(), to.y() - from.y(), to.z() - from.z()};
        double[] lo = {min.x(), min.y(), min.z()};
        double[] hi = {max.x(), max.y(), max.z()};
        double tmin = 0.0;
        double tmax = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(dir[axis]) < 1.0e-12) {
                if (origin[axis] < lo[axis] || origin[axis] > hi[axis]) {
                    return -1.0;
                }
                continue;
            }
            double t1 = (lo[axis] - origin[axis]) / dir[axis];
            double t2 = (hi[axis] - origin[axis]) / dir[axis];
            if (t1 > t2) {
                double swap = t1;
                t1 = t2;
                t2 = swap;
            }
            tmin = Math.max(tmin, t1);
            tmax = Math.min(tmax, t2);
            if (tmin > tmax) {
                return -1.0;
            }
        }
        return tmin;
    }
}
