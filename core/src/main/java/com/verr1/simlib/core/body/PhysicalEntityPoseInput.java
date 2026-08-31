package com.verr1.simlib.core.body;

import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * Pose update for one physical entity. {@code timestampNanos} optionally carries the
 * platform-side sampling instant — the moment the pose was read inside the tick, in the
 * same {@link System#nanoTime()} wall-clock domain the world's sensor capture uses. When
 * null the world anchors the pose at queue-arrival time (legacy behaviour), which can lag
 * the true sampling instant by the update-queue delay.
 */
public record PhysicalEntityPoseInput(
        String entityId,
        Vec3d position,
        Matrix3d rotationMatrix,
        Vec3d linearVelocity,
        Vec3d angularVelocity,
        Long timestampNanos
) {
    public PhysicalEntityPoseInput(String entityId, Vec3d position, Matrix3d rotationMatrix) {
        this(entityId, position, rotationMatrix, Vec3d.ZERO, Vec3d.ZERO, null);
    }

    public PhysicalEntityPoseInput(
            String entityId,
            Vec3d position,
            Matrix3d rotationMatrix,
            Vec3d linearVelocity,
            Vec3d angularVelocity
    ) {
        this(entityId, position, rotationMatrix, linearVelocity, angularVelocity, null);
    }

    public PhysicalEntityPoseInput {
        Objects.requireNonNull(entityId, "entityId");
        if (entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(rotationMatrix, "rotationMatrix");
        Objects.requireNonNull(linearVelocity, "linearVelocity");
        Objects.requireNonNull(angularVelocity, "angularVelocity");
    }
}
