package com.verr1.simlib.core.radar;

import java.util.Objects;

/** Snapshot of one weapon's state-machine and terminal-handoff progress. */
public record RadarWeaponStatus(
        String weaponId,
        RadarWeaponState state,
        String targetId,
        RadarTrackHandoff handoff,
        long launchedNanos,
        long lastUpdateNanos
) {
    public RadarWeaponStatus {
        Objects.requireNonNull(weaponId, "weaponId");
        state = state == null ? RadarWeaponState.IDLE : state;
        launchedNanos = Math.max(0L, launchedNanos);
        lastUpdateNanos = Math.max(0L, lastUpdateNanos);
    }
}
