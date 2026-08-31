package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record OcclusionRayInput(
        String rayId,
        Vec3d origin,
        Vec3d target,
        String sourceEntityId,
        String targetEntityId
) {
    public OcclusionRayInput {
        Objects.requireNonNull(rayId, "rayId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(target, "target");
    }
}
