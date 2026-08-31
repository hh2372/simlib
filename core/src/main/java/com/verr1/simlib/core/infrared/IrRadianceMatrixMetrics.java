package com.verr1.simlib.core.infrared;

import java.util.Objects;

public record IrRadianceMatrixMetrics(
        int width,
        int height,
        double totalWeight,
        float peakRadiance,
        boolean hasCentroid,
        double centroidU,
        double centroidV,
        double centroidPixelX,
        double centroidPixelY,
        double centerPixelX,
        double centerPixelY,
        double centroidCenterDistancePixels,
        double centroidNormalizedOffsetX,
        double centroidNormalizedOffsetY,
        double centroidOffAxisAngleRadians,
        double centroidOffAxisAngleDegrees
) {
    private static final double NO_VALUE = -1.0;

    public static IrRadianceMatrixMetrics analyze(int width, int height, float[] radiance) {
        return analyze(width, height, radiance, NO_VALUE);
    }

    public static IrRadianceMatrixMetrics analyzeWithFovDegrees(
            int width, int height, float[] radiance, double fovDegrees
    ) {
        if (!Double.isFinite(fovDegrees) || fovDegrees <= 0.0 || fovDegrees >= 180.0) {
            throw new IllegalArgumentException("fovDegrees must be finite and in (0, 180)");
        }
        return analyzeWithHalfAngleRadians(
                width, height, radiance, Math.toRadians(fovDegrees * 0.5)
        );
    }

    public static IrRadianceMatrixMetrics analyzeWithHalfAngleRadians(
            int width, int height, float[] radiance, double halfAngleRadians
    ) {
        if (!Double.isFinite(halfAngleRadians)
                || halfAngleRadians <= 0.0 || halfAngleRadians >= Math.PI * 0.5) {
            throw new IllegalArgumentException(
                    "halfAngleRadians must be finite and in (0, PI/2)"
            );
        }
        return analyze(width, height, radiance, halfAngleRadians);
    }

    private static IrRadianceMatrixMetrics analyze(
            int width, int height, float[] radiance, double halfAngleRadians
    ) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("radiance matrix dimensions must be positive");
        }
        Objects.requireNonNull(radiance, "radiance");
        if (radiance.length != width * height) {
            throw new IllegalArgumentException("radiance length must equal width * height");
        }

        double weight = 0.0;
        double weightedU = 0.0;
        double weightedV = 0.0;
        float peak = 0.0f;
        for (int v = 0; v < height; v++) {
            for (int u = 0; u < width; u++) {
                float value = radiance[v * width + u];
                if (value <= 0.0f || !Float.isFinite(value)) {
                    continue;
                }
                weight += value;
                weightedU += value * ((u + 0.5) / width);
                weightedV += value * ((v + 0.5) / height);
                peak = Math.max(peak, value);
            }
        }

        double centerX = width * 0.5;
        double centerY = height * 0.5;
        if (weight <= 0.0) {
            return new IrRadianceMatrixMetrics(
                    width, height, 0.0, 0.0f, false,
                    NO_VALUE, NO_VALUE, NO_VALUE, NO_VALUE,
                    centerX, centerY, NO_VALUE, NO_VALUE, NO_VALUE, NO_VALUE, NO_VALUE
            );
        }

        double centroidU = weightedU / weight;
        double centroidV = weightedV / weight;
        double pixelX = centroidU * width;
        double pixelY = centroidV * height;
        double dx = pixelX - centerX;
        double dy = pixelY - centerY;
        double distancePixels = Math.sqrt(dx * dx + dy * dy);
        double normalizedX = centroidU * 2.0 - 1.0;
        double normalizedY = 1.0 - centroidV * 2.0;
        double angleRadians = NO_VALUE;
        double angleDegrees = NO_VALUE;
        if (halfAngleRadians > 0.0) {
            double tanHalfAngle = Math.tan(halfAngleRadians);
            double rayX = normalizedX * tanHalfAngle;
            double rayY = normalizedY * tanHalfAngle;
            angleRadians = Math.atan(Math.sqrt(rayX * rayX + rayY * rayY));
            angleDegrees = Math.toDegrees(angleRadians);
        }

        return new IrRadianceMatrixMetrics(
                width, height, weight, peak, true,
                centroidU, centroidV, pixelX, pixelY,
                centerX, centerY, distancePixels, normalizedX, normalizedY,
                angleRadians, angleDegrees
        );
    }
}
