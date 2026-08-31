package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** One missile launch configuration against the guidance range. */
public record LaunchConfig(
        Vec3d origin,
        Vec3d initialDirection,
        SeekerKind seekerKind,
        double missileSpeedMps,
        double maxFlightSeconds,
        String preferredTargetId,
        RadarSeekerConfig radarConfig,
        IrSeekerConfig irConfig,
        String runLabel,
        String excludedEntityId
) {
    public LaunchConfig {
        Objects.requireNonNull(origin, "origin");
        initialDirection = initialDirection == null
                ? new Vec3d(0.0, 0.0, 1.0) : initialDirection;
        seekerKind = seekerKind == null ? SeekerKind.RADAR : seekerKind;
        missileSpeedMps = Double.isFinite(missileSpeedMps) && missileSpeedMps > 0.0
                ? missileSpeedMps : 300.0;
        maxFlightSeconds = Double.isFinite(maxFlightSeconds) && maxFlightSeconds > 0.0
                ? maxFlightSeconds : 60.0;
        radarConfig = radarConfig == null ? RadarSeekerConfig.defaults() : radarConfig;
        irConfig = irConfig == null ? IrSeekerConfig.defaults() : irConfig;
    }

    public LaunchConfig(Vec3d origin, Vec3d initialDirection, SeekerKind seekerKind) {
        this(origin, initialDirection, seekerKind, 300.0, 60.0, null, null, null, null, null);
    }

    /** Back-compat constructor without run label. */
    public LaunchConfig(
            Vec3d origin,
            Vec3d initialDirection,
            SeekerKind seekerKind,
            double missileSpeedMps,
            double maxFlightSeconds,
            String preferredTargetId,
            RadarSeekerConfig radarConfig,
            IrSeekerConfig irConfig
    ) {
        this(origin, initialDirection, seekerKind, missileSpeedMps, maxFlightSeconds,
                preferredTargetId, radarConfig, irConfig, null, null);
    }

    /** Back-compat constructor without the excluded-entity id. */
    public LaunchConfig(
            Vec3d origin,
            Vec3d initialDirection,
            SeekerKind seekerKind,
            double missileSpeedMps,
            double maxFlightSeconds,
            String preferredTargetId,
            RadarSeekerConfig radarConfig,
            IrSeekerConfig irConfig,
            String runLabel
    ) {
        this(origin, initialDirection, seekerKind, missileSpeedMps, maxFlightSeconds,
                preferredTargetId, radarConfig, irConfig, runLabel, null);
    }

    /** Launch placed {@code distanceMeters} behind a target along the given direction. */
    public static LaunchConfig fromDistance(
            Vec3d targetPosition,
            Vec3d directionToTarget,
            double distanceMeters,
            SeekerKind seekerKind
    ) {
        Vec3d dir = GuidanceMath.normalize(directionToTarget, new Vec3d(0.0, 0.0, 1.0));
        Vec3d origin = GuidanceMath.subtract(
                targetPosition, GuidanceMath.scale(dir, distanceMeters)
        );
        return new LaunchConfig(origin, dir, seekerKind, 300.0, 120.0, null, null, null, null, null);
    }
}
