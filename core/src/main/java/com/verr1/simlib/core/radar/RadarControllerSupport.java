package com.verr1.simlib.core.radar;

import java.util.Comparator;

final class RadarControllerSupport {
    private static final double TRACK_ALPHA = 0.72;

    private RadarControllerSupport() {
    }

    static RadarDetection detectionFor(RadarQueryResult result, String targetId) {
        if (result == null || targetId == null) {
            return null;
        }
        return result.detections().stream()
                .filter(detection -> targetId.equals(detection.sourceId()))
                .filter(detection -> detection.kind() == RadarDetectionKind.DIRECT
                        || detection.kind() == RadarDetectionKind.DECOY)
                .max(Comparator.comparingDouble(RadarDetection::snr))
                .orElse(null);
    }

    static RadarTrack observedTrack(
            RadarPlatformState platform,
            RadarTargetState target,
            RadarDetection detection,
            RadarTrack previous
    ) {
        return observedTrack(
                platform, target, detection, previous,
                RadarReferenceFrame.of(platform.origin(), platform.forward(), platform.up())
        );
    }

    static RadarTrack observedTrack(
            RadarPlatformState platform,
            RadarTargetState target,
            RadarDetection detection,
            RadarTrack previous,
            RadarReferenceFrame referenceFrame
    ) {
        var referenceOffset = GameplayRadarMath.subtract(
                target.position(), referenceFrame.origin()
        );
        var referenceDirection = GameplayRadarMath.normalize(
                referenceOffset, referenceFrame.forward()
        );
        var referenceAngles = GameplayRadarMath.angles(
                referenceFrame.forward(), referenceFrame.up(), referenceDirection
        );
        double range = GameplayRadarMath.length(referenceOffset);
        RadarTrack measured = new RadarTrack(
                platform.radarId(), target.targetId(), detection.kind(),
                range, detection.radialVelocity(),
                referenceAngles.azimuth(), referenceAngles.elevation(),
                detection.snr(), detection.confidence(), platform.timestampNanos(), 0L, false,
                target.attributes()
        );
        return previous == null ? measured : blend(previous, measured);
    }

    static RadarTrack coast(RadarTrack previous, long now, long coastNanos) {
        if (previous == null) {
            return null;
        }
        long age = GameplayRadarMath.elapsed(now, previous.lastSeenNanos());
        if (age > coastNanos) {
            return null;
        }
        double fraction = coastNanos > 0L ? Math.max(0.0, 1.0 - age / (double) coastNanos) : 0.0;
        return new RadarTrack(
                previous.radarId(), previous.targetId(), previous.kind(),
                previous.measuredRange(), previous.radialVelocity(),
                previous.signedAzimuthRadians(), previous.signedElevationRadians(),
                previous.snr() * fraction, previous.confidence() * fraction,
                previous.lastSeenNanos(), age, true,
                previous.attributes()
        );
    }

    private static RadarTrack blend(RadarTrack previous, RadarTrack measured) {
        return new RadarTrack(
                measured.radarId(), measured.targetId(), measured.kind(),
                blend(previous.measuredRange(), measured.measuredRange()),
                blend(previous.radialVelocity(), measured.radialVelocity()),
                blendAngle(previous.signedAzimuthRadians(), measured.signedAzimuthRadians()),
                blendAngle(previous.signedElevationRadians(), measured.signedElevationRadians()),
                blend(previous.snr(), measured.snr()),
                blend(previous.confidence(), measured.confidence()),
                measured.lastSeenNanos(), 0L, false,
                measured.attributes()
        );
    }

    private static double blend(double previous, double measured) {
        if (!Double.isFinite(previous)) return measured;
        if (!Double.isFinite(measured)) return previous;
        return previous + TRACK_ALPHA * (measured - previous);
    }

    private static double blendAngle(double previous, double measured) {
        double delta = Math.atan2(Math.sin(measured - previous), Math.cos(measured - previous));
        double value = previous + TRACK_ALPHA * delta;
        return Math.atan2(Math.sin(value), Math.cos(value));
    }
}
