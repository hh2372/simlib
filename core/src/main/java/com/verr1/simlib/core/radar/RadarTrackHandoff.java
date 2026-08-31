package com.verr1.simlib.core.radar;

import java.util.Objects;

/** One target handoff event between radar installations. */
public record RadarTrackHandoff(
        String targetId,
        String sourceRadarId,
        String targetRadarId,
        RadarTrackHandoffStatus status,
        long timestampNanos,
        boolean continuityConfirmed
) {
    public RadarTrackHandoff {
        Objects.requireNonNull(targetId, "targetId");
        status = status == null ? RadarTrackHandoffStatus.REJECTED : status;
        timestampNanos = Math.max(0L, timestampNanos);
    }
}
