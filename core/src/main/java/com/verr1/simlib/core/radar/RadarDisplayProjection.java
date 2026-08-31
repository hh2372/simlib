package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Authoritative display projection for radar targets.
 *
 * <p>Targets are projected once, in core, from the processed detections and their surviving
 * extent cells. The result is a per-frame {@link RadarTargetSpan} list: an independent display
 * element that is not part of the PPI afterglow, carries no temporal history, and vanishes as
 * soon as the target is no longer detected. The web viewer and the game HUD both consume this
 * list and only map it to pixels.</p>
 *
 * <p>The drawn extent of a target is its <em>whole-hull outline</em>
 * ({@link RadarEcho#hullExtent()}), measured by the query engine from the target's full
 * scatter geometry. A dwell only illuminates part of a long ship, so aggregating the
 * illuminated cells alone made the display line unfold cell by cell while the beam crossed
 * the hull. Power, SNR, measured range and the centroid still come from the illuminated
 * cells; the outline only decides how long the drawn line is.</p>
 *
 * <p>Cell angles are expressed in the query reference frame (the scan anchor), so they legally
 * span the whole scanned sector. They are therefore never gated against the beam half width;
 * the beam pattern has already attenuated anything outside the footprint, and re-gating here
 * would delete whole ships whenever the sweep sat off boresight.</p>
 */
public final class RadarDisplayProjection {
    private RadarDisplayProjection() {
    }

    /**
     * Projects one query result into per-target display spans.
     *
     * @param azimuthOffset   added to every reported azimuth; use 0 when the result already
     *                        carries reference-frame absolute angles
     * @param elevationOffset same for elevation
     */
    public static List<RadarTargetSpan> spans(
            RadarQuery query,
            RadarQueryResult result,
            double azimuthOffset,
            double elevationOffset
    ) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(result, "result");
        double azOffset = finiteOrZero(azimuthOffset);
        double elOffset = finiteOrZero(elevationOffset);
        Map<String, RadarEcho> echoesById = new LinkedHashMap<>();
        for (RadarEcho echo : result.echoes()) {
            echoesById.putIfAbsent(echo.targetId(), echo);
        }
        List<RadarTargetSpan> spans = new ArrayList<>();
        for (RadarDetection detection : result.detections()) {
            if (detection.kind() == RadarDetectionKind.CLUTTER) {
                continue;
            }
            RadarEcho echo = echoesById.get(detection.sourceId());
            List<Contribution> cells = contributions(query, echo, detection);
            if (cells.isEmpty()) {
                continue;
            }
            double physicalPower = 0.0;
            for (Contribution cell : cells) {
                physicalPower += cell.power();
            }
            if (!(physicalPower > 0.0)) {
                continue;
            }
            double powerScale = detection.receivedPower() > 0.0
                    ? detection.receivedPower() / physicalPower
                    : 1.0;
            double minAzimuth = Double.POSITIVE_INFINITY;
            double maxAzimuth = Double.NEGATIVE_INFINITY;
            double minElevation = Double.POSITIVE_INFINITY;
            double maxElevation = Double.NEGATIVE_INFINITY;
            double minRange = Double.POSITIVE_INFINITY;
            double maxRange = Double.NEGATIVE_INFINITY;
            double weightedAzimuth = 0.0;
            double weightedElevation = 0.0;
            double weightedRange = 0.0;
            double power = 0.0;
            for (Contribution cell : cells) {
                double cellPower = cell.power() * powerScale;
                minAzimuth = Math.min(minAzimuth, cell.azimuthRadians());
                maxAzimuth = Math.max(maxAzimuth, cell.azimuthRadians());
                minElevation = Math.min(minElevation, cell.elevationRadians());
                maxElevation = Math.max(maxElevation, cell.elevationRadians());
                minRange = Math.min(minRange, cell.rangeMeters());
                maxRange = Math.max(maxRange, cell.rangeMeters());
                weightedAzimuth += cell.azimuthRadians() * cellPower;
                weightedElevation += cell.elevationRadians() * cellPower;
                weightedRange += cell.rangeMeters() * cellPower;
                power += cellPower;
            }
            if (!(power > 0.0)) {
                continue;
            }
            // The drawn geometry is the whole-hull outline when the backend measured one.
            // The illuminated cells alone only cover the part of the ship the current dwell
            // hit, so using them made the line unfold from left to right as the sweep
            // crossed a long hull instead of appearing at once as one ship-sized element.
            RadarEcho.HullExtent outline = detection.kind() == RadarDetectionKind.MULTIPATH
                    || echo == null ? null : echo.hullExtent();
            int drawnCellCount = cells.size();
            if (outline != null) {
                minAzimuth = Math.min(minAzimuth, outline.azimuthMinRadians());
                maxAzimuth = Math.max(maxAzimuth, outline.azimuthMaxRadians());
                minElevation = Math.min(minElevation, outline.elevationMinRadians());
                maxElevation = Math.max(maxElevation, outline.elevationMaxRadians());
                minRange = Math.min(minRange, outline.rangeMinMeters());
                maxRange = Math.max(maxRange, outline.rangeMaxMeters());
                drawnCellCount = Math.max(drawnCellCount, outline.cellCount());
            }
            spans.add(new RadarTargetSpan(
                    detection.sourceId(), detection.kind(),
                    detection.rangeBin(), detection.dopplerBin(),
                    azOffset + weightedAzimuth / power,
                    elOffset + weightedElevation / power,
                    weightedRange / power,
                    azOffset + minAzimuth, azOffset + maxAzimuth,
                    elOffset + minElevation, elOffset + maxElevation,
                    minRange, maxRange,
                    power, detection.snr(), detection.radialVelocity(),
                    detection.confidence(), drawnCellCount,
                    detection.attributes()
            ));
        }
        return List.copyOf(spans);
    }

    /** Per-cell contributions of one detection, or a single-cell fallback for point targets. */
    public static List<Contribution> contributions(
            RadarQuery query,
            RadarEcho echo,
            RadarDetection detection
    ) {
        List<Contribution> raw = rawContributions(query, echo, detection);
        if (raw.isEmpty()) {
            double fallbackRange = Double.isFinite(detection.measuredRange())
                    && detection.measuredRange() > 0.0
                    ? detection.measuredRange()
                    : echo == null ? Double.NaN : echo.geometricRange();
            raw = List.of(new Contribution(
                    detection.signedAzimuthRadians(), detection.signedElevationRadians(),
                    fallbackRange, detection.receivedPower()
            ));
        }
        List<Contribution> filtered = new ArrayList<>(raw.size());
        for (Contribution cell : raw) {
            if (cell.power() > 0.0
                    && Double.isFinite(cell.rangeMeters()) && cell.rangeMeters() > 0.0
                    && Double.isFinite(cell.azimuthRadians())
                    && Double.isFinite(cell.elevationRadians())) {
                filtered.add(cell);
            }
        }
        return List.copyOf(filtered);
    }

    private static List<Contribution> rawContributions(
            RadarQuery query,
            RadarEcho echo,
            RadarDetection detection
    ) {
        if (echo == null) {
            return List.of();
        }
        List<Contribution> result = new ArrayList<>();
        if (echo.extentCells().isEmpty()) {
            if (detection.kind() == RadarDetectionKind.MULTIPATH) {
                if (echo.reflectedPower() > 0.0 && Double.isFinite(echo.reflectedRange())) {
                    result.add(new Contribution(
                            echo.signedAzimuthRadians(), echo.signedElevationRadians(),
                            echo.reflectedRange(), echo.reflectedPower()
                    ));
                }
            } else if (!echo.clutterMasked()) {
                double power = echo.directPower();
                if (echo.reflectedPower() > 0.0
                        && rangeBin(query, echo.reflectedRange())
                        == rangeBin(query, echo.geometricRange())) {
                    power += echo.reflectedPower();
                }
                result.add(new Contribution(
                        echo.signedAzimuthRadians(), echo.signedElevationRadians(),
                        echo.geometricRange(), power
                ));
            }
            return List.copyOf(result);
        }
        for (RadarEcho.ExtentCell cell : echo.extentCells()) {
            if (detection.kind() == RadarDetectionKind.MULTIPATH) {
                if (cell.reflectedPower() > 0.0
                        && Double.isFinite(cell.reflectedRangeMeters())
                        && rangeBin(query, cell.reflectedRangeMeters()) == detection.rangeBin()) {
                    result.add(new Contribution(
                            cell.azimuthRadians(), cell.elevationRadians(),
                            cell.reflectedRangeMeters(), cell.reflectedPower()
                    ));
                }
                continue;
            }
            if (cell.clutterMasked() || !(cell.directPower() > 0.0)) {
                continue;
            }
            double power = cell.directPower();
            if (cell.reflectedPower() > 0.0
                    && Double.isFinite(cell.reflectedRangeMeters())
                    && rangeBin(query, cell.reflectedRangeMeters())
                    == rangeBin(query, cell.rangeMeters())) {
                power += cell.reflectedPower();
            }
            result.add(new Contribution(
                    cell.azimuthRadians(), cell.elevationRadians(),
                    cell.rangeMeters(), power
            ));
        }
        return List.copyOf(result);
    }

    private static int rangeBin(RadarQuery query, double range) {
        if (query.waveform() == RadarWaveform.CW || !Double.isFinite(range) || range < 0.0) {
            return -1;
        }
        double resolution = query.sensorProfile().rangeResolutionMeters();
        if (!Double.isFinite(resolution) || resolution <= 0.0) {
            resolution = 1.0;
        }
        return (int) Math.max(0.0, Math.floor(range / resolution));
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    /** One resolved display cell of a target. */
    public record Contribution(
            double azimuthRadians,
            double elevationRadians,
            double rangeMeters,
            double power
    ) {
    }
}
