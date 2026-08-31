package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** A finite propagation segment evaluated against one immutable scene snapshot. */
public record PropagationRay(
        String rayId,
        Vec3d origin,
        Vec3d target,
        PropagationFilter filter
) {
    public PropagationRay {
        Objects.requireNonNull(rayId, "rayId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(target, "target");
        filter = filter == null
                ? PropagationFilter.allGeometry(OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD)
                : filter;
    }
}
