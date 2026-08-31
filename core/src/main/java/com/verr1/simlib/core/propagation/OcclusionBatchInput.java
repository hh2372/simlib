package com.verr1.simlib.core.propagation;

import java.util.List;
import java.util.Objects;

public record OcclusionBatchInput(
        List<OcclusionRayInput> rays,
        double opaqueThreshold
) {
    public static final double DEFAULT_OPAQUE_THRESHOLD = 0.5;

    public OcclusionBatchInput {
        rays = List.copyOf(Objects.requireNonNull(rays, "rays"));
        if (!Double.isFinite(opaqueThreshold) || opaqueThreshold < 0.0) {
            opaqueThreshold = DEFAULT_OPAQUE_THRESHOLD;
        }
    }
}
