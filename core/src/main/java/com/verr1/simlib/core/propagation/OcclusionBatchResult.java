package com.verr1.simlib.core.propagation;

import java.util.List;
import java.util.Objects;

public record OcclusionBatchResult(
        List<OcclusionRayResult> results,
        long worldVersion,
        long terrainVersion
) {
    public boolean terrainComplete() { return results.stream().allMatch(OcclusionRayResult::terrainComplete); }

    public OcclusionBatchResult {
        results = List.copyOf(Objects.requireNonNull(results, "results"));
    }
}
