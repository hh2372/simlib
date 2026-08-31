package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;

/**
 * Passive anti-radiation seeker output: raw bearing to the emitter's origin, no transmit
 * power, no target entity — the missile homes onto the radar itself.
 */
public record PassiveRadarSeekerResult(
        String seekerId,
        GameplayRadarMode mode,
        long timestampNanos,
        boolean updated,
        String emitterId,
        RadarTrack track,
        Vec3d targetDirection,
        String status
) {
    public PassiveRadarSeekerResult {
        java.util.Objects.requireNonNull(seekerId, "seekerId");
        java.util.Objects.requireNonNull(mode, "mode");
        status = status == null ? "" : status;
    }

    PassiveRadarSeekerResult held(long timestamp) {
        return new PassiveRadarSeekerResult(
                seekerId, mode, timestamp, false, emitterId, track, targetDirection, status
        );
    }

    public List<SearchRadarFrame.PersistentCellView> persistentField() {
        return List.of();
    }
}
