package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * One authoritative ship/target display element.
 *
 * <p>This is the replacement for painting targets into the PPI afterglow. A span is produced
 * fresh for every frame from the processed detection and its surviving extent cells, it carries
 * no history and no decay, and it disappears the moment the target stops being detected. The
 * display layer draws it as a single vector element (a horizontal line spanning
 * {@code azimuthMin..azimuthMax} at the measured range), never as a fading phosphor cell.</p>
 */
public record RadarTargetSpan(
        String sourceId,
        RadarDetectionKind kind,
        int rangeBin,
        int dopplerBin,
        double azimuthRadians,
        double elevationRadians,
        double rangeMeters,
        double azimuthMinRadians,
        double azimuthMaxRadians,
        double elevationMinRadians,
        double elevationMaxRadians,
        double rangeMinMeters,
        double rangeMaxMeters,
        double power,
        double snr,
        double radialVelocity,
        double confidence,
        int cellCount,
        RadarTargetAttributes attributes
) {
    public RadarTargetSpan {
        Objects.requireNonNull(kind, "kind");
        attributes = attributes == null ? RadarTargetAttributes.UNKNOWN : attributes;
        azimuthRadians = finiteOrZero(azimuthRadians);
        elevationRadians = finiteOrZero(elevationRadians);
        azimuthMinRadians = finiteOrZero(azimuthMinRadians);
        azimuthMaxRadians = finiteOrZero(azimuthMaxRadians);
        elevationMinRadians = finiteOrZero(elevationMinRadians);
        elevationMaxRadians = finiteOrZero(elevationMaxRadians);
        if (azimuthMaxRadians < azimuthMinRadians) {
            double swap = azimuthMaxRadians;
            azimuthMaxRadians = azimuthMinRadians;
            azimuthMinRadians = swap;
        }
        if (elevationMaxRadians < elevationMinRadians) {
            double swap = elevationMaxRadians;
            elevationMaxRadians = elevationMinRadians;
            elevationMinRadians = swap;
        }
        power = finiteNonNegative(power);
        snr = finiteNonNegative(snr);
        confidence = finiteNonNegative(confidence);
        cellCount = Math.max(0, cellCount);
    }

    /** Angular width of the drawn line; a point target collapses to zero. */
    public double azimuthWidthRadians() {
        return azimuthMaxRadians - azimuthMinRadians;
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
