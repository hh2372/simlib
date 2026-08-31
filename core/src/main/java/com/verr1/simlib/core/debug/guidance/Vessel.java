package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.world.LodWorld;

import java.util.List;
import java.util.Objects;

/**
 * Runtime state of one vessel, imported through the same chain as the VS ship adapter:
 * the block blueprint becomes a {@code PhysicalEntitySurfacePatchInput} (exposed faces
 * carry materials and temperatures), motion is a cheap per-tick
 * {@code updatePhysicalEntityPose}. Radar scattering and IR radiance both emerge from the
 * real face geometry; no uniform-box RCS or omni point source is installed.
 */
public final class Vessel {
    private static final double WAYPOINT_EPSILON_METERS = 1.0e-2;
    private static final int SURFACE_RESOLUTION = 16;

    private final VesselConfig config;
    private final VesselBlueprint.Model blueprint;
    private Vec3d position;
    private Vec3d velocity = Vec3d.ZERO;
    private Matrix3d rotation = Matrix3d.IDENTITY;
    private int waypointIndex;
    private boolean pingPongReversed;
    private CarrierMotion manualMotion;

    public Vessel(VesselConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.blueprint = VesselBlueprint.forArchetype(config.archetype());
        this.position = config.start();
        this.waypointIndex = config.waypoints().size() > 1 ? 1 : 0;
    }

    public String id() {
        return config.id();
    }

    public VesselConfig config() {
        return config;
    }

    public VesselBlueprint.Model blueprint() {
        return blueprint;
    }

    public Vec3d position() {
        return position;
    }

    public Vec3d velocity() {
        return velocity;
    }

    /** First registration: surface patch + pose + neutral IFF attributes. */
    public void register(LodWorld world) {
        world.removePhysicalEntity(config.id());
        world.applyPhysicalEntitySurfacePatch(
                new PhysicalEntitySurfacePatchInput(
                        config.id(), blueprint.bounds(), blueprint.exposedFaces(),
                        List.of(), SURFACE_RESOLUTION
                ),
                new PhysicalEntityPoseInput(
                        config.id(), position, Matrix3d.IDENTITY, velocity, Vec3d.ZERO
                )
        );
        world.putRadarTargetAttributes(
                config.id(),
                new RadarTargetAttributes(
                        config.faction(),
                        config.archetype().radarTargetType(),
                        config.archetype().threatLevel(),
                        config.archetype() + ":" + config.id()
                )
        );
    }

    /**
     * Switches the vessel to manual carrier mode: motion comes from the given
     * {@link CarrierMotion} (three-axis velocity + attitude + yaw rate) instead of the
     * waypoint path. {@code null} restores waypoint driving.
     */
    public void setManualMotion(CarrierMotion motion) {
        this.manualMotion = motion;
        if (motion != null) {
            this.velocity = motion.velocity();
            this.rotation = motion.attitude();
        }
    }

    public CarrierMotion manualMotion() {
        return manualMotion;
    }

    /** Advances along the waypoint path by dt seconds and refreshes the pose. */
    public void tick(LodWorld world, double dtSeconds) {
        if (manualMotion != null) {
            manualMotion = manualMotion.integrate(dtSeconds);
            position = GuidanceMath.add(
                    position, GuidanceMath.scale(manualMotion.velocity(), dtSeconds));
            velocity = manualMotion.velocity();
            rotation = manualMotion.attitude();
            world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                    config.id(), position, rotation, velocity, Vec3d.ZERO
            ));
            return;
        }
        List<Vec3d> waypoints = config.waypoints();
        if (waypoints.size() > 1) {
            double remaining = config.speedMps() * dtSeconds;
            while (remaining > 0.0) {
                Vec3d target = waypoints.get(waypointIndex);
                Vec3d offset = GuidanceMath.subtract(target, position);
                double distance = GuidanceMath.length(offset);
                if (distance <= WAYPOINT_EPSILON_METERS) {
                    advanceWaypoint(waypoints.size());
                    continue;
                }
                Vec3d direction = GuidanceMath.scale(offset, 1.0 / distance);
                double step = Math.min(remaining, distance);
                position = GuidanceMath.add(position, GuidanceMath.scale(direction, step));
                velocity = GuidanceMath.scale(direction, config.speedMps());
                remaining -= step;
                if (step >= distance - WAYPOINT_EPSILON_METERS) {
                    advanceWaypoint(waypoints.size());
                }
            }
        } else {
            velocity = Vec3d.ZERO;
        }
        rotation = headingRotation(velocity);
        world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                config.id(), position, rotation, velocity, Vec3d.ZERO
        ));
    }

    /** Yaw around Y so the ship/aircraft/tank faces its direction of travel. */
    private static Matrix3d headingRotation(Vec3d velocity) {
        double dx = velocity.x();
        double dz = velocity.z();
        if (Math.abs(dx) < 1.0e-9 && Math.abs(dz) < 1.0e-9) {
            return Matrix3d.IDENTITY;
        }
        double yaw = Math.atan2(dx, dz);
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        return Matrix3d.fromRowMajor(new double[]{
                cos, 0.0, sin,
                0.0, 1.0, 0.0,
                -sin, 0.0, cos
        });
    }

    private void advanceWaypoint(int count) {
        if (count < 3) {
            // Two waypoints (or fewer) ping-pong instead of looping through a closing leg.
            pingPongReversed = !pingPongReversed;
            waypointIndex = pingPongReversed ? 0 : count - 1;
            return;
        }
        waypointIndex = (waypointIndex + 1) % count;
    }

    /** World-space AABB for collision detection, following the vessel's heading rotation. */
    public VesselSnapshot snapshot() {
        Vec3d min = blueprint.bounds().min();
        Vec3d max = blueprint.bounds().max();
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (double cx : new double[]{min.x(), max.x()}) {
            for (double cy : new double[]{min.y(), max.y()}) {
                for (double cz : new double[]{min.z(), max.z()}) {
                    Vec3d corner = rotation.transform(new Vec3d(cx, cy, cz));
                    minX = Math.min(minX, corner.x());
                    minY = Math.min(minY, corner.y());
                    minZ = Math.min(minZ, corner.z());
                    maxX = Math.max(maxX, corner.x());
                    maxY = Math.max(maxY, corner.y());
                    maxZ = Math.max(maxZ, corner.z());
                }
            }
        }
        return new VesselSnapshot(
                config.id(),
                GuidanceMath.add(position, new Vec3d(minX, minY, minZ)),
                GuidanceMath.add(position, new Vec3d(maxX, maxY, maxZ))
        );
    }
}
