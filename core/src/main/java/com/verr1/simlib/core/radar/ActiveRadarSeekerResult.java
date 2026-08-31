package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;
import java.util.Objects;

/**
 * Active seeker output: raw sensor measurements only. {@code targetDirection} is the pure
 * line of sight from the seeker origin to the target's currently detected position — no
 * prediction, no lead, no guidance law. Downstream modules own any extrapolation.
 */
public record ActiveRadarSeekerResult(
        String seekerId,
        GameplayRadarMode mode,
        long timestampNanos,
        boolean updated,
        String lockedTargetId,
        RadarTrack track,
        Vec3d targetDirection,
        RadarQueryResult queryResult,
        String status,
        List<SearchRadarFrame.PersistentCellView> persistentField,
        RadarTrackHandoff handoff
) {
    public ActiveRadarSeekerResult(
            String seekerId,
            GameplayRadarMode mode,
            long timestampNanos,
            boolean updated,
            String lockedTargetId,
            RadarTrack track,
            Vec3d targetDirection,
            RadarQueryResult queryResult,
            String status
    ) {
        this(
                seekerId, mode, timestampNanos, updated, lockedTargetId, track, targetDirection,
                queryResult, status, List.of(), null
        );
    }

    public ActiveRadarSeekerResult {
        Objects.requireNonNull(seekerId, "seekerId");
        Objects.requireNonNull(mode, "mode");
        status = status == null ? "" : status;
        persistentField = List.copyOf(Objects.requireNonNull(persistentField, "persistentField"));
    }

    ActiveRadarSeekerResult held(long timestamp) {
        return new ActiveRadarSeekerResult(
                seekerId, mode, timestamp, false, lockedTargetId,
                track, targetDirection, queryResult, status, persistentField, handoff
        );
    }
}
