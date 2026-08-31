package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.math.Vec3d;

/**
 * n×n CPU infrared seeker head packaged as one reusable module. The frame engine
 * ({@link IrSeekerFrameQueryEngine}) is already resolution-agnostic; this module owns
 * the n×n screen setup — resolution clamping, full-sampling ray budget and sensor
 * profile — so callers (web preview, guidance loops, tests) never hard-code 16×16.
 *
 * <p>Thermal signal placement is authored per face texel (UV + inward depth inside the
 * bounding box), so a hot surface that is recessed or smaller than the bounding box
 * projects at its true position at any resolution n: far faces emit one conservative
 * aggregate moment, near faces subdivide into screen-sized blocks, and bounding-box
 * texels without any mapped surface stay transparent instead of painting black.</p>
 */
public final class InfraredSeeker {
    public static final int MIN_RESOLUTION = 4;
    public static final int MAX_RESOLUTION = 1024;
    public static final int DEFAULT_RESOLUTION = 16;
    /** Hard ceiling of geometry rays one frame may trace: one per 1024×1024 pixel. */
    public static final int MAX_OCCLUSION_RAYS = MAX_RESOLUTION * MAX_RESOLUTION;

    private final String seekerId;
    private final int resolution;
    private final IrSensorProfile sensorProfile;

    public InfraredSeeker(String seekerId, int resolution, IrSensorProfile sensorProfile) {
        if (seekerId == null || seekerId.isBlank()) {
            throw new IllegalArgumentException("seekerId must not be blank");
        }
        this.seekerId = seekerId;
        this.resolution = clampResolution(resolution);
        this.sensorProfile = sensorProfile == null
                ? IrSensorProfile.gameplayBalancedLwir()
                : sensorProfile;
    }

    public static int clampResolution(int resolution) {
        return Math.max(MIN_RESOLUTION, Math.min(MAX_RESOLUTION, resolution));
    }

    /** One geometry ray per pixel so every n×n texel is sampled up to 1024×1024. */
    public static int fullSamplingRayBudget(int resolution) {
        int n = clampResolution(resolution);
        return Math.min(MAX_OCCLUSION_RAYS, n * n);
    }

    public String seekerId() {
        return seekerId;
    }

    public int resolution() {
        return resolution;
    }

    public IrSensorProfile sensorProfile() {
        return sensorProfile;
    }

    /** Builds the n×n frame query for one gaze direction with full per-pixel sampling. */
    public IrSeekerFrameQuery query(
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            int maxTargets,
            int maxSamplesPerTarget,
            String sourceEntityId,
            double opaqueThreshold,
            long noiseEpoch
    ) {
        return new IrSeekerFrameQuery(
                seekerId,
                origin,
                forward,
                up,
                halfAngleRadians,
                maxRange,
                resolution,
                resolution,
                maxTargets,
                maxSamplesPerTarget,
                fullSamplingRayBudget(resolution),
                sourceEntityId,
                opaqueThreshold,
                sensorProfile,
                noiseEpoch
        );
    }
}
