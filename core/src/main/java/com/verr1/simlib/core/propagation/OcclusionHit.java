package com.verr1.simlib.core.propagation;

public record OcclusionHit(
        OccluderType occluderType,
        String occluderId,
        double hitDistance,
        double firstUnknownDistance
) {
    public OcclusionHit(OccluderType type, String id, double distance) {
        this(type, id, distance, Double.POSITIVE_INFINITY);
    }

    public boolean terrainComplete() {
        return !Double.isFinite(firstUnknownDistance) || firstUnknownDistance > hitDistance;
    }

    public static final OcclusionHit NONE = new OcclusionHit(OccluderType.NONE, null, Double.POSITIVE_INFINITY);

    public boolean blocked() {
        return occluderType != OccluderType.NONE;
    }
}
