package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * Seeker search query. Besides geometry and budget it can now carry detector physics
 * (2026-08-21): {@link #noiseFloorSignal()} is the receiver noise floor in the same units as
 * the target thermal signal, and {@link #minimumSnr()} is the detection SNR gate. When the
 * noise floor is positive the candidate stage drops contacts whose raw thermal signal is below
 * {@code noiseFloorSignal * minimumSnr} before they consume the candidate/refinement budgets,
 * so warm noise-level blobs can no longer crowd real targets out of the maxCandidates slots.
 * The default (noise floor 0) keeps the legacy unfiltered behaviour byte-for-byte.
 */
public record SeekerQuery(
        String seekerId,
        Vec3d origin,
        Vec3d forward,
        Vec3d up,
        double halfAngleRadians,
        double maxRange,
        SeekerMode mode,
        SeekerBudget budget,
        String lockedTargetId,
        String sourceEntityId,
        double opaqueThreshold,
        double noiseFloorSignal,
        double minimumSnr
) {
    public SeekerQuery {
        Objects.requireNonNull(seekerId, "seekerId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
        if (!Double.isFinite(halfAngleRadians) || halfAngleRadians <= 0.0 || halfAngleRadians >= Math.PI * 0.5) {
            throw new IllegalArgumentException("halfAngleRadians must be finite and in (0, PI/2)");
        }
        if (!Double.isFinite(maxRange) || maxRange <= 0.0) {
            throw new IllegalArgumentException("maxRange must be positive");
        }
        mode = mode == null ? SeekerMode.SEARCH : mode;
        if (!Double.isFinite(opaqueThreshold) || opaqueThreshold < 0.0) {
            opaqueThreshold = OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD;
        }
        if (!Double.isFinite(noiseFloorSignal) || noiseFloorSignal < 0.0) {
            noiseFloorSignal = 0.0;
        }
        if (!Double.isFinite(minimumSnr) || minimumSnr < 0.0) {
            minimumSnr = 0.0;
        }
    }

    public SeekerQuery(
            String seekerId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            SeekerMode mode,
            SeekerBudget budget,
            String lockedTargetId,
            String sourceEntityId,
            double opaqueThreshold
    ) {
        this(
                seekerId,
                origin,
                forward,
                up,
                halfAngleRadians,
                maxRange,
                mode,
                budget,
                lockedTargetId,
                sourceEntityId,
                opaqueThreshold,
                0.0,
                0.0
        );
    }

    public SeekerQuery(
            String seekerId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            SeekerMode mode,
            SeekerBudget budget,
            String lockedTargetId
    ) {
        this(
                seekerId,
                origin,
                forward,
                up,
                halfAngleRadians,
                maxRange,
                mode,
                budget,
                lockedTargetId,
                null,
                OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD,
                0.0,
                0.0
        );
    }

    public SeekerBudget effectiveBudget() {
        return budget == null ? SeekerBudget.defaults(mode) : budget;
    }

    /** True when the SNR gate is active (positive noise floor configured). */
    public boolean snrGateEnabled() {
        return noiseFloorSignal > 0.0;
    }

    /** Minimum raw thermal signal a candidate must carry to pass the SNR gate. */
    public double snrDetectionThreshold() {
        return noiseFloorSignal * minimumSnr;
    }
}
