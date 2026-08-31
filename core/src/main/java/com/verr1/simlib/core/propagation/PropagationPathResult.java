package com.verr1.simlib.core.propagation;

import java.util.List;
import java.util.Objects;

/** Bounded material-aware path; intended for selected signal paths, not bulk visibility rays. */
public record PropagationPathResult(
        String rayId,
        List<PropagationSurfaceHit> surfaceHits,
        double totalTransmission,
        boolean blocked,
        boolean layerLimitReached
) {
    public PropagationPathResult {
        Objects.requireNonNull(rayId, "rayId");
        surfaceHits = List.copyOf(Objects.requireNonNull(surfaceHits, "surfaceHits"));
        totalTransmission = Double.isFinite(totalTransmission)
                ? Math.max(0.0, Math.min(1.0, totalTransmission))
                : 0.0;
    }
}
