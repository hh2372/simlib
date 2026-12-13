package com.verr1.simlib.core.propagation;

import java.util.Objects;

public record OcclusionRayResult(
        String rayId,
        boolean blocked,
        OccluderType occluderType,
        String occluderId,
        double hitDistance,
        boolean terrainComplete
) {
    public OcclusionRayResult(String rayId, boolean blocked, OccluderType occluderType, String occluderId, double hitDistance) {
        this(rayId, blocked, occluderType, occluderId, hitDistance, true);
    }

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
