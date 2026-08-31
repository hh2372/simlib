package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * One mid-course or terminal data-link update for an in-flight weapon. Core only advances
 * the state machine and the terminal handoff; guidance quantities are computed by
 * downstream gameplay modules.
 */
public record RadarWeaponGuidanceUpdate(
        String weaponId,
        RadarPlatformState platform,
        RadarTargetState target,
        boolean terminalHandoffRequested,
        long timestampNanos
) {
    public RadarWeaponGuidanceUpdate {
        Objects.requireNonNull(weaponId, "weaponId");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(target, "target");
        timestampNanos = Math.max(0L, timestampNanos);
    }
}
