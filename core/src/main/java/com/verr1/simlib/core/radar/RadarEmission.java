package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * One radar emission an RWR receiver can observe. {@code lockIllumination} is set by the
 * emitting controller when the beam is locked onto a target, so a receiver can tell a routine
 * search sweep apart from actually being tracked.
 *
 * <p>{@code beamHalfAngleRadians} is the illuminated cone around {@code forward}. A marked
 * receiver block only enters the RWR chain when it falls inside that cone, which is what makes a
 * sweep "hit" an antenna rather than warning everything in range. {@code emitterFaction} lets the
 * receiver apply IFF before raising an alert.</p>
 */
public record RadarEmission(
        String radarId,
        Vec3d origin,
        Vec3d forward,
        double transmitPower,
        double wavelength,
        RadarOperatingMode operatingMode,
        boolean lockIllumination,
        double beamHalfAngleRadians,
        TargetFaction emitterFaction,
        String sourceEntityId,
        long timestampNanos
) {
    /** Fallback cone for emitters that do not report a beam width. */
    public static final double DEFAULT_BEAM_HALF_ANGLE_RADIANS = Math.toRadians(10.0);

    public RadarEmission(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            double transmitPower,
            double wavelength,
            RadarOperatingMode operatingMode,
            long timestampNanos
    ) {
        this(
                radarId, origin, forward, transmitPower, wavelength,
                operatingMode, false, timestampNanos
        );
    }

    public RadarEmission(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            double transmitPower,
            double wavelength,
            RadarOperatingMode operatingMode,
            boolean lockIllumination,
            long timestampNanos
    ) {
        this(
                radarId, origin, forward, transmitPower, wavelength,
                operatingMode, lockIllumination,
                DEFAULT_BEAM_HALF_ANGLE_RADIANS, TargetFaction.UNKNOWN, null,
                timestampNanos
        );
    }

    public RadarEmission {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(origin, "origin");
        forward = forward == null ? new Vec3d(0.0, 0.0, 1.0) : forward;
        transmitPower = Double.isFinite(transmitPower)
                ? Math.max(0.0, transmitPower) : 0.0;
        wavelength = Double.isFinite(wavelength)
                ? Math.max(1.0e-9, wavelength) : 0.03;
        operatingMode = operatingMode == null ? RadarOperatingMode.SRC : operatingMode;
        beamHalfAngleRadians = Double.isFinite(beamHalfAngleRadians)
                && beamHalfAngleRadians > 0.0
                ? Math.min(Math.PI, beamHalfAngleRadians)
                : DEFAULT_BEAM_HALF_ANGLE_RADIANS;
        emitterFaction = emitterFaction == null ? TargetFaction.UNKNOWN : emitterFaction;
        sourceEntityId = sourceEntityId == null || sourceEntityId.isBlank()
                ? null : sourceEntityId;
        timestampNanos = Math.max(0L, timestampNanos);
    }
}
