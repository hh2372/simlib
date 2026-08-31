package com.verr1.simlib.core.body;

import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Quaterniond;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record BodyTransformSnapshot(
        Vec3d position,
        Matrix3d rotationMatrix,
        Quaterniond rotation,
        Vec3d linearVelocity,
        Vec3d angularVelocity
) {
    public BodyTransformSnapshot {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(rotationMatrix, "rotationMatrix");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(linearVelocity, "linearVelocity");
        Objects.requireNonNull(angularVelocity, "angularVelocity");
    }

    public static BodyTransformSnapshot identity(Vec3d position) {
        return new BodyTransformSnapshot(position, Matrix3d.IDENTITY, Quaterniond.IDENTITY, Vec3d.ZERO, Vec3d.ZERO);
    }

    public static BodyTransformSnapshot fromRotationMatrix(Vec3d position, Matrix3d rotationMatrix) {
        return fromRotationMatrix(position, rotationMatrix, Vec3d.ZERO, Vec3d.ZERO);
    }

    public static BodyTransformSnapshot fromRotationMatrix(
            Vec3d position,
            Matrix3d rotationMatrix,
            Vec3d linearVelocity,
            Vec3d angularVelocity
    ) {
        Matrix3d normalized = Objects.requireNonNull(rotationMatrix, "rotationMatrix").normalizedOrthonormal();
        return new BodyTransformSnapshot(
                position,
                normalized,
                normalized.toQuaternion(),
                linearVelocity,
                angularVelocity
        );
    }
}
