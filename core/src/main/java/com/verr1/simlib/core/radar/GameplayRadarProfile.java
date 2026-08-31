package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.propagation.OcclusionBatchInput;

import java.util.Objects;

/**
 * Medium-fidelity radar installation parameters. Values control game-visible scan,
 * acquisition and lock behavior; they do not attempt RF-cycle simulation.
 */
public record GameplayRadarProfile(
        String id,
        GameplayRadarRole role,
        double searchAzimuthHalfAngleRadians,
        double acquisitionHalfAngleRadians,
        double trackBeamHalfAngleRadians,
        double gimbalHalfAngleRadians,
        double minimumRange,
        double maximumRange,
        long scanPeriodNanos,
        long updateIntervalNanos,
        long coastNanos,
        double acquireSnr,
        double maintainSnr,
        double chaffResistance,
        int maxTracks,
        double transmitPower,
        double transmitGain,
        double receiveGain,
        double wavelength,
        double receiverNoisePower,
        int maxOcclusionRays,
        int adaptiveMaxDepth,
        RadarSensorProfile processingProfile,
        double beamAzHalfWidthRadians,
        double beamElHalfWidthRadians,
        double elevationMinRadians,
        double elevationMaxRadians,
        RadarOperatingMode operatingMode,
        RadarScanPattern scanPattern,
        double sectorAzimuthHalfAngleRadians
) {
    public GameplayRadarProfile(
            String id,
            GameplayRadarRole role,
            double searchAzimuthHalfAngleRadians,
            double acquisitionHalfAngleRadians,
            double trackBeamHalfAngleRadians,
            double gimbalHalfAngleRadians,
            double minimumRange,
            double maximumRange,
            long scanPeriodNanos,
            long updateIntervalNanos,
            long coastNanos,
            double acquireSnr,
            double maintainSnr,
            double chaffResistance,
            int maxTracks,
            double transmitPower,
            double transmitGain,
            double receiveGain,
            double wavelength,
            double receiverNoisePower,
            int maxOcclusionRays,
            int adaptiveMaxDepth,
            RadarSensorProfile processingProfile,
            double beamAzHalfWidthRadians,
            double beamElHalfWidthRadians,
            double elevationMinRadians,
            double elevationMaxRadians
    ) {
        this(
                id, role, searchAzimuthHalfAngleRadians, acquisitionHalfAngleRadians,
                trackBeamHalfAngleRadians, gimbalHalfAngleRadians,
                minimumRange, maximumRange, scanPeriodNanos, updateIntervalNanos, coastNanos,
                acquireSnr, maintainSnr, chaffResistance, maxTracks,
                transmitPower, transmitGain, receiveGain, wavelength, receiverNoisePower,
                maxOcclusionRays, adaptiveMaxDepth, processingProfile,
                beamAzHalfWidthRadians, beamElHalfWidthRadians,
                elevationMinRadians, elevationMaxRadians,
                RadarOperatingMode.SRC,
                RadarScanPattern.RASTER,
                Double.NaN
        );
    }

    public GameplayRadarProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(processingProfile, "processingProfile");
        operatingMode = operatingMode == null ? RadarOperatingMode.SRC : operatingMode;
        scanPattern = scanPattern == null ? RadarScanPattern.RASTER : scanPattern;
        if (Double.isFinite(sectorAzimuthHalfAngleRadians)) {
            sectorAzimuthHalfAngleRadians = boundedAngle(
                    sectorAzimuthHalfAngleRadians, Double.NaN
            );
        }
        searchAzimuthHalfAngleRadians = boundedAngle(searchAzimuthHalfAngleRadians, 0.0);
        acquisitionHalfAngleRadians = boundedAngle(acquisitionHalfAngleRadians, Math.toRadians(10.0));
        trackBeamHalfAngleRadians = boundedAngle(trackBeamHalfAngleRadians, Math.toRadians(2.0));
        gimbalHalfAngleRadians = boundedAngle(gimbalHalfAngleRadians, Math.toRadians(45.0));
        minimumRange = finiteNonNegative(minimumRange);
        maximumRange = Math.max(minimumRange + 1.0, finiteNonNegative(maximumRange));
        scanPeriodNanos = Math.max(1L, scanPeriodNanos);
        updateIntervalNanos = Math.max(1L, updateIntervalNanos);
        coastNanos = Math.max(0L, coastNanos);
        acquireSnr = finiteNonNegative(acquireSnr);
        maintainSnr = finiteNonNegative(maintainSnr);
        chaffResistance = clamp01(chaffResistance);
        maxTracks = Math.max(1, Math.min(4096, maxTracks));
        transmitPower = finiteNonNegative(transmitPower);
        transmitGain = finiteNonNegative(transmitGain);
        receiveGain = finiteNonNegative(receiveGain);
        wavelength = Math.max(1.0e-9, finiteNonNegative(wavelength));
        receiverNoisePower = Math.max(1.0e-30, finiteNonNegative(receiverNoisePower));
        maxOcclusionRays = Math.max(0, Math.min(262_144, maxOcclusionRays));
        adaptiveMaxDepth = Math.max(0, Math.min(8, adaptiveMaxDepth));
        beamAzHalfWidthRadians = boundedAngle(
                beamAzHalfWidthRadians, acquisitionHalfAngleRadians
        );
        beamElHalfWidthRadians = boundedAngle(
                beamElHalfWidthRadians, acquisitionHalfAngleRadians
        );
        elevationMinRadians = boundedSignedAngle(elevationMinRadians, 0.0);
        elevationMaxRadians = boundedSignedAngle(elevationMaxRadians, 0.0);
        if (elevationMaxRadians < elevationMinRadians) {
            double swap = elevationMaxRadians;
            elevationMaxRadians = elevationMinRadians;
            elevationMinRadians = swap;
        }
    }

    public RadarQuery query(RadarPlatformState platform, com.verr1.simlib.core.math.Vec3d pointing, double halfAngle) {
        return query(
                platform, pointing, halfAngle,
                RadarReferenceFrame.of(platform.origin(), platform.forward(), platform.up())
        );
    }

    public RadarQuery query(
            RadarPlatformState platform,
            com.verr1.simlib.core.math.Vec3d pointing,
            double halfAngle,
            RadarReferenceFrame referenceFrame
    ) {
        return new RadarQuery(
                platform.radarId(), platform.origin(), pointing, platform.up(), platform.velocity(),
                halfAngle, maximumRange,
                transmitPower, transmitGain, receiveGain, wavelength,
                receiverNoisePower, 0.0, RadarWaveform.FMCW,
                Math.max(16, maxTracks * 2), maxOcclusionRays, adaptiveMaxDepth,
                platform.sourceEntityId(), OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD,
                processingProfile, platform.noiseEpoch(),
                beamAzHalfWidthRadians, beamElHalfWidthRadians, referenceFrame,
                operatingMode, scanPattern
        );
    }

    /** Raster rows that step elevation across the configured span at one beamwidth per row. */
    public int elevationRows() {
        double span = elevationMaxRadians - elevationMinRadians;
        // A full beamwidth per row (2 x half-width): half-width steps overlap adjacent rows
        // inside the same beam footprint, so a static target is re-swept several times per
        // scan period and its PPI residue never ages long enough to fade off the display.
        double step = Math.max(1.0e-9, 2.0 * beamElHalfWidthRadians);
        return Math.max(1, (int) Math.ceil(span / step) + 1);
    }

    /**
     * Half the actual elevation spacing between raster rows. Each elevation belongs to
     * exactly one row's Voronoi cell, so gating sweeps at this radius guarantees a static
     * target is refreshed at most once per scan period.
     */
    public double elevationRowHalfSpacingRadians() {
        int rows = elevationRows();
        if (rows <= 1) {
            return beamElHalfWidthRadians;
        }
        return (elevationMaxRadians - elevationMinRadians) / (2.0 * (rows - 1));
    }

    public GameplayRadarProfile withChaffResistance(double resistance) {
        return new GameplayRadarProfile(
                id, role, searchAzimuthHalfAngleRadians, acquisitionHalfAngleRadians,
                trackBeamHalfAngleRadians, gimbalHalfAngleRadians,
                minimumRange, maximumRange, scanPeriodNanos, updateIntervalNanos, coastNanos,
                acquireSnr, maintainSnr, resistance, maxTracks,
                transmitPower, transmitGain, receiveGain, wavelength, receiverNoisePower,
                maxOcclusionRays, adaptiveMaxDepth, processingProfile,
                beamAzHalfWidthRadians, beamElHalfWidthRadians,
                elevationMinRadians, elevationMaxRadians,
                operatingMode, scanPattern, sectorAzimuthHalfAngleRadians
        );
    }

    public GameplayRadarProfile withOperatingMode(RadarOperatingMode mode) {
        return new GameplayRadarProfile(
                id, role, searchAzimuthHalfAngleRadians, acquisitionHalfAngleRadians,
                trackBeamHalfAngleRadians, gimbalHalfAngleRadians,
                minimumRange, maximumRange, scanPeriodNanos, updateIntervalNanos, coastNanos,
                acquireSnr, maintainSnr, chaffResistance, maxTracks,
                transmitPower, transmitGain, receiveGain, wavelength, receiverNoisePower,
                maxOcclusionRays, adaptiveMaxDepth, processingProfile,
                beamAzHalfWidthRadians, beamElHalfWidthRadians,
                elevationMinRadians, elevationMaxRadians,
                mode == null ? RadarOperatingMode.SRC : mode,
                scanPattern, sectorAzimuthHalfAngleRadians
        );
    }

    public GameplayRadarProfile withScanPattern(RadarScanPattern pattern) {
        return new GameplayRadarProfile(
                id, role, searchAzimuthHalfAngleRadians, acquisitionHalfAngleRadians,
                trackBeamHalfAngleRadians, gimbalHalfAngleRadians,
                minimumRange, maximumRange, scanPeriodNanos, updateIntervalNanos, coastNanos,
                acquireSnr, maintainSnr, chaffResistance, maxTracks,
                transmitPower, transmitGain, receiveGain, wavelength, receiverNoisePower,
                maxOcclusionRays, adaptiveMaxDepth, processingProfile,
                beamAzHalfWidthRadians, beamElHalfWidthRadians,
                elevationMinRadians, elevationMaxRadians,
                operatingMode,
                pattern == null ? RadarScanPattern.RASTER : pattern,
                sectorAzimuthHalfAngleRadians
        );
    }

    /** Replaces the processing profile (CFAR, PRF, ECCM) without touching the installation. */
    public GameplayRadarProfile withProcessingProfile(RadarSensorProfile profile) {
        return new GameplayRadarProfile(
                id, role, searchAzimuthHalfAngleRadians, acquisitionHalfAngleRadians,
                trackBeamHalfAngleRadians, gimbalHalfAngleRadians,
                minimumRange, maximumRange, scanPeriodNanos, updateIntervalNanos, coastNanos,
                acquireSnr, maintainSnr, chaffResistance, maxTracks,
                transmitPower, transmitGain, receiveGain, wavelength, receiverNoisePower,
                maxOcclusionRays, adaptiveMaxDepth,
                profile == null ? processingProfile : profile,
                beamAzHalfWidthRadians, beamElHalfWidthRadians,
                elevationMinRadians, elevationMaxRadians,
                operatingMode, scanPattern, sectorAzimuthHalfAngleRadians
        );
    }

    public GameplayRadarProfile withSectorAzimuthHalfAngle(double halfAngleRadians) {
        return new GameplayRadarProfile(
                id, role, searchAzimuthHalfAngleRadians, acquisitionHalfAngleRadians,
                trackBeamHalfAngleRadians, gimbalHalfAngleRadians,
                minimumRange, maximumRange, scanPeriodNanos, updateIntervalNanos, coastNanos,
                acquireSnr, maintainSnr, chaffResistance, maxTracks,
                transmitPower, transmitGain, receiveGain, wavelength, receiverNoisePower,
                maxOcclusionRays, adaptiveMaxDepth, processingProfile,
                beamAzHalfWidthRadians, beamElHalfWidthRadians,
                elevationMinRadians, elevationMaxRadians,
                operatingMode, scanPattern, halfAngleRadians
        );
    }

    /** Actual azimuth half angle used by the selected scan pattern. */
    public double effectiveSearchAzimuthHalfAngle() {
        if (Double.isFinite(sectorAzimuthHalfAngleRadians)
                && sectorAzimuthHalfAngleRadians > 0.0) {
            return Math.min(searchAzimuthHalfAngleRadians, sectorAzimuthHalfAngleRadians);
        }
        return searchAzimuthHalfAngleRadians;
    }

    public static GameplayRadarProfile navalSearch() {
        return new GameplayRadarProfile(
                "naval-search", GameplayRadarRole.SEARCH,
                Math.toRadians(60.0), Math.toRadians(8.0), Math.toRadians(4.0), Math.toRadians(75.0),
                50.0, 60_000.0,
                4_000_000_000L, 50_000_000L, 5_000_000_000L,
                4.0, 2.5, 0.55, 96,
                500_000_000.0, 20.0, 20.0, 0.03, 1.0e-12,
                512, 3,
                new RadarSensorProfile(
                        "naval-search-processing", true, 15_000_000.0, 6.0, 4.0,
                        2.0, 0.15, 15.0, 0.18, 70, 15, 15,
                        RadarPulseMode.MPRF, true, 8, 2, 1.2, 0.6
                ),
                Math.toRadians(2.0), Math.toRadians(4.0),
                Math.toRadians(-2.0), Math.toRadians(30.0)
        );
    }

    public static GameplayRadarProfile navalFireControl() {
        return new GameplayRadarProfile(
                "naval-fire-control", GameplayRadarRole.FIRE_CONTROL,
                0.0, Math.toRadians(4.0), Math.toRadians(2.0), Math.toRadians(60.0),
                25.0, 45_000.0,
                1_000_000_000L, 50_000_000L, 1_500_000_000L,
                6.0, 3.0, 0.85, 4,
                800_000_000.0, 30.0, 30.0, 0.03, 1.0e-12,
                384, 3,
                new RadarSensorProfile(
                        "naval-fire-control-processing", true, 30_000_000.0, 5.0, 5.0,
                        0.5, 0.08, 8.0, 0.3, 78, 12, 10,
                        RadarPulseMode.HPRF, true, 10, 2, 1.15, 0.8
                ),
                Math.toRadians(2.0), Math.toRadians(2.0), 0.0, 0.0
        );
    }

    public static GameplayRadarProfile activeMissileSeeker() {
        return new GameplayRadarProfile(
                "active-missile-seeker", GameplayRadarRole.ACTIVE_SEEKER,
                0.0, Math.toRadians(15.0), Math.toRadians(3.0), Math.toRadians(45.0),
                30.0, 18_000.0,
                1_000_000_000L, 33_000_000L, 650_000_000L,
                5.0, 2.5, 0.65, 12,
                80_000_000.0, 8.0, 8.0, 0.03, 1.0e-12,
                192, 2,
                new RadarSensorProfile(
                        "active-seeker-processing", true, 20_000_000.0, 7.0, 4.0,
                        1.0, 0.12, 10.0, 0.22, 75, 10, 15,
                        RadarPulseMode.HPRF, true, 8, 2, 1.2, 0.65
                ),
                Math.toRadians(3.0), Math.toRadians(3.0), 0.0, 0.0
        );
    }


    /** Semi-active homing receiver: wide acquisition cone, no own transmitter. */
    public static GameplayRadarProfile semiActiveSeeker() {
        return new GameplayRadarProfile(
                "semi-active-missile-seeker", GameplayRadarRole.SEMI_ACTIVE_SEEKER,
                0.0, Math.toRadians(20.0), Math.toRadians(4.0), Math.toRadians(60.0),
                20.0, 15_000.0,
                1_000_000_000L, 33_000_000L, 650_000_000L,
                4.0, 2.0, 0.65, 12,
                0.0, 0.0, 30.0, 0.03, 1.0e-12,
                128, 1,
                new RadarSensorProfile(
                        "semi-active-processing", true, 20_000_000.0, 7.0, 4.0,
                        1.0, 0.12, 10.0, 0.22, 75, 10, 15,
                        RadarPulseMode.HPRF, true, 8, 2, 1.2, 0.65
                ),
                Math.toRadians(3.0), Math.toRadians(3.0), 0.0, 0.0
        );
    }

    /** Passive anti-radiation seeker: homes directly onto emitter origins. */
    public static GameplayRadarProfile passiveSeeker() {
        return new GameplayRadarProfile(
                "passive-missile-seeker", GameplayRadarRole.PASSIVE_SEEKER,
                0.0, Math.toRadians(30.0), Math.toRadians(5.0), Math.toRadians(90.0),
                10.0, 25_000.0,
                1_000_000_000L, 33_000_000L, 650_000_000L,
                3.0, 1.5, 0.5, 12,
                0.0, 0.0, 20.0, 0.03, 1.0e-13,
                64, 1,
                new RadarSensorProfile(
                        "passive-processing", true, 30_000_000.0, 5.0, 5.0,
                        0.5, 0.08, 8.0, 0.3, 78, 12, 10,
                        RadarPulseMode.HPRF, true, 10, 2, 1.15, 0.8
                ),
                Math.toRadians(5.0), Math.toRadians(5.0), 0.0, 0.0
        );
    }

    private static double boundedAngle(double value, double fallback) {
        if (!Double.isFinite(value) || value < 0.0 || value >= Math.PI * 0.5) {
            return fallback;
        }
        return value;
    }

    private static double boundedSignedAngle(double value, double fallback) {
        if (!Double.isFinite(value) || value < -Math.PI * 0.5 || value > Math.PI * 0.5) {
            return fallback;
        }
        return value;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
