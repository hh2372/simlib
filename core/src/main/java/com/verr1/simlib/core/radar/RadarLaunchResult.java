package com.verr1.simlib.core.radar;

import java.util.Objects;

/** Result of a launch-permission request. */
public record RadarLaunchResult(
        String weaponId,
        boolean allowed,
        String reason,
        RadarWeaponState state
) {
    public RadarLaunchResult {
        Objects.requireNonNull(weaponId, "weaponId");
        reason = reason == null ? "" : reason;
        state = state == null ? RadarWeaponState.IDLE : state;
    }
}
