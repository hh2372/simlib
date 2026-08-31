package com.verr1.simlib.core.sensor;

/** Monotonic timestamps for one complete radar/IR sensor frame. */
public record SensorFrameTiming(
        long captureNanos,
        long indexReadyNanos,
        long radarCompletedNanos,
        long irCompletedNanos,
        long outputNanos
) {
    public SensorFrameTiming {
        captureNanos = Math.max(0L, captureNanos);
        indexReadyNanos = Math.max(captureNanos, indexReadyNanos);
        radarCompletedNanos = Math.max(indexReadyNanos, radarCompletedNanos);
        irCompletedNanos = Math.max(radarCompletedNanos, irCompletedNanos);
        outputNanos = Math.max(irCompletedNanos, outputNanos);
    }

    public long indexBuildNanos() {
        return indexReadyNanos - captureNanos;
    }

    public long radarNanos() {
        return radarCompletedNanos - indexReadyNanos;
    }

    public long infraredNanos() {
        return irCompletedNanos - radarCompletedNanos;
    }

    public long fullChainNanos() {
        return outputNanos - captureNanos;
    }
}
