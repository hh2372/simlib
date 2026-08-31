package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.PassiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.PassiveRadarSeekerResult;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarTrack;

import java.util.Objects;

/**
 * Passive anti-radiation seeker adapter: homes directly onto hostile emitter origins.
 * Applies deterministic measurement-angle noise to the raw bearing.
 */
public final class LodPassiveRadarSeeker implements RadarSeekerPort {
    @FunctionalInterface
    public interface WorldAccess {
        PassiveRadarSeekerResult updateSeeker(PassiveRadarSeekerRequest request);
    }

    private final String seekerId;
    private final RadarSeekerConfig config;
    private final WorldAccess world;
    private String lastTargetId;
    private long lastSeenNanos = Long.MIN_VALUE;

    public LodPassiveRadarSeeker(String seekerId, RadarSeekerConfig config, WorldAccess world) {
        if (seekerId == null || seekerId.isBlank()) {
            throw new IllegalArgumentException("seekerId must not be blank");
        }
        this.seekerId = seekerId;
        this.config = Objects.requireNonNull(config, "config");
        this.world = Objects.requireNonNull(world, "world");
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
        PassiveRadarSeekerResult result = world.updateSeeker(
                new PassiveRadarSeekerRequest(platform, config.profile(), seekerId));
        RadarTrack track = result.track();
        if (result.emitterId() != null && result.targetDirection() != null
                && result.mode() == com.verr1.simlib.core.radar.GameplayRadarMode.SEEKER_TRACK) {
            double snr = track == null ? 0.0 : track.snr();
            double strength = GuidanceMath.clamp01(snr / config.snrFullScale());
            if (strength >= config.minSignalStrength()) {
                lastTargetId = result.emitterId();
                lastSeenNanos = nowNanos;
                Vec3d noisy = SeekerAngleNoise.apply(
                        result.targetDirection(), seekerId, nowNanos,
                        SeekerAngleNoise.DEFAULT_AMPLITUDE_RADIANS);
                return new RadarSeekerOutput(
                        true, noisy, result.emitterId(), strength,
                        track == null ? 0.0 : track.measuredRange(),
                        track == null ? 0.0 : track.radialVelocity(),
                        track == null ? 0.0 : track.signedAzimuthRadians(),
                        track == null ? 0.0 : track.signedElevationRadians(),
                        false, "TRACKING"
                );
            }
        }
        boolean coasting = track != null && track.coasting();
        String remembered = remember(nowNanos);
        String status = coasting ? "COASTING" : "SEARCH";
        return RadarSeekerOutput.none(coasting, remembered, status);
    }

    private String remember(long nowNanos) {
        if (!config.memoryOnLost() || lastTargetId == null) {
            return null;
        }
        return nowNanos - lastSeenNanos <= config.memoryNanos() ? lastTargetId : null;
    }
}
