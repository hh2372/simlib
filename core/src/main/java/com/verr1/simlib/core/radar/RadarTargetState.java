package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/** Direct game-entity state used after radar detection/lock gating. */
public record RadarTargetState(
        String targetId,
        Vec3d position,
        Vec3d velocity,
        double boundingRadius,
        double radarCrossSection,
        boolean decoy,
        RadarTargetAttributes attributes
) {
    public RadarTargetState(
            String targetId,
            Vec3d position,
            Vec3d velocity,
            double boundingRadius,
            double radarCrossSection,
            boolean decoy
    ) {
        this(
                targetId, position, velocity, boundingRadius,
                radarCrossSection, decoy, RadarTargetAttributes.UNKNOWN
        );
    }

    public RadarTargetState {
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(position, "position");
        velocity = velocity == null ? Vec3d.ZERO : velocity;
        boundingRadius = finiteNonNegative(boundingRadius);
        radarCrossSection = finiteNonNegative(radarCrossSection);
        attributes = attributes == null ? RadarTargetAttributes.UNKNOWN : attributes;
    }

    public static RadarTargetState from(RadarTargetIndex.Target target) {
        return from(target, RadarTargetAttributes.UNKNOWN);
    }

    public static RadarTargetState from(
            RadarTargetIndex.Target target,
            RadarTargetAttributes attributes
    ) {
        Objects.requireNonNull(target, "target");
        return new RadarTargetState(
                target.entity().entityId(),
                target.center(),
                target.entity().transform().linearVelocity(),
                target.boundingRadius(),
                target.signature().totalCrossSection(),
                target.decoySource() != null,
                attributes == null ? RadarTargetAttributes.UNKNOWN : attributes
        );
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
