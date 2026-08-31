package com.verr1.simlib.core.radar;

import java.util.List;
import java.util.Objects;

public record RadarEcho(
        String targetId,
        double geometricRange,
        double measuredRange,
        double angleErrorRadians,
        double radialVelocity,
        double dopplerHz,
        double effectiveCrossSection,
        double visibleFraction,
        double receivedPower,
        double snr,
        double roundTripSeconds,
        double confidence,
        int occlusionRaysUsed,
        double reflectedPower,
        double reflectedRange,
        int reflectionOrder,
        boolean decoy,
        boolean clutterMasked,
        double signedAzimuthRadians,
        double signedElevationRadians,
        List<ExtentCell> extentCells,
        RadarTargetAttributes attributes,
        double jammingPower,
        boolean jammed,
        double rangeGatePullMeters,
        double velocityGatePullMetersPerSecond,
        HullExtent hullExtent
) {
    public RadarEcho(
            String targetId,
            double geometricRange,
            double measuredRange,
            double angleErrorRadians,
            double radialVelocity,
            double dopplerHz,
            double effectiveCrossSection,
            double visibleFraction,
            double receivedPower,
            double snr,
            double roundTripSeconds,
            double confidence,
            int occlusionRaysUsed,
            double reflectedPower,
            double reflectedRange,
            int reflectionOrder,
            boolean decoy,
            boolean clutterMasked
    ) {
        this(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds, confidence, occlusionRaysUsed,
                reflectedPower, reflectedRange, reflectionOrder, decoy, clutterMasked,
                0.0, 0.0, List.of(),
                RadarTargetAttributes.UNKNOWN, 0.0, false, 0.0, 0.0, null
        );
    }

    public RadarEcho(
            String targetId,
            double geometricRange,
            double measuredRange,
            double angleErrorRadians,
            double radialVelocity,
            double dopplerHz,
            double effectiveCrossSection,
            double visibleFraction,
            double receivedPower,
            double snr,
            double roundTripSeconds,
            double confidence,
            int occlusionRaysUsed
    ) {
        this(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds, confidence, occlusionRaysUsed,
                0.0, Double.NaN, 1, false, false, 0.0, 0.0, List.of(),
                RadarTargetAttributes.UNKNOWN, 0.0, false, 0.0, 0.0, null
        );
    }

    public RadarEcho(
            String targetId,
            double geometricRange,
            double measuredRange,
            double angleErrorRadians,
            double radialVelocity,
            double dopplerHz,
            double effectiveCrossSection,
            double visibleFraction,
            double receivedPower,
            double snr,
            double roundTripSeconds,
            double confidence,
            int occlusionRaysUsed,
            double reflectedPower,
            double reflectedRange,
            int reflectionOrder
    ) {
        this(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds, confidence, occlusionRaysUsed,
                reflectedPower, reflectedRange, reflectionOrder, false, false, 0.0, 0.0,
                List.of(),
                RadarTargetAttributes.UNKNOWN, 0.0, false, 0.0, 0.0, null
        );
    }

    public RadarEcho(
            String targetId,
            double geometricRange,
            double measuredRange,
            double angleErrorRadians,
            double radialVelocity,
            double dopplerHz,
            double effectiveCrossSection,
            double visibleFraction,
            double receivedPower,
            double snr,
            double roundTripSeconds,
            double confidence,
            int occlusionRaysUsed,
            double reflectedPower,
            double reflectedRange,
            int reflectionOrder,
            boolean decoy,
            boolean clutterMasked,
            double signedAzimuthRadians,
            double signedElevationRadians,
            List<ExtentCell> extentCells,
            RadarTargetAttributes attributes
    ) {
        this(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds, confidence, occlusionRaysUsed,
                reflectedPower, reflectedRange, reflectionOrder,
                decoy, clutterMasked, signedAzimuthRadians, signedElevationRadians,
                extentCells,
                attributes == null ? RadarTargetAttributes.UNKNOWN : attributes,
                0.0, false, 0.0, 0.0, null
        );
    }

    public RadarEcho {
        Objects.requireNonNull(targetId, "targetId");
        geometricRange = finiteNonNegative(geometricRange);
        if (Double.isFinite(measuredRange)) {
            measuredRange = Math.max(0.0, measuredRange);
        }
        angleErrorRadians = finiteNonNegative(angleErrorRadians);
        effectiveCrossSection = finiteNonNegative(effectiveCrossSection);
        visibleFraction = clamp01(visibleFraction);
        receivedPower = finiteNonNegative(receivedPower);
        snr = finiteNonNegative(snr);
        roundTripSeconds = finiteNonNegative(roundTripSeconds);
        confidence = clamp01(confidence);
        occlusionRaysUsed = Math.max(0, occlusionRaysUsed);
        reflectedPower = finiteNonNegative(reflectedPower);
        if (Double.isFinite(reflectedRange)) {
            reflectedRange = Math.max(0.0, reflectedRange);
        }
        reflectionOrder = Math.max(1, Math.min(RadarReflectionTracer.MAX_REFLECTION_ORDER, reflectionOrder));
        if (reflectedPower <= 0.0 || reflectionOrder < RadarReflectionTracer.MAX_REFLECTION_ORDER) {
            reflectedPower = 0.0;
            reflectedRange = Double.NaN;
            reflectionOrder = 1;
        }
        reflectedPower = Math.min(reflectedPower, receivedPower);
        signedAzimuthRadians = finiteOrZero(signedAzimuthRadians);
        signedElevationRadians = finiteOrZero(signedElevationRadians);
        extentCells = extentCells == null ? List.of() : List.copyOf(extentCells);
        attributes = attributes == null ? RadarTargetAttributes.UNKNOWN : attributes;
        jammingPower = finiteNonNegative(jammingPower);
        rangeGatePullMeters = finiteNonNegative(rangeGatePullMeters);
        velocityGatePullMetersPerSecond = finiteNonNegative(velocityGatePullMetersPerSecond);
        if (hullExtent != null && !hullExtent.valid()) {
            hullExtent = null;
        }
    }

    public RadarEcho withReceivedPowers(double power, double nextReflectedPower, double noisePower) {
        return withReceivedPowers(power, nextReflectedPower, noisePower, reflectedRange);
    }

    public RadarEcho withReceivedPowers(
            double power,
            double nextReflectedPower,
            double noisePower,
            double nextReflectedRange
    ) {
        return new RadarEcho(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                power, power / Math.max(1.0e-30, noisePower), roundTripSeconds,
                confidence, occlusionRaysUsed,
                nextReflectedPower, nextReflectedRange,
                nextReflectedPower > 0.0 ? RadarReflectionTracer.MAX_REFLECTION_ORDER : 1,
                decoy, clutterMasked, signedAzimuthRadians, signedElevationRadians,
                extentCells, attributes, jammingPower, jammed,
                rangeGatePullMeters, velocityGatePullMetersPerSecond, hullExtent
        );
    }

    public RadarEcho withClutterMasked(boolean masked) {
        return masked == clutterMasked
                ? this
                : new RadarEcho(
                        targetId, geometricRange, measuredRange, angleErrorRadians,
                        radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                        receivedPower, snr, roundTripSeconds,
                        confidence, occlusionRaysUsed,
                        reflectedPower, reflectedRange, reflectionOrder,
                        decoy, masked, signedAzimuthRadians, signedElevationRadians,
                        extentCells, attributes, jammingPower, jammed,
                        rangeGatePullMeters, velocityGatePullMetersPerSecond, hullExtent
                );
    }

    public RadarEcho withExtentCells(List<ExtentCell> cells, boolean masked) {
        return new RadarEcho(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds,
                confidence, occlusionRaysUsed,
                reflectedPower, reflectedRange, reflectionOrder,
                decoy, masked, signedAzimuthRadians, signedElevationRadians,
                cells, attributes, jammingPower, jammed,
                rangeGatePullMeters, velocityGatePullMetersPerSecond, hullExtent
        );
    }

    /** Attaches the whole-hull display outline; see {@link HullExtent}. */
    public RadarEcho withHullExtent(HullExtent extent) {
        return new RadarEcho(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds,
                confidence, occlusionRaysUsed,
                reflectedPower, reflectedRange, reflectionOrder,
                decoy, clutterMasked, signedAzimuthRadians, signedElevationRadians,
                extentCells, attributes, jammingPower, jammed,
                rangeGatePullMeters, velocityGatePullMetersPerSecond, extent
        );
    }

    public RadarEcho withJamming(
            double nextJammingPower,
            boolean nextJammed,
            double nextRangeGatePullMeters,
            double nextVelocityGatePullMetersPerSecond
    ) {
        return new RadarEcho(
                targetId, geometricRange, measuredRange, angleErrorRadians,
                radialVelocity, dopplerHz, effectiveCrossSection, visibleFraction,
                receivedPower, snr, roundTripSeconds,
                confidence, occlusionRaysUsed,
                reflectedPower, reflectedRange, reflectionOrder,
                decoy, clutterMasked, signedAzimuthRadians, signedElevationRadians,
                extentCells, attributes,
                nextJammingPower, nextJammed,
                nextRangeGatePullMeters, nextVelocityGatePullMetersPerSecond, hullExtent
        );
    }

    public double directPower() {
        return Math.max(0.0, receivedPower - reflectedPower);
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    /**
     * Whole-hull display outline of the target, independent of which parts the current beam
     * happens to illuminate.
     *
     * <p>The extent cells only cover the surface patches that returned power in this dwell,
     * so a sweep crossing a long ship grows their angular span cell by cell. Drawing that
     * directly made the display line unfold from left to right instead of appearing as one
     * ship-shaped element. This outline is therefore measured from the target's full
     * scatter geometry (every candidate cell, illuminated or not) and is what the display
     * layer uses for the drawn line, while power, SNR and range still come from the
     * illuminated cells only.</p>
     */
    public record HullExtent(
            double azimuthMinRadians,
            double azimuthMaxRadians,
            double elevationMinRadians,
            double elevationMaxRadians,
            double rangeMinMeters,
            double rangeMaxMeters,
            int cellCount
    ) {
        public HullExtent {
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
            if (rangeMaxMeters < rangeMinMeters) {
                double swap = rangeMaxMeters;
                rangeMaxMeters = rangeMinMeters;
                rangeMinMeters = swap;
            }
            cellCount = Math.max(0, cellCount);
        }

        /** True when every bound is finite and the near edge is a positive range. */
        public boolean valid() {
            return Double.isFinite(azimuthMinRadians) && Double.isFinite(azimuthMaxRadians)
                    && Double.isFinite(elevationMinRadians)
                    && Double.isFinite(elevationMaxRadians)
                    && Double.isFinite(rangeMinMeters) && Double.isFinite(rangeMaxMeters)
                    && rangeMinMeters > 0.0;
        }

        public double azimuthWidthRadians() {
            return azimuthMaxRadians - azimuthMinRadians;
        }
    }

    /**
     * One resolved return from a visible surface patch or corner scatterer of an extended
     * target. The echo keeps its own range/azimuth/elevation so the PPI field can paint the
     * ship as a streak across its real extent instead of a single centroid point, and clutter
     * masking can compare each cell against the clutter floor of its own range/azimuth cell.
     */
    public record ExtentCell(
            double azimuthRadians,
            double elevationRadians,
            double rangeMeters,
            double power,
            double directPower,
            double reflectedPower,
            double reflectedRangeMeters,
            boolean clutterMasked
    ) {
        public ExtentCell(
                double azimuthRadians,
                double elevationRadians,
                double rangeMeters,
                double power
        ) {
            this(
                    azimuthRadians, elevationRadians, rangeMeters,
                    power, power, 0.0, Double.NaN, false
            );
        }

        public ExtentCell {
            azimuthRadians = finiteOrZero(azimuthRadians);
            elevationRadians = finiteOrZero(elevationRadians);
            rangeMeters = finiteNonNegative(rangeMeters);
            power = finiteNonNegative(power);
            directPower = Math.min(power, finiteNonNegative(directPower));
            reflectedPower = Math.min(power, finiteNonNegative(reflectedPower));
            if (directPower + reflectedPower > power && directPower + reflectedPower > 0.0) {
                double scale = power / (directPower + reflectedPower);
                directPower *= scale;
                reflectedPower *= scale;
            }
            if (!Double.isFinite(reflectedRangeMeters) || reflectedPower <= 0.0) {
                reflectedRangeMeters = Double.NaN;
                reflectedPower = 0.0;
            } else {
                reflectedRangeMeters = Math.max(0.0, reflectedRangeMeters);
            }
        }

        public ExtentCell withClutterMasked(boolean masked) {
            return masked == clutterMasked
                    ? this
                    : new ExtentCell(
                            azimuthRadians, elevationRadians, rangeMeters,
                            power, directPower, reflectedPower, reflectedRangeMeters,
                            masked
                    );
        }
    }
}
