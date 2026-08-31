package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Fire-control radar update request. The controller reports lock state and raw
 * measurements; fire solutions and lead prediction belong to downstream gameplay modules.
 */
public record FireControlRadarRequest(
        RadarPlatformState platform,
        GameplayRadarProfile profile,
        String targetId
) {
    public FireControlRadarRequest {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.FIRE_CONTROL) {
            throw new IllegalArgumentException("fire-control radar requires FIRE_CONTROL profile");
        }
    }
}
