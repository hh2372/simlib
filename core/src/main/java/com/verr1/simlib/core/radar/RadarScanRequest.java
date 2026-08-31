package com.verr1.simlib.core.radar;

import java.util.Objects;

public record RadarScanRequest(
        RadarQuery query,
        long timestampNanos,
        long scanIntervalNanos,
        double integrationAlpha
) {
    public RadarScanRequest {
        Objects.requireNonNull(query, "query");
        timestampNanos = Math.max(0L, timestampNanos);
        scanIntervalNanos = Math.max(1L, scanIntervalNanos);
        if (!Double.isFinite(integrationAlpha)) {
            integrationAlpha = 1.0;
        }
        integrationAlpha = Math.max(0.0, Math.min(1.0, integrationAlpha));
    }

    public RadarScanRequest(RadarQuery query, long timestampNanos, double scanHz) {
        this(
                query,
                timestampNanos,
                Math.max(1L, (long) (1_000_000_000.0 / Math.max(1.0e-6, scanHz))),
                0.5
        );
    }
}
