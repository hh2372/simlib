package com.verr1.simlib.core.radar;

/** Pulse-repetition mode used for range/velocity ambiguity resolution. */
public enum RadarPulseMode {
    HPRF(8_000.0, 200.0),
    MPRF(24_000.0, 60.0),
    LPRF(80_000.0, 15.0);

    private final double maxUnambiguousRangeMeters;
    private final double maxUnambiguousVelocityMetersPerSecond;

    RadarPulseMode(
            double maxUnambiguousRangeMeters,
            double maxUnambiguousVelocityMetersPerSecond
    ) {
        this.maxUnambiguousRangeMeters = maxUnambiguousRangeMeters;
        this.maxUnambiguousVelocityMetersPerSecond =
                maxUnambiguousVelocityMetersPerSecond;
    }

    public double maxUnambiguousRangeMeters() {
        return maxUnambiguousRangeMeters;
    }

    public double maxUnambiguousVelocityMetersPerSecond() {
        return maxUnambiguousVelocityMetersPerSecond;
    }
}
