package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Semi-active seeker update request. The missile carries no transmitter; it homes on the
 * energy a fire-control radar's locked illumination splashes onto the designated target.
 */
public record SemiActiveRadarSeekerRequest(
        RadarPlatformState platform,
        GameplayRadarProfile profile,
        String targetId
) {
    public SemiActiveRadarSeekerRequest {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.SEMI_ACTIVE_SEEKER) {
            throw new IllegalArgumentException("semi-active seeker requires SEMI_ACTIVE_SEEKER profile");
        }
    }
}
