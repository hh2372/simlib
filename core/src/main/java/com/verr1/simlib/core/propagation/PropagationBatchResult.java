package com.verr1.simlib.core.propagation;

import java.util.List;
import java.util.Objects;

public record PropagationBatchResult(
        List<PropagationHit> hits,
        long worldVersion,
        long terrainVersion,
        long dynamicVersion
) {
    public boolean terrainComplete() { return hits.stream().allMatch(PropagationHit::terrainComplete); }

    public PropagationBatchResult {
        hits = List.copyOf(Objects.requireNonNull(hits, "hits"));
    }
}
