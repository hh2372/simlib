package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.GameplayRadarRole;

import java.util.Objects;
import java.util.Set;

/**
 * Configurable radar seeker parameters layered over a {@link GameplayRadarProfile}.
 * The profile still owns FOV/range/update pacing; this config owns filtering, lost-target
 * memory reporting and signal normalization.
 */
public record RadarSeekerConfig(
        GameplayRadarProfile profile,
        Set<String> allowedTargetIds,
        boolean memoryOnLost,
        long memoryNanos,
        double minSignalStrength,
        double snrFullScale
) {
    public RadarSeekerConfig {
        Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.ACTIVE_SEEKER
                && profile.role() != GameplayRadarRole.SEMI_ACTIVE_SEEKER
                && profile.role() != GameplayRadarRole.PASSIVE_SEEKER) {
            throw new IllegalArgumentException("radar seeker config requires a seeker-role profile");
        }
        allowedTargetIds = allowedTargetIds == null || allowedTargetIds.isEmpty()
                ? Set.of() : Set.copyOf(allowedTargetIds);
        memoryNanos = Math.max(0L, memoryNanos);
        minSignalStrength = Double.isFinite(minSignalStrength)
                ? Math.max(0.0, Math.min(1.0, minSignalStrength)) : 0.0;
        snrFullScale = Double.isFinite(snrFullScale) && snrFullScale > 0.0
                ? snrFullScale : 12.0;
    }

    /** Default verification config: stock active seeker profile, memory reporting on. */
    public static RadarSeekerConfig defaults() {
        return new RadarSeekerConfig(
                GameplayRadarProfile.activeMissileSeeker(),
                Set.of(), true, 800_000_000L, 0.0, 12.0
        );
    }

    /** Semi-active homing config: homes on fire-control illumination splash. */
    public static RadarSeekerConfig semiActive() {
        return new RadarSeekerConfig(
                GameplayRadarProfile.semiActiveSeeker(),
                Set.of(), true, 800_000_000L, 0.0, 12.0
        );
    }

    /** Anti-radiation config: homes onto emitter origins. */
    public static RadarSeekerConfig passive() {
        return new RadarSeekerConfig(
                GameplayRadarProfile.passiveSeeker(),
                Set.of(), true, 800_000_000L, 0.0, 12.0
        );
    }

    public boolean allows(String targetId) {
        return allowedTargetIds.isEmpty()
                || (targetId != null && allowedTargetIds.contains(targetId));
    }
}
