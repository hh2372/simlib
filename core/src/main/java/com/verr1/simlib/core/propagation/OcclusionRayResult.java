package com.verr1.simlib.core.propagation;

import java.util.Objects;

public record OcclusionRayResult(
        String rayId,
        boolean blocked,
        OccluderType occluderType,
        String occluderId,
        double hitDistance
) {
    public OcclusionRayResult {
        Objects.requireNonNull(rayId, "rayId");
        Objects.requireNonNull(occluderType, "occluderType");
        if (!blocked) {
            occluderType = OccluderType.NONE;
            occluderId = null;
            hitDistance = Double.POSITIVE_INFINITY;
        }
    }
}
