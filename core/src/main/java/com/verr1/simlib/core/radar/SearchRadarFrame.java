package com.verr1.simlib.core.radar;

import java.util.List;
import java.util.Objects;

/**
 * One search radar display frame.
 *
 * <p>{@code persistentField} is environment/clutter phosphor only. Targets live in
 * {@code targetSpans}: an independent, history-free display element per detected target,
 * projected by {@link RadarDisplayProjection}. A ship therefore appears and disappears with
 * its detection instead of fading out of the afterglow.</p>
 */
public record SearchRadarFrame(
        String radarId,
        GameplayRadarMode mode,
        long timestampNanos,
        boolean updated,
        double scanAzimuthRadians,
        double scanElevationRadians,
        List<RadarTrack> tracks,
        RadarQueryResult queryResult,
        List<PersistentCellView> persistentField,
        RadarOperatingMode operatingMode,
        List<RadarTargetSpan> targetSpans
) {
    public SearchRadarFrame(
            String radarId,
            GameplayRadarMode mode,
            long timestampNanos,
            boolean updated,
            double scanAzimuthRadians,
            double scanElevationRadians,
            List<RadarTrack> tracks,
            RadarQueryResult queryResult
    ) {
        this(
                radarId, mode, timestampNanos, updated,
                scanAzimuthRadians, scanElevationRadians,
                tracks, queryResult, List.of(),
                RadarOperatingMode.SRC, List.of()
        );
    }

    public SearchRadarFrame(
            String radarId,
            GameplayRadarMode mode,
            long timestampNanos,
            boolean updated,
            double scanAzimuthRadians,
            double scanElevationRadians,
            List<RadarTrack> tracks,
            RadarQueryResult queryResult,
            List<PersistentCellView> persistentField
    ) {
        this(
                radarId, mode, timestampNanos, updated, scanAzimuthRadians, scanElevationRadians,
                tracks, queryResult, persistentField, RadarOperatingMode.SRC, List.of()
        );
    }

    public SearchRadarFrame(
            String radarId,
            GameplayRadarMode mode,
            long timestampNanos,
            boolean updated,
            double scanAzimuthRadians,
            double scanElevationRadians,
            List<RadarTrack> tracks,
            RadarQueryResult queryResult,
            List<PersistentCellView> persistentField,
            RadarOperatingMode operatingMode
    ) {
        this(
                radarId, mode, timestampNanos, updated, scanAzimuthRadians, scanElevationRadians,
                tracks, queryResult, persistentField, operatingMode, List.of()
        );
    }

    public SearchRadarFrame {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(mode, "mode");
        tracks = List.copyOf(Objects.requireNonNull(tracks, "tracks"));
        Objects.requireNonNull(queryResult, "queryResult");
        persistentField = List.copyOf(Objects.requireNonNull(persistentField, "persistentField"));
        targetSpans = List.copyOf(Objects.requireNonNull(targetSpans, "targetSpans"));
        scanAzimuthRadians = finiteOrZero(scanAzimuthRadians);
        scanElevationRadians = finiteOrZero(scanElevationRadians);
        operatingMode = operatingMode == null ? RadarOperatingMode.SRC : operatingMode;
    }

    SearchRadarFrame held(long timestamp) {
        return held(timestamp, targetSpans);
    }

    /** Held frame that carries the re-aged display elements of the retention layer. */
    SearchRadarFrame held(long timestamp, List<RadarTargetSpan> heldSpans) {
        return new SearchRadarFrame(
                radarId, mode, timestamp, false, scanAzimuthRadians, scanElevationRadians,
                tracks, queryResult, persistentField, operatingMode, heldSpans
        );
    }

    /**
     * One cell of the PPI signal field in absolute radar-frame coordinates (the scan offsets
     * are already added in), ready for the display layer to plot. Targets are deliberately not
     * part of this field; see {@link #targetSpans()}. {@code ageMs} is the time since the beam
     * last swept this cell, so the display can fade it without comparing power across frames
     * (which repeated held frames would otherwise keep resetting).
     */
    public record PersistentCellView(
            double azimuthRadians,
            double elevationRadians,
            double rangeMeters,
            double power,
            double ageMs
    ) {
        public PersistentCellView(
                double azimuthRadians,
                double elevationRadians,
                double rangeMeters,
                double power
        ) {
            this(azimuthRadians, elevationRadians, rangeMeters, power, 0.0);
        }

        public PersistentCellView {
            azimuthRadians = Double.isFinite(azimuthRadians) ? azimuthRadians : 0.0;
            elevationRadians = Double.isFinite(elevationRadians) ? elevationRadians : 0.0;
            rangeMeters = Double.isFinite(rangeMeters) && rangeMeters >= 0.0 ? rangeMeters : Double.NaN;
            power = Double.isFinite(power) ? Math.max(0.0, power) : 0.0;
            ageMs = Double.isFinite(ageMs) ? Math.max(0.0, ageMs) : 0.0;
        }
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }
}
