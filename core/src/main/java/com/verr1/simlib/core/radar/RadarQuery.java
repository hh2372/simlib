package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

public record RadarQuery(
        String radarId,
        Vec3d origin,
        Vec3d forward,
        Vec3d up,
        Vec3d platformVelocity,
        double halfAngleRadians,
        double maxRange,
        double transmitPower,
        double transmitGain,
        double receiveGain,
        double wavelength,
        double receiverNoisePower,
        double minimumSnr,
        RadarWaveform waveform,
        int maxTargets,
        int maxOcclusionRays,
        int adaptiveMaxDepth,
        String sourceEntityId,
        double opaqueThreshold,
        RadarSensorProfile sensorProfile,
        long noiseEpoch,
        double beamAzHalfWidthRadians,
        double beamElHalfWidthRadians,
        RadarReferenceFrame referenceFrame,
        RadarOperatingMode operatingMode,
        RadarScanPattern scanPattern
) {
    public RadarQuery(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            Vec3d platformVelocity,
            double halfAngleRadians,
            double maxRange,
            double transmitPower,
            double transmitGain,
            double receiveGain,
            double wavelength,
            double receiverNoisePower,
            double minimumSnr,
            RadarWaveform waveform,
            int maxTargets,
            int maxOcclusionRays,
            int adaptiveMaxDepth,
            String sourceEntityId,
            double opaqueThreshold,
            RadarSensorProfile sensorProfile,
            long noiseEpoch,
            double beamAzHalfWidthRadians,
            double beamElHalfWidthRadians
    ) {
        this(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                sensorProfile, noiseEpoch, beamAzHalfWidthRadians, beamElHalfWidthRadians,
                RadarReferenceFrame.of(origin, forward, up),
                RadarOperatingMode.SRC,
                RadarScanPattern.RASTER
        );
    }

    public RadarQuery(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            Vec3d platformVelocity,
            double halfAngleRadians,
            double maxRange,
            double transmitPower,
            double transmitGain,
            double receiveGain,
            double wavelength,
            double receiverNoisePower,
            double minimumSnr,
            RadarWaveform waveform,
            int maxTargets,
            int maxOcclusionRays,
            int adaptiveMaxDepth,
            String sourceEntityId,
            double opaqueThreshold,
            RadarSensorProfile sensorProfile,
            long noiseEpoch,
            double beamAzHalfWidthRadians,
            double beamElHalfWidthRadians,
            RadarReferenceFrame referenceFrame
    ) {
        this(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                sensorProfile, noiseEpoch, beamAzHalfWidthRadians, beamElHalfWidthRadians,
                referenceFrame, RadarOperatingMode.SRC,
                RadarScanPattern.RASTER
        );
    }

    public RadarQuery(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            Vec3d platformVelocity,
            double halfAngleRadians,
            double maxRange,
            double transmitPower,
            double transmitGain,
            double receiveGain,
            double wavelength,
            double receiverNoisePower,
            double minimumSnr,
            RadarWaveform waveform,
            int maxTargets,
            int maxOcclusionRays,
            int adaptiveMaxDepth,
            String sourceEntityId,
            double opaqueThreshold
    ) {
        this(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                RadarSensorProfile.legacy(), 0L,
                halfAngleRadians, halfAngleRadians
        );
    }

    public RadarQuery(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            Vec3d platformVelocity,
            double halfAngleRadians,
            double maxRange,
            double transmitPower,
            double transmitGain,
            double receiveGain,
            double wavelength,
            double receiverNoisePower,
            double minimumSnr,
            RadarWaveform waveform,
            int maxTargets,
            int maxOcclusionRays,
            int adaptiveMaxDepth,
            String sourceEntityId,
            double opaqueThreshold,
            RadarSensorProfile sensorProfile,
            long noiseEpoch
    ) {
        this(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                sensorProfile, noiseEpoch,
                halfAngleRadians, halfAngleRadians
        );
    }

    public RadarQuery {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
        platformVelocity = platformVelocity == null ? Vec3d.ZERO : platformVelocity;
        waveform = waveform == null ? RadarWaveform.FMCW : waveform;
        sensorProfile = sensorProfile == null ? RadarSensorProfile.gameplayBalanced() : sensorProfile;
        if (!Double.isFinite(halfAngleRadians) || halfAngleRadians <= 0.0 || halfAngleRadians >= Math.PI * 0.5) {
            throw new IllegalArgumentException("halfAngleRadians must be finite and in (0, PI/2)");
        }
        if (!Double.isFinite(maxRange) || maxRange <= 0.0) {
            throw new IllegalArgumentException("maxRange must be positive");
        }
        if (!Double.isFinite(transmitPower) || transmitPower < 0.0) {
            throw new IllegalArgumentException("transmitPower must be finite and non-negative");
        }
        if (!Double.isFinite(wavelength) || wavelength <= 0.0) {
            throw new IllegalArgumentException("wavelength must be positive");
        }
        transmitGain = finiteNonNegative(transmitGain, 1.0);
        receiveGain = finiteNonNegative(receiveGain, 1.0);
        receiverNoisePower = Double.isFinite(receiverNoisePower) && receiverNoisePower > 0.0
                ? receiverNoisePower
                : 1.0e-12;
        minimumSnr = finiteNonNegative(minimumSnr, 0.0);
        maxTargets = clamp(maxTargets, 1, 4096);
        maxOcclusionRays = clamp(maxOcclusionRays, 0, 262144);
        adaptiveMaxDepth = clamp(adaptiveMaxDepth, 0, 8);
        if (!Double.isFinite(opaqueThreshold) || opaqueThreshold < 0.0) {
            opaqueThreshold = OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD;
        }
        beamAzHalfWidthRadians = boundedBeamWidth(beamAzHalfWidthRadians, halfAngleRadians);
        beamElHalfWidthRadians = boundedBeamWidth(beamElHalfWidthRadians, halfAngleRadians);
        referenceFrame = referenceFrame == null
                ? RadarReferenceFrame.of(origin, forward, up)
                : referenceFrame;
        operatingMode = operatingMode == null ? RadarOperatingMode.SRC : operatingMode;
        scanPattern = scanPattern == null ? RadarScanPattern.RASTER : scanPattern;
    }

    public RadarQuery(
            String radarId,
            Vec3d origin,
            Vec3d forward,
            Vec3d up,
            double halfAngleRadians,
            double maxRange,
            double transmitPower,
            double wavelength
    ) {
        this(
                radarId, origin, forward, up, Vec3d.ZERO,
                halfAngleRadians, maxRange, transmitPower,
                1.0, 1.0, wavelength, 1.0e-12, 1.0,
                RadarWaveform.FMCW, 32, 512, 3, null,
                OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD,
                RadarSensorProfile.gameplayBalanced(), 0L,
                halfAngleRadians, halfAngleRadians
        );
    }

    public RadarQuery withSensorProfile(RadarSensorProfile profile, long nextNoiseEpoch) {
        return new RadarQuery(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                profile, nextNoiseEpoch,
                beamAzHalfWidthRadians, beamElHalfWidthRadians, referenceFrame,
                operatingMode, scanPattern
        );
    }

    public RadarQuery withReferenceFrame(RadarReferenceFrame frame) {
        return new RadarQuery(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                sensorProfile, noiseEpoch, beamAzHalfWidthRadians, beamElHalfWidthRadians,
                frame, operatingMode, scanPattern
        );
    }

    public RadarQuery withOperatingMode(RadarOperatingMode mode) {
        return new RadarQuery(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                sensorProfile, noiseEpoch, beamAzHalfWidthRadians, beamElHalfWidthRadians,
                referenceFrame,
                mode == null ? RadarOperatingMode.SRC : mode,
                scanPattern
        );
    }

    public RadarQuery withScanPattern(RadarScanPattern pattern) {
        return new RadarQuery(
                radarId, origin, forward, up, platformVelocity,
                halfAngleRadians, maxRange, transmitPower, transmitGain, receiveGain,
                wavelength, receiverNoisePower, minimumSnr, waveform,
                maxTargets, maxOcclusionRays, adaptiveMaxDepth, sourceEntityId, opaqueThreshold,
                sensorProfile, noiseEpoch, beamAzHalfWidthRadians, beamElHalfWidthRadians,
                referenceFrame, operatingMode,
                pattern == null ? RadarScanPattern.RASTER : pattern
        );
    }

    private static double boundedBeamWidth(double value, double halfAngle) {
        if (!Double.isFinite(value) || value <= 0.0) {
            return Math.max(1.0e-9, halfAngle);
        }
        return Math.min(value, halfAngle);
    }

    private static double finiteNonNegative(double value, double fallback) {
        return Double.isFinite(value) && value >= 0.0 ? value : fallback;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
