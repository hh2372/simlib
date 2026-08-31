package com.verr1.simlib.core.radar;

import java.util.Objects;

/** Lightweight radar processing profile; it models bins and filters, not individual RF cycles. */
public record RadarSensorProfile(
        String id,
        boolean rangeDopplerProcessing,
        double bandwidthHz,
        double noiseFigureDb,
        double detectionSnr,
        double velocityResolutionMetersPerSecond,
        double clutterPowerScale,
        double dopplerNotchMetersPerSecond,
        double notchAttenuation,
        int primaryRayShare,
        int reflectionRayShare,
        int clutterRayShare,
        RadarPulseMode pulseMode,
        boolean cfarEnabled,
        int cfarReferenceCells,
        int cfarGuardCells,
        double cfarScaleFactor,
        double jammingResistance
) {
    private static final double SPEED_OF_LIGHT = 299_792_458.0;
    private static final RadarSensorProfile LEGACY = new RadarSensorProfile(
            "legacy", false, 0.0, 0.0, 0.0,
            1.0, 0.0, 0.0, 1.0,
            192, 0, 0
    );
    /**
     * Default gameplay processing. CFAR is enabled so the detection threshold adapts to the
     * local clutter neighborhood instead of relying on one fixed SNR gate.
     */
    private static final RadarSensorProfile GAMEPLAY_BALANCED = new RadarSensorProfile(
            "gameplay_balanced", true, 10_000_000.0, 6.0, 4.0,
            2.0, 0.12, 20.0, 0.18,
            160, 16, 16,
            RadarPulseMode.MPRF, true, 8, 2, 1.2, 0.7
    );

    public RadarSensorProfile(
            String id,
            boolean rangeDopplerProcessing,
            double bandwidthHz,
            double noiseFigureDb,
            double detectionSnr,
            double velocityResolutionMetersPerSecond,
            double clutterPowerScale,
            double dopplerNotchMetersPerSecond,
            double notchAttenuation,
            int primaryRayShare,
            int reflectionRayShare,
            int clutterRayShare
    ) {
        this(
                id, rangeDopplerProcessing, bandwidthHz, noiseFigureDb, detectionSnr,
                velocityResolutionMetersPerSecond, clutterPowerScale,
                dopplerNotchMetersPerSecond, notchAttenuation,
                primaryRayShare, reflectionRayShare, clutterRayShare,
                RadarPulseMode.MPRF, false, 8, 2, 1.2, 0.7
        );
    }

    public RadarSensorProfile {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("radar profile id must not be blank");
        }
        bandwidthHz = finiteNonNegative(bandwidthHz);
        noiseFigureDb = Double.isFinite(noiseFigureDb) ? Math.max(0.0, noiseFigureDb) : 0.0;
        detectionSnr = finiteNonNegative(detectionSnr);
        velocityResolutionMetersPerSecond = Math.max(1.0e-6, finiteNonNegative(velocityResolutionMetersPerSecond));
        clutterPowerScale = finiteNonNegative(clutterPowerScale);
        dopplerNotchMetersPerSecond = finiteNonNegative(dopplerNotchMetersPerSecond);
        notchAttenuation = clamp01(notchAttenuation);
        primaryRayShare = Math.max(0, primaryRayShare);
        reflectionRayShare = Math.max(0, reflectionRayShare);
        clutterRayShare = Math.max(0, clutterRayShare);
        pulseMode = pulseMode == null ? RadarPulseMode.MPRF : pulseMode;
        cfarReferenceCells = Math.max(0, Math.min(64, cfarReferenceCells));
        cfarGuardCells = Math.max(0, Math.min(16, cfarGuardCells));
        cfarScaleFactor = Double.isFinite(cfarScaleFactor)
                ? Math.max(1.0, cfarScaleFactor) : 1.2;
        jammingResistance = clamp01(jammingResistance);
    }

    public static RadarSensorProfile legacy() {
        return LEGACY;
    }

    public static RadarSensorProfile gameplayBalanced() {
        return GAMEPLAY_BALANCED;
    }

    public RadarSensorProfile withPulseMode(RadarPulseMode mode) {
        return new RadarSensorProfile(
                id, rangeDopplerProcessing, bandwidthHz, noiseFigureDb, detectionSnr,
                velocityResolutionMetersPerSecond, clutterPowerScale,
                dopplerNotchMetersPerSecond, notchAttenuation,
                primaryRayShare, reflectionRayShare, clutterRayShare,
                mode == null ? RadarPulseMode.MPRF : mode,
                cfarEnabled, cfarReferenceCells, cfarGuardCells,
                cfarScaleFactor, jammingResistance
        );
    }

    public RadarSensorProfile withCfar(
            boolean enabled,
            int referenceCells,
            int guardCells,
            double scaleFactor
    ) {
        return new RadarSensorProfile(
                id, rangeDopplerProcessing, bandwidthHz, noiseFigureDb, detectionSnr,
                velocityResolutionMetersPerSecond, clutterPowerScale,
                dopplerNotchMetersPerSecond, notchAttenuation,
                primaryRayShare, reflectionRayShare, clutterRayShare,
                pulseMode, enabled, referenceCells, guardCells,
                scaleFactor, jammingResistance
        );
    }

    public RadarSensorProfile withJammingResistance(double resistance) {
        return new RadarSensorProfile(
                id, rangeDopplerProcessing, bandwidthHz, noiseFigureDb, detectionSnr,
                velocityResolutionMetersPerSecond, clutterPowerScale,
                dopplerNotchMetersPerSecond, notchAttenuation,
                primaryRayShare, reflectionRayShare, clutterRayShare,
                pulseMode, cfarEnabled, cfarReferenceCells, cfarGuardCells,
                cfarScaleFactor, resistance
        );
    }

    public double rangeResolutionMeters() {
        return bandwidthHz > 0.0 ? SPEED_OF_LIGHT / (2.0 * bandwidthHz) : Double.NaN;
    }

    public double receiverNoiseMultiplier() {
        return Math.pow(10.0, noiseFigureDb / 10.0);
    }

    public int totalRayShare() {
        return primaryRayShare + reflectionRayShare + clutterRayShare;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
