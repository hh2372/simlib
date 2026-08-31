package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;
import java.util.Objects;

/**
 * Fire-control radar output: lock state and raw measurements only. {@code targetDirection}
 * is the pure line of sight to the currently detected target position; no fire solution,
 * prediction or lead is computed in core.
 */
public record FireControlRadarResult(
        String radarId,
        GameplayRadarMode mode,
        long timestampNanos,
        boolean updated,
        String targetId,
        RadarTrack track,
        Vec3d targetDirection,
        RadarQueryResult queryResult,
        String status,
        List<SearchRadarFrame.PersistentCellView> persistentField,
        RadarTrackHandoff handoff
) {
    public FireControlRadarResult(
            String radarId,
            GameplayRadarMode mode,
            long timestampNanos,
            boolean updated,
            String targetId,
            RadarTrack track,
            Vec3d targetDirection,
            RadarQueryResult queryResult,
            String status
    ) {
        this(
                radarId, mode, timestampNanos, updated, targetId, track, targetDirection,
                queryResult, status, List.of(), null
        );
    }

    public FireControlRadarResult {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(mode, "mode");
        status = status == null ? "" : status;
        persistentField = List.copyOf(Objects.requireNonNull(persistentField, "persistentField"));
    }

    FireControlRadarResult held(long timestamp) {
        return new FireControlRadarResult(
                radarId, mode, timestamp, false, targetId, track, targetDirection, queryResult,
                status, persistentField, handoff
        );
    }
}
