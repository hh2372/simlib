package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/** One vessel's current world-space axis-aligned bounding box, used for hit detection. */
public record VesselSnapshot(String id, Vec3d min, Vec3d max) {
    public VesselSnapshot {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException("min must be component-wise <= max");
        }
    }

    public Vec3d center() {
        return new Vec3d(
                (min.x() + max.x()) * 0.5,
                (min.y() + max.y()) * 0.5,
                (min.z() + max.z()) * 0.5
        );
    }

    /** Distance from a point to the closest point on (or inside) this AABB. */
    public double distanceTo(Vec3d point) {
        double dx = Math.max(min.x() - point.x(), Math.max(0.0, point.x() - max.x()));
        double dy = Math.max(min.y() - point.y(), Math.max(0.0, point.y() - max.y()));
        double dz = Math.max(min.z() - point.z(), Math.max(0.0, point.z() - max.z()));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
