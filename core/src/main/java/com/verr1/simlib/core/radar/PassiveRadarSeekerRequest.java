package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Passive (anti-radiation) seeker update request. The seeker homes directly onto hostile
 * emitters — search sweeps, fire-control locks, jammers — from their emissions alone.
 */
public record PassiveRadarSeekerRequest(
        RadarPlatformState platform,
        GameplayRadarProfile profile,
        String ignoreRadarId
) {
    public PassiveRadarSeekerRequest {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.PASSIVE_SEEKER) {
            throw new IllegalArgumentException("passive seeker requires PASSIVE_SEEKER profile");
        }
    }
}
