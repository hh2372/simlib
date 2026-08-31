package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record IrSeekerFrameQuery(
        String seekerId,
        Vec3d origin,
        Vec3d forward,
        Vec3d up,
        double halfAngleRadians,
        double maxRange,
        int width,
        int height,
        int maxTargets,
        int maxSamplesPerTarget,
        int maxOcclusionRays,
        String sourceEntityId,
        double opaqueThreshold,
        IrSensorProfile sensorProfile,
        long noiseEpoch
) {
    public IrSeekerFrameQuery(
            String seekerId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            int width,
            int height,
            int maxTargets,
            int maxSamplesPerTarget,
            int maxOcclusionRays,
            String sourceEntityId,
            double opaqueThreshold
    ) {
        this(
                seekerId, origin, forward, up, halfAngleRadians, maxRange,
                width, height, maxTargets, maxSamplesPerTarget, maxOcclusionRays,
                sourceEntityId, opaqueThreshold, IrSensorProfile.legacy(), 0L
        );
    }

    public IrSeekerFrameQuery {
        Objects.requireNonNull(seekerId, "seekerId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
        sensorProfile = sensorProfile == null ? IrSensorProfile.gameplayBalancedLwir() : sensorProfile;
        if (!Double.isFinite(halfAngleRadians) || halfAngleRadians <= 0.0 || halfAngleRadians >= Math.PI * 0.5) {
            throw new IllegalArgumentException("halfAngleRadians must be finite and in (0, PI/2)");
        }
        if (!Double.isFinite(maxRange) || maxRange <= 0.0) {
            throw new IllegalArgumentException("maxRange must be positive");
        }
        width = clamp(width, InfraredSeeker.MIN_RESOLUTION, InfraredSeeker.MAX_RESOLUTION);
        height = clamp(height, InfraredSeeker.MIN_RESOLUTION, InfraredSeeker.MAX_RESOLUTION);
        maxTargets = clamp(maxTargets, 1, 1024);
        maxSamplesPerTarget = clamp(maxSamplesPerTarget, 1, 16384);
        maxOcclusionRays = clamp(maxOcclusionRays, 0, InfraredSeeker.MAX_OCCLUSION_RAYS);
        if (!Double.isFinite(opaqueThreshold) || opaqueThreshold < 0.0) {
            opaqueThreshold = OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD;
        }
    }

    public IrSeekerFrameQuery(
            String seekerId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            int width,
            int height
    ) {
        this(
                seekerId,
                origin,
                forward,
                up,
                halfAngleRadians,
                maxRange,
                width,
                height,
                16,
                16,
                256,
                null,
                OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD,
                IrSensorProfile.gameplayBalancedLwir(), 0L
        );
    }

    public IrSeekerFrameQuery withSensorProfile(IrSensorProfile profile, long nextNoiseEpoch) {
        return new IrSeekerFrameQuery(
                seekerId, origin, forward, up, halfAngleRadians, maxRange,
                width, height, maxTargets, maxSamplesPerTarget, maxOcclusionRays,
                sourceEntityId, opaqueThreshold, profile, nextNoiseEpoch
        );
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
