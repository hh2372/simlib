package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Active seeker update request. The seeker only reports raw measurements (bearing,
 * range, radial velocity, signal strength); prediction and lead computation belong to
 * downstream gameplay modules.
 */
public record ActiveRadarSeekerRequest(
        RadarPlatformState platform,
        GameplayRadarProfile profile,
        String preferredTargetId
) {
    public ActiveRadarSeekerRequest {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.ACTIVE_SEEKER) {
            throw new IllegalArgumentException("active seeker requires ACTIVE_SEEKER profile");
        }
    }
}
