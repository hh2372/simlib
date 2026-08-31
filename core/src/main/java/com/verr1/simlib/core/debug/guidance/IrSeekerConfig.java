package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.IrSensorProfile;

import java.util.Objects;

/**
 * Configurable IR seeker parameters over the n×n raw-radiance frame engine.
 *
 * <p>Detection is relative and scene-adaptive. The seeker works on the contrast matrix
 * {@code radiance - background} (detector noise cancels out) and uses the
 * {@link AdaptiveIrBaseline} state machine for its dynamic floor: a lower-quantile /
 * MAD statistical floor, a local background-temperature floor, temporal adaptation and
 * lock hysteresis. {@code minSignalRadiance} is only the absolute sensitivity floor.</p>
 */
public record IrSeekerConfig(
        int resolution,
        double fovHalfAngleRadians,
        double maxRangeMeters,
        double minSignalRadiance,
        IrSensorProfile sensorProfile,
        int maxTargets,
        int maxSamplesPerTarget,
        double relativeMargin,
        AdaptiveIrBaseline adaptiveBaseline
) {
    /** Compatibility constructor: keeps the previous eight-argument call sites working. */
    public IrSeekerConfig(
            int resolution,
            double fovHalfAngleRadians,
            double maxRangeMeters,
            double minSignalRadiance,
            IrSensorProfile sensorProfile,
            int maxTargets,
            int maxSamplesPerTarget,
            double relativeMargin
    ) {
        this(
                resolution, fovHalfAngleRadians, maxRangeMeters, minSignalRadiance,
                sensorProfile, maxTargets, maxSamplesPerTarget, relativeMargin,
                AdaptiveIrBaseline.defaults()
        );
    }

    public IrSeekerConfig {
        resolution = InfraredSeeker.clampResolution(resolution);
        if (!Double.isFinite(fovHalfAngleRadians)
                || fovHalfAngleRadians <= 0.0 || fovHalfAngleRadians >= Math.PI * 0.5) {
            fovHalfAngleRadians = Math.toRadians(35.0);
        }
        maxRangeMeters = Double.isFinite(maxRangeMeters) && maxRangeMeters > 0.0
                ? maxRangeMeters : 15_000.0;
        // Detection runs on radiance-background, where the same noise sample cancels in
        // both channels. The floor is therefore a numerical/quantization guard plus the
        // scene-adaptive physical floor, no longer 4× detector noise.
        minSignalRadiance = Double.isFinite(minSignalRadiance) && minSignalRadiance > 0.0
                ? minSignalRadiance : 1.0e-5;
        sensorProfile = sensorProfile == null
                ? IrSensorProfile.gameplayBalancedLwir() : sensorProfile;
        maxTargets = Math.max(1, Math.min(1024, maxTargets));
        maxSamplesPerTarget = Math.max(1, Math.min(16384, maxSamplesPerTarget));
        // Kept as a floor-scale hint for older call sites; the adaptive baseline owns the
        // actual dynamic floor in LodIrSeeker.
        relativeMargin = Double.isFinite(relativeMargin) && relativeMargin > 0.0
                ? relativeMargin : 0.05;
        adaptiveBaseline = adaptiveBaseline == null
                ? AdaptiveIrBaseline.defaults() : adaptiveBaseline;
    }

    /** Default verification config: 16×16 LWIR, 70° full FOV (camera IR window), 15 km. */
    public static IrSeekerConfig defaults() {
        return new IrSeekerConfig(
                16, Math.toRadians(35.0), 15_000.0,
                1.0e-5, null, 16, 16, 0.05, AdaptiveIrBaseline.defaults()
        );
    }

    public static IrSeekerConfig defaults(double minSignalRadiance) {
        return new IrSeekerConfig(
                16, Math.toRadians(35.0), 15_000.0,
                minSignalRadiance, null, 16, 16, 0.05, AdaptiveIrBaseline.defaults()
        );
    }

    /** Same config with a different full-angle FOV (degrees), e.g. the camera's current FOV. */
    public IrSeekerConfig withFovDegrees(double fovDegrees) {
        double clamped = Double.isFinite(fovDegrees)
                ? Math.max(1.0, Math.min(179.0, fovDegrees)) : 70.0;
        return new IrSeekerConfig(
                resolution, Math.toRadians(clamped * 0.5), maxRangeMeters,
                minSignalRadiance, sensorProfile, maxTargets, maxSamplesPerTarget,
                relativeMargin, adaptiveBaseline
        );
    }

    /** Same config with a different n×n resolution, e.g. the camera IR window's n. */
    public IrSeekerConfig withResolution(int newResolution) {
        return new IrSeekerConfig(
                newResolution, fovHalfAngleRadians, maxRangeMeters,
                minSignalRadiance, sensorProfile, maxTargets, maxSamplesPerTarget,
                relativeMargin, adaptiveBaseline
        );
    }

    /** Same config with a different adaptive-baseline parameter set. */
    public IrSeekerConfig withAdaptiveBaseline(AdaptiveIrBaseline next) {
        return new IrSeekerConfig(
                resolution, fovHalfAngleRadians, maxRangeMeters,
                minSignalRadiance, sensorProfile, maxTargets, maxSamplesPerTarget,
                relativeMargin, next
        );
    }
}
