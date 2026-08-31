package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.sensor.SensorLatencyTracker;

import java.util.Objects;
import java.util.Optional;

/**
 * Aligns radar track output with the real display/game delivery time. The tracker learns the
 * end-to-end latency from each recorded delivery; prediction simply extrapolates the shared
 * world-coordinate memory to the delivery timestamp, matching the IR latency chain.
 */
public record RadarLatencyCompensation(
        SensorLatencyTracker latencyTracker,
        RadarTargetMemory targetMemory
) {
    public RadarLatencyCompensation {
        Objects.requireNonNull(latencyTracker, "latencyTracker");
        Objects.requireNonNull(targetMemory, "targetMemory");
    }

    public Optional<RadarTargetState> predictAtDelivery(
            String radarId,
            String targetId,
            long deliveredNanos
    ) {
        if (radarId == null || targetId == null || deliveredNanos <= 0L) {
            return Optional.empty();
        }
        long latency = Math.max(1L, latencyTracker.predicted(radarId));
        long maxAge = Math.max(2L * latency, 100_000_000L);
        return targetMemory.predict(targetId, deliveredNanos, maxAge);
    }
}
