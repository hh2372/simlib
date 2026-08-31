package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;

/**
 * Semi-active seeker output: raw reflected-signal measurement only. {@code targetDirection}
 * is the pure line of sight to the target that reflected the illuminator's energy — the
 * missile knows the target position only because an external radar splashed it.
 */
public record SemiActiveRadarSeekerResult(
        String seekerId,
        GameplayRadarMode mode,
        long timestampNanos,
        boolean updated,
        String targetId,
        RadarTrack track,
        Vec3d targetDirection,
        String illuminatorRadarId,
        String status
) {
    public SemiActiveRadarSeekerResult {
        java.util.Objects.requireNonNull(seekerId, "seekerId");
        java.util.Objects.requireNonNull(mode, "mode");
        status = status == null ? "" : status;
    }

    SemiActiveRadarSeekerResult held(long timestamp) {
        return new SemiActiveRadarSeekerResult(
                seekerId, mode, timestamp, false, targetId, track, targetDirection,
                illuminatorRadarId, status
        );
    }

    public List<SearchRadarFrame.PersistentCellView> persistentField() {
        return List.of();
    }
}
