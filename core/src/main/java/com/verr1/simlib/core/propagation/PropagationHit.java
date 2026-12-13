package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** First geometric hit on a propagation segment. */
public record PropagationHit(
        String rayId,
        OccluderType occluderType,
        String occluderId,
        double hitDistance,
        Vec3d hitPosition,
        boolean terrainComplete
) {
    public PropagationHit(String rayId, OccluderType occluderType, String occluderId, double hitDistance, Vec3d hitPosition) {
        this(rayId, occluderType, occluderId, hitDistance, hitPosition, true);
    }

    public PropagationHit {
        Objects.requireNonNull(rayId, "rayId");
        Objects.requireNonNull(occluderType, "occluderType");
        if (occluderType == OccluderType.NONE) {
            occluderId = null;
            hitDistance = Double.POSITIVE_INFINITY;
            hitPosition = null;
        }
    }

    public static PropagationHit miss(String rayId) {
        return new PropagationHit(rayId, OccluderType.NONE, null, Double.POSITIVE_INFINITY, null);
    }

    public boolean blocked() {
        return occluderType != OccluderType.NONE;
    }
}
