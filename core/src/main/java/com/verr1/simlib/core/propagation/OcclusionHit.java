package com.verr1.simlib.core.propagation;

public record OcclusionHit(
        OccluderType occluderType,
        String occluderId,
        double hitDistance
) {
    public static final OcclusionHit NONE = new OcclusionHit(OccluderType.NONE, null, Double.POSITIVE_INFINITY);

    public boolean blocked() {
        return occluderType != OccluderType.NONE;
    }
}
