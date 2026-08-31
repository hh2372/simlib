package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Launch permission request for one weapon against one radar target. Core only checks the
 * preconditions it owns (an established fire-control lock and IFF); fire solutions and lead
 * prediction are computed by downstream gameplay modules.
 */
public record RadarLaunchRequest(
        String weaponId,
        String launcherRadarId,
        String targetId,
        RadarTargetState target,
        boolean locked,
        double maximumFlightSeconds
) {
    public RadarLaunchRequest {
        Objects.requireNonNull(weaponId, "weaponId");
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(target, "target");
        maximumFlightSeconds = Double.isFinite(maximumFlightSeconds)
                ? Math.max(1.0, maximumFlightSeconds) : 60.0;
    }
}
