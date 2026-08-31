package com.verr1.simlib.core.debug.guidance;

/**
 * Real per-frame timing for one missile flight: total step, seeker query and terrain
 * collision tracing, measured around the actual work inside {@link SimMissileFlight}.
 * Aggregated into mean/max statistics for the automation report and per-run exports.
 */
public final class FlightPerformance {
    private int frames;
    private double stepMsSum;
    private double stepMsMax;
    private double seekerMsSum;
    private double seekerMsMax;
    private double collisionMsSum;
    private double collisionMsMax;

    public void recordFrame(double stepMs, double seekerMs, double collisionMs) {
        frames++;
        stepMsSum += stepMs;
        stepMsMax = Math.max(stepMsMax, stepMs);
        seekerMsSum += seekerMs;
        seekerMsMax = Math.max(seekerMsMax, seekerMs);
        collisionMsSum += collisionMs;
        collisionMsMax = Math.max(collisionMsMax, collisionMs);
    }

    public Summary summary() {
        int n = Math.max(1, frames);
        return new Summary(
                frames,
                stepMsSum / n, stepMsMax,
                seekerMsSum / n, seekerMsMax,
                collisionMsSum / n, collisionMsMax,
                stepMsSum
        );
    }

    public record Summary(
            int frames,
            double stepMsMean, double stepMsMax,
            double seekerMsMean, double seekerMsMax,
            double collisionMsMean, double collisionMsMax,
            double totalStepMs
    ) {
        /** Merges another flight's raw sums-free summary by weighted means and max. */
        public Summary merge(Summary other) {
            int n = frames + other.frames;
            if (n == 0) {
                return this;
            }
            return new Summary(
                    n,
                    (stepMsMean * frames + other.stepMsMean * other.frames) / n,
                    Math.max(stepMsMax, other.stepMsMax),
                    (seekerMsMean * frames + other.seekerMsMean * other.frames) / n,
                    Math.max(seekerMsMax, other.seekerMsMax),
                    (collisionMsMean * frames + other.collisionMsMean * other.frames) / n,
                    Math.max(collisionMsMax, other.collisionMsMax),
                    totalStepMs + other.totalStepMs
            );
        }
    }
}
