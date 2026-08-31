package com.verr1.simlib.core.infrared;


import com.verr1.simlib.core.sensor.SensorMeasurementQuality;
import java.util.Arrays;
import java.util.Objects;

public record IrSeekerFrameResult(
        String seekerId,
        int width,
        int height,
        float[] radiance,
        float totalRadiance,
        float peakRadiance,
        int targetsConsidered,
        int samplesProjected,
        int occlusionRaysUsed,
        long worldVersion,
        long terrainVersion,
        long dynamicVersion,
        IrSeekerFrameDiagnostics diagnostics,
        IrFrameTiming timing,
        float[] background,
        float detectorNoise,
        IrBand band,
        SensorMeasurementQuality quality
) {
    public IrSeekerFrameResult(
            String seekerId,
            int width,
            int height,
            float[] radiance,
            float totalRadiance,
            float peakRadiance,
            int targetsConsidered,
            int samplesProjected,
            int occlusionRaysUsed,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion
    ) {
        this(
                seekerId,
                width,
                height,
                radiance,
                totalRadiance,
                peakRadiance,
                targetsConsidered,
                samplesProjected,
                occlusionRaysUsed,
                worldVersion,
                terrainVersion,
                dynamicVersion,
                IrSeekerFrameDiagnostics.empty(),
                IrFrameTiming.empty(),
                new float[width * height], 0.0f, IrBand.LWIR,
                SensorMeasurementQuality.legacy(occlusionRaysUsed)
        );
    }

    public IrSeekerFrameResult(
            String seekerId,
            int width,
            int height,
            float[] radiance,
            float totalRadiance,
            float peakRadiance,
            int targetsConsidered,
            int samplesProjected,
            int occlusionRaysUsed,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            IrSeekerFrameDiagnostics diagnostics
    ) {
        this(
                seekerId, width, height, radiance, totalRadiance, peakRadiance,
                targetsConsidered, samplesProjected, occlusionRaysUsed,
                worldVersion, terrainVersion, dynamicVersion,
                diagnostics, IrFrameTiming.empty(),
                new float[width * height], 0.0f, IrBand.LWIR,
                SensorMeasurementQuality.legacy(occlusionRaysUsed)
        );
    }

    public IrSeekerFrameResult(
            String seekerId,
            int width,
            int height,
            float[] radiance,
            float totalRadiance,
            float peakRadiance,
            int targetsConsidered,
            int samplesProjected,
            int occlusionRaysUsed,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            IrSeekerFrameDiagnostics diagnostics,
            IrFrameTiming timing
    ) {
        this(
                seekerId, width, height, radiance, totalRadiance, peakRadiance,
                targetsConsidered, samplesProjected, occlusionRaysUsed,
                worldVersion, terrainVersion, dynamicVersion,
                diagnostics, timing,
                new float[width * height], 0.0f, IrBand.LWIR,
                SensorMeasurementQuality.legacy(occlusionRaysUsed)
        );
    }

    public IrSeekerFrameResult(
            String seekerId,
            int width,
            int height,
            float[] radiance,
            float totalRadiance,
            float peakRadiance,
            int targetsConsidered,
            int samplesProjected,
            int occlusionRaysUsed,
            long worldVersion,
            long terrainVersion,
            long dynamicVersion,
            IrSeekerFrameDiagnostics diagnostics,
            IrFrameTiming timing,
            SensorMeasurementQuality quality
    ) {
        this(
                seekerId, width, height, radiance, totalRadiance, peakRadiance,
                targetsConsidered, samplesProjected, occlusionRaysUsed,
                worldVersion, terrainVersion, dynamicVersion,
                diagnostics, timing,
                new float[width * height], 0.0f, IrBand.LWIR, quality
        );
    }

    public IrSeekerFrameResult {
        Objects.requireNonNull(seekerId, "seekerId");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("frame dimensions must be positive");
        }
        radiance = Arrays.copyOf(
                Objects.requireNonNull(radiance, "radiance"), width * height
        );
        background = Arrays.copyOf(
                background == null ? new float[width * height] : background,
                width * height
        );
        detectorNoise = Float.isFinite(detectorNoise) ? Math.max(0.0f, detectorNoise) : 0.0f;
        band = band == null ? IrBand.LWIR : band;
        totalRadiance = Math.max(0.0f, totalRadiance);
        peakRadiance = Math.max(0.0f, peakRadiance);
        targetsConsidered = Math.max(0, targetsConsidered);
        samplesProjected = Math.max(0, samplesProjected);
        occlusionRaysUsed = Math.max(0, occlusionRaysUsed);
        diagnostics = diagnostics == null ? IrSeekerFrameDiagnostics.empty() : diagnostics;
        timing = timing == null ? IrFrameTiming.empty() : timing;
        quality = quality == null ? SensorMeasurementQuality.legacy(occlusionRaysUsed) : quality;
    }

    public IrSeekerFrameResult withTiming(IrFrameTiming nextTiming) {
        return new IrSeekerFrameResult(
                seekerId, width, height, radiance, totalRadiance, peakRadiance,
                targetsConsidered, samplesProjected, occlusionRaysUsed,
                worldVersion, terrainVersion, dynamicVersion, diagnostics, nextTiming,
                background, detectorNoise, band, quality
        );
    }

    public float radianceAt(int u, int v) {
        if (u < 0 || u >= width || v < 0 || v >= height) {
            throw new IndexOutOfBoundsException("IR frame pixel out of bounds: " + u + ", " + v);
        }
        return radiance[v * width + u];
    }

    public boolean hasCentroid() {
        return contrastMetrics().hasCentroid();
    }

    public double centroidU() {
        return contrastMetrics().centroidU();
    }

    public double centroidV() {
        return contrastMetrics().centroidV();
    }

    public double centroidPixelX() {
        return contrastMetrics().centroidPixelX();
    }

    public double centroidPixelY() {
        return contrastMetrics().centroidPixelY();
    }

    public double centroidCenterDistancePixels() {
        return contrastMetrics().centroidCenterDistancePixels();
    }

    public double centroidOffAxisAngleRadians(double halfAngleRadians) {
        return contrastMetrics(halfAngleRadians).centroidOffAxisAngleRadians();
    }

    public double centroidOffAxisAngleDegrees(double halfAngleRadians) {
        return contrastMetrics(halfAngleRadians).centroidOffAxisAngleDegrees();
    }

    public IrRadianceMatrixMetrics radianceMetrics() {
        return IrRadianceMatrixMetrics.analyze(width, height, radiance);
    }

    public IrRadianceMatrixMetrics radianceMetrics(double halfAngleRadians) {
        return IrRadianceMatrixMetrics.analyzeWithHalfAngleRadians(
                width, height, radiance, halfAngleRadians
        );
    }

    /** Target metrics over received contrast; uniform terrain, sky and detector noise are excluded. */
    public IrRadianceMatrixMetrics contrastMetrics() {
        return IrRadianceMatrixMetrics.analyze(width, height, contrastRadiance());
    }

    public IrRadianceMatrixMetrics contrastMetrics(double halfAngleRadians) {
        return IrRadianceMatrixMetrics.analyzeWithHalfAngleRadians(
                width, height, contrastRadiance(), halfAngleRadians
        );
    }

    public float[] contrastRadiance() {
        float[] contrast = new float[radiance.length];
        for (int index = 0; index < contrast.length; index++) {
            contrast[index] = Math.max(0.0f, radiance[index] - background[index]);
        }
        return contrast;
    }
}
