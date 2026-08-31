package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.math.Vec3d;

public record OcclusionSegment(
        Vec3d origin,
        Vec3d target,
        String sourceEntityId,
        String targetEntityId
) {
}
