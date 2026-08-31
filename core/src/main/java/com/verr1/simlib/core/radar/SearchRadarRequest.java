package com.verr1.simlib.core.radar;

import java.util.Objects;

public record SearchRadarRequest(
        RadarPlatformState platform,
        GameplayRadarProfile profile
) {
    public SearchRadarRequest {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.SEARCH) {
            throw new IllegalArgumentException("search radar requires SEARCH profile");
        }
    }
}
