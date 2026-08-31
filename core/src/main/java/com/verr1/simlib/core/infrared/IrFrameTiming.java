package com.verr1.simlib.core.infrared;

/** Acquisition/output timing and the prediction horizon applied to an IR image. */
public record IrFrameTiming(
        long captureNanos,
        long completedNanos,
        long fullChainLatencyNanos,
        long compensatedLatencyNanos
) {
    private static final IrFrameTiming EMPTY = new IrFrameTiming(0L, 0L, 0L, 0L);

    public IrFrameTiming {
        captureNanos = Math.max(0L, captureNanos);
        completedNanos = Math.max(captureNanos, completedNanos);
        fullChainLatencyNanos = Math.max(0L, fullChainLatencyNanos);
        compensatedLatencyNanos = Math.max(0L, compensatedLatencyNanos);
    }

    public static IrFrameTiming empty() {
        return EMPTY;
    }

    public long residualLatencyNanos() {
        return fullChainLatencyNanos - compensatedLatencyNanos;
    }
}
