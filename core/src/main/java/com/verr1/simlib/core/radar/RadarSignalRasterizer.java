package com.verr1.simlib.core.radar;

import java.util.List;
import java.util.Objects;

/**
 * Reconstructs a continuous azimuth/range signal field from sparse radar samples.
 *
 * <p>Each sample is a measurement of local linear power (expressed as SNR), not a
 * packet of energy to be divided among screen pixels. Overlapping sample footprints
 * are therefore interpolated by weighted average. Independent signal layers can be
 * combined after reconstruction by summing power or taking the brighter display cell.</p>
 */
public final class RadarSignalRasterizer {
    private static final double EPSILON = 1.0e-12;

    private RadarSignalRasterizer() {
    }

    public static Raster reconstruct(
            int columns,
            int rows,
            double halfAngleRadians,
            double maximumRange,
            List<Sample> samples
    ) {
        int safeColumns = Math.max(1, columns);
        int safeRows = Math.max(1, rows);
        double safeHalfAngle = positiveOr(halfAngleRadians, Math.PI / 4.0);
        double safeMaximumRange = positiveOr(maximumRange, 1.0);
        double[] weightedSnr = new double[safeColumns * safeRows];
        double[] coverage = new double[weightedSnr.length];

        for (Sample sample : Objects.requireNonNull(samples, "samples")) {
            if (sample == null || sample.rangeMeters() < 0.0
                    || sample.rangeMeters() > safeMaximumRange
                    || Math.abs(sample.azimuthRadians()) > safeHalfAngle + sample.azimuthSupportRadians()) {
                continue;
            }
            double centerColumn = azimuthToColumn(
                    sample.azimuthRadians(), safeColumns, safeHalfAngle
            );
            double centerRow = rangeToRow(sample.rangeMeters(), safeRows, safeMaximumRange);
            double columnRadius = Math.max(
                    0.55,
                    sample.azimuthSupportRadians() / (2.0 * safeHalfAngle) * safeColumns
            );
            double rowRadius = Math.max(
                    0.55,
                    sample.rangeSupportMeters() / safeMaximumRange * safeRows
            );
            int minColumn = Math.max(0, (int) Math.floor(centerColumn - columnRadius));
            int maxColumn = Math.min(safeColumns - 1, (int) Math.ceil(centerColumn + columnRadius));
            int minRow = Math.max(0, (int) Math.floor(centerRow - rowRadius));
            int maxRow = Math.min(safeRows - 1, (int) Math.ceil(centerRow + rowRadius));
            for (int column = minColumn; column <= maxColumn; column++) {
                double angularWeight = triangularWeight(
                        Math.abs(column - centerColumn) / columnRadius
                );
                if (angularWeight <= 0.0) {
                    continue;
                }
                for (int row = minRow; row <= maxRow; row++) {
                    double rangeWeight = triangularWeight(
                            Math.abs(row - centerRow) / rowRadius
                    );
                    double weight = angularWeight * rangeWeight;
                    if (weight <= 0.0) {
                        continue;
                    }
                    int index = column * safeRows + row;
                    weightedSnr[index] += sample.snr() * weight;
                    coverage[index] += weight;
                }
            }
        }

        double[] snr = new double[weightedSnr.length];
        for (int index = 0; index < snr.length; index++) {
            if (coverage[index] > EPSILON) {
                snr[index] = weightedSnr[index] / coverage[index];
            }
        }
        return new Raster(
                safeColumns, safeRows, safeHalfAngle, safeMaximumRange, snr, coverage
        );
    }

    public static int intensity(double snr) {
        if (!(snr > 0.0) || !Double.isFinite(snr)) {
            return 0;
        }
        double snrDb = 10.0 * Math.log10(snr);
        double normalized = (snrDb + 12.0) / 42.0;
        if (normalized <= 0.0) {
            return 0;
        }
        return (int) Math.round(255.0 * Math.min(1.0, normalized));
    }

    private static double azimuthToColumn(
            double azimuth,
            int columns,
            double halfAngle
    ) {
        return (azimuth + halfAngle) / (2.0 * halfAngle) * columns - 0.5;
    }

    private static double rangeToRow(double range, int rows, double maximumRange) {
        return range / maximumRange * rows - 0.5;
    }

    private static double triangularWeight(double normalizedDistance) {
        return normalizedDistance < 1.0 ? 1.0 - normalizedDistance : 0.0;
    }

    private static double positiveOr(double value, double fallback) {
        return Double.isFinite(value) && value > 0.0 ? value : fallback;
    }

    public record Sample(
            double azimuthRadians,
            double rangeMeters,
            double snr,
            double azimuthSupportRadians,
            double rangeSupportMeters
    ) {
        public Sample {
            azimuthRadians = Double.isFinite(azimuthRadians) ? azimuthRadians : 0.0;
            rangeMeters = finiteNonNegative(rangeMeters);
            snr = finiteNonNegative(snr);
            azimuthSupportRadians = Math.max(
                    1.0e-6, finiteNonNegative(azimuthSupportRadians)
            );
            rangeSupportMeters = Math.max(1.0e-6, finiteNonNegative(rangeSupportMeters));
        }
    }

    public record Raster(
            int columns,
            int rows,
            double halfAngleRadians,
            double maximumRange,
            double[] snr,
            double[] coverage
    ) {
        public Raster {
            snr = Objects.requireNonNull(snr, "snr").clone();
            coverage = Objects.requireNonNull(coverage, "coverage").clone();
            int expected = columns * rows;
            if (snr.length != expected || coverage.length != expected) {
                throw new IllegalArgumentException("raster arrays do not match dimensions");
            }
        }

        @Override
        public double[] snr() {
            return snr.clone();
        }

        @Override
        public double[] coverage() {
            return coverage.clone();
        }

        public double snrAt(int column, int row) {
            return snr[column * rows + row];
        }

        public double coverageAt(int column, int row) {
            return coverage[column * rows + row];
        }

        public int[] intensities() {
            int[] result = new int[snr.length];
            for (int index = 0; index < snr.length; index++) {
                result[index] = intensity(snr[index]);
            }
            return result;
        }
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }
}
