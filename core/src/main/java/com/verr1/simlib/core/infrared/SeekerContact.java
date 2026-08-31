package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.sensor.SignalType;
import com.verr1.simlib.core.math.Vec3d;
import java.util.Objects;

/**
 * One resolved seeker contact. Beside the legacy unsigned {@link #angleErrorRadians()} the
 * contact now carries a contact-level line of sight (2026-08-21): {@link #lineOfSight()} is the
 * unit vector from the seeker origin toward the contact center at capture time, and
 * {@link #signedAzimuthRadians()} / {@link #signedElevationRadians()} are the same direction
 * expressed in the seeker attitude basis using the radar-side convention
 * (right = up x forward, azimuth = atan2(side, ahead), elevation = atan2(vertical, horizontal)).
 * Downstream seekers no longer need to re-derive the LOS from snapshots or centroids.
 *
 * <p>Legacy construction paths (no LOS) leave the vector null and the angles NaN; consumers
 * must treat those as "not provided" rather than "boresight".</p>
 */
public record SeekerContact(
        String targetId,
        SignalType signalType,
        double distance,
        double angleErrorRadians,
        float rawThermalSignal,
        float estimatedVisibleThermalSignal,
        float refinedVisibleThermalSignal,
        float receivedThermalSignal,
        double score,
        double confidence,
        int ageTicks,
        int occlusionRaysUsed,
        Vec3d lineOfSight,
        double signedAzimuthRadians,
        double signedElevationRadians
) {
    public SeekerContact {
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(signalType, "signalType");
        distance = Math.max(0.0, distance);
        angleErrorRadians = Math.max(0.0, angleErrorRadians);
        rawThermalSignal = Math.max(0.0f, rawThermalSignal);
        estimatedVisibleThermalSignal = Math.max(0.0f, estimatedVisibleThermalSignal);
        refinedVisibleThermalSignal = Math.max(0.0f, refinedVisibleThermalSignal);
        receivedThermalSignal = Math.max(0.0f, receivedThermalSignal);
        score = Math.max(0.0, score);
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        ageTicks = Math.max(0, ageTicks);
        occlusionRaysUsed = Math.max(0, occlusionRaysUsed);
        signedAzimuthRadians = finiteOrNaN(signedAzimuthRadians);
        signedElevationRadians = finiteOrNaN(signedElevationRadians);
    }

    /** Legacy shape: no line of sight attached (vector null, angles NaN). */
    public SeekerContact(
            String targetId,
            SignalType signalType,
            double distance,
            double angleErrorRadians,
            float rawThermalSignal,
            float estimatedVisibleThermalSignal,
            float refinedVisibleThermalSignal,
            float receivedThermalSignal,
            double score,
            double confidence,
            int ageTicks,
            int occlusionRaysUsed
    ) {
        this(
                targetId,
                signalType,
                distance,
                angleErrorRadians,
                rawThermalSignal,
                estimatedVisibleThermalSignal,
                refinedVisibleThermalSignal,
                receivedThermalSignal,
                score,
                confidence,
                ageTicks,
                occlusionRaysUsed,
                null,
                Double.NaN,
                Double.NaN
        );
    }

    public SeekerContact aged(int ageTicks) {
        double agePenalty = 1.0 / (1.0 + Math.max(0, ageTicks) * 0.08);
        double agedConfidence = confidence * agePenalty;
        return new SeekerContact(
                targetId,
                signalType,
                distance,
                angleErrorRadians,
                rawThermalSignal,
                estimatedVisibleThermalSignal,
                refinedVisibleThermalSignal,
                receivedThermalSignal,
                score * agePenalty,
                agedConfidence,
                ageTicks,
                0,
                lineOfSight,
                signedAzimuthRadians,
                signedElevationRadians
        );
    }

    /** True when this contact carries an explicit line-of-sight vector. */
    public boolean hasLineOfSight() {
        return lineOfSight != null;
    }

    private static double finiteOrNaN(double value) {
        return Double.isFinite(value) ? value : Double.NaN;
    }
}
