package com.verr1.simlib.core.propagation;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Sensor-independent geometry filters applied while tracing a propagation segment. */
public record PropagationFilter(
        Set<String> ignoredEntityIds,
        double terrainOpaqueThreshold,
        boolean testTerrain,
        boolean testDynamicEntities
) {
    public PropagationFilter {
        ignoredEntityIds = Set.copyOf(Objects.requireNonNull(ignoredEntityIds, "ignoredEntityIds"));
        if (!Double.isFinite(terrainOpaqueThreshold) || terrainOpaqueThreshold < 0.0) {
            terrainOpaqueThreshold = OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD;
        }
    }

    public PropagationFilter(Set<String> ignoredEntityIds, double terrainOpaqueThreshold) {
        this(ignoredEntityIds, terrainOpaqueThreshold, true, true);
    }

    public static PropagationFilter ignoring(
            String sourceEntityId,
            String targetEntityId,
            double terrainOpaqueThreshold
    ) {
        LinkedHashSet<String> ignored = new LinkedHashSet<>(2);
        if (sourceEntityId != null) {
            ignored.add(sourceEntityId);
        }
        if (targetEntityId != null) {
            ignored.add(targetEntityId);
        }
        return new PropagationFilter(ignored, terrainOpaqueThreshold);
    }

    public static PropagationFilter allGeometry(double terrainOpaqueThreshold) {
        return new PropagationFilter(Set.of(), terrainOpaqueThreshold);
    }
}
