package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.ActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.ActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.GameplayRadarMode;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarTrack;

import java.util.Objects;

/**
 * Radar seeker adapter over the LOD world's active seeker controller. Maps raw controller
 * output into {@link RadarSeekerOutput}: pure line-of-sight direction, no prediction.
 * World access is injected so tests and scenarios can bind any LodWorld.
 */
public final class LodRadarSeeker implements RadarSeekerPort {
    /** One controller update against the bound world. */
    @FunctionalInterface
    public interface WorldAccess {
        ActiveRadarSeekerResult updateSeeker(ActiveRadarSeekerRequest request);
    }

    private final String seekerId;
    private final RadarSeekerConfig config;
    private final WorldAccess world;
    private String preferredTargetId;
    private String lastTargetId;
    private long lastSeenNanos = Long.MIN_VALUE;

    public LodRadarSeeker(String seekerId, RadarSeekerConfig config, WorldAccess world) {
        if (seekerId == null || seekerId.isBlank()) {
            throw new IllegalArgumentException("seekerId must not be blank");
        }
        this.seekerId = seekerId;
        this.config = Objects.requireNonNull(config, "config");
        this.world = Objects.requireNonNull(world, "world");
    }

    /** Preferred target handed to the controller (first allowed id, when filtering). */
    public void setPreferredTargetId(String preferredTargetId) {
        this.preferredTargetId = preferredTargetId;
    }

    @Override
    public RadarSeekerConfig config() {
        return config;
    }

    @Override
    public String seekerId() {
        return seekerId;
    }

    @Override
    public RadarSeekerOutput update(RadarPlatformState platform, long nowNanos) {
        ActiveRadarSeekerResult result = world.updateSeeker(new ActiveRadarSeekerRequest(
                platform, config.profile(), preferredTargetId
        ));
        String locked = result.lockedTargetId();
        RadarTrack track = result.track();
        if (locked != null && result.targetDirection() != null && config.allows(locked)) {
            double snr = track == null ? 0.0 : track.snr();
            double strength = GuidanceMath.clamp01(snr / config.snrFullScale());
            if (strength >= config.minSignalStrength()) {
                lastTargetId = locked;
                lastSeenNanos = nowNanos;
                // Measurement-angle noise: the seeker's bearing estimate is not the exact
                // truth vector — deterministic per-tick jitter scaled to the beam width.
                Vec3d noisy = SeekerAngleNoise.apply(
                        result.targetDirection(), seekerId, nowNanos,
                        SeekerAngleNoise.DEFAULT_AMPLITUDE_RADIANS);
                return new RadarSeekerOutput(
                        true,
                        noisy,
                        locked,
                        strength,
                        track == null ? 0.0 : track.measuredRange(),
                        track == null ? 0.0 : track.radialVelocity(),
                        track == null ? 0.0 : track.signedAzimuthRadians(),
                        track == null ? 0.0 : track.signedElevationRadians(),
                        false,
                        "TRACKING"
                );
            }
        }
        boolean coasting = track != null && track.coasting();
        String remembered = remember(nowNanos);
        String status = coasting
                ? "COASTING"
                : result.mode() == GameplayRadarMode.SEEKER_SEARCH ? "SEARCH" : "LOST";
        return RadarSeekerOutput.none(coasting, remembered, status);
    }

    private String remember(long nowNanos) {
        if (!config.memoryOnLost() || lastTargetId == null) {
            return null;
        }
        return nowNanos - lastSeenNanos <= config.memoryNanos() ? lastTargetId : null;
    }
}
