package com.verr1.simlib.core.body;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record BodyBounds(Vec3d min, Vec3d max) {
    public BodyBounds {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
    }

    public static BodyBounds empty() {
        return new BodyBounds(Vec3d.ZERO, Vec3d.ZERO);
    }

    public double sizeX() {
        return max.x() - min.x();
    }

    public double sizeY() {
        return max.y() - min.y();
    }

    public double sizeZ() {
        return max.z() - min.z();
    }

    public Vec3d center() {
        return new Vec3d(
                (min.x() + max.x()) * 0.5,
                (min.y() + max.y()) * 0.5,
                (min.z() + max.z()) * 0.5
        );
    }

    public boolean contains(Vec3d position) {
        return position.x() >= min.x() && position.x() <= max.x()
                && position.y() >= min.y() && position.y() <= max.y()
                && position.z() >= min.z() && position.z() <= max.z();
    }
}
