package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarTrack;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.SemiActiveRadarSeekerResult;

import java.util.Objects;

/**
 * Semi-active radar seeker adapter: the missile has no transmitter; it homes on the
 * fire-control illuminator's splash. Applies deterministic measurement-angle noise so the
 * output is not the exact truth vector.
 */
public final class LodSarhSeeker implements RadarSeekerPort {
    @FunctionalInterface
    public interface WorldAccess {
        SemiActiveRadarSeekerResult updateSeeker(SemiActiveRadarSeekerRequest request);
    }

    private final String seekerId;
    private final RadarSeekerConfig config;
    private final WorldAccess world;
    private String designatedTargetId;
    private String lastTargetId;
    private long lastSeenNanos = Long.MIN_VALUE;

    public LodSarhSeeker(String seekerId, RadarSeekerConfig config, WorldAccess world) {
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

    /** Designates the target the fire-control illuminator is lighting up. */
    public void setDesignatedTargetId(String targetId) {
        this.designatedTargetId = targetId;
    }

    @Override
    public RadarSeekerOutput update(RadarPlatformState platform, long nowNanos) {
        SemiActiveRadarSeekerResult result = world.updateSeeker(
                new SemiActiveRadarSeekerRequest(
                        platform, config.profile(), designatedTargetId));
        RadarTrack track = result.track();
        if (result.targetId() != null && result.targetDirection() != null
                && result.mode() == com.verr1.simlib.core.radar.GameplayRadarMode.SEEKER_TRACK) {
            double snr = track == null ? 0.0 : track.snr();
            double strength = GuidanceMath.clamp01(snr / config.snrFullScale());
            if (strength >= config.minSignalStrength()) {
                lastTargetId = result.targetId();
                lastSeenNanos = nowNanos;
                Vec3d noisy = SeekerAngleNoise.apply(
                        result.targetDirection(), seekerId, nowNanos,
                        SeekerAngleNoise.DEFAULT_AMPLITUDE_RADIANS);
                return new RadarSeekerOutput(
                        true, noisy, result.targetId(), strength,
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
