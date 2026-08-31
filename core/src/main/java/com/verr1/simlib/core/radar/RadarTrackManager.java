package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight, entity-ID based radar track memory for medium-fidelity gameplay.
 * It deliberately does not perform plot association: the game entity ID is the
 * association key, while scan cadence, measurement smoothing and coast time still
 * constrain what consumers may use.
 */
public final class RadarTrackManager {
    private static final double MEASUREMENT_ALPHA = 0.72;

    private final Map<String, Map<String, Entry>> tracksByRadar = new ConcurrentHashMap<>();

    public List<RadarTrack> update(
            String radarId,
            long timestampNanos,
            double azimuthOffsetRadians,
            RadarQueryResult result,
            long coastNanos
    ) {
        return update(
                radarId, timestampNanos, azimuthOffsetRadians, result, coastNanos,
                0.0, 0.0, TrackGate.disabled()
        );
    }

    /**
     * Updates tracks with acquisition/maintenance hysteresis. A new entity must
     * clear {@code acquireSnr}; an existing entity only has to clear
     * {@code maintainSnr}. Returns below the maintenance threshold are treated as
     * missed scans so the track enters continuous coast decay.
     */
    public List<RadarTrack> update(
            String radarId,
            long timestampNanos,
            double azimuthOffsetRadians,
            RadarQueryResult result,
            long coastNanos,
            double acquireSnr,
            double maintainSnr
    ) {
        return update(
                radarId, timestampNanos, azimuthOffsetRadians, result, coastNanos,
                acquireSnr, maintainSnr, TrackGate.disabled()
        );
    }

    /**
     * Same as {@link #update(String, long, double, RadarQueryResult, long, double, double)}
     * plus a measurement gate. A new return that jumps more than one resolved cell from the
     * existing track is treated as a missed scan instead of snapping the lock to the new
     * plot; the old track enters coast and may be refreshed on the next in-gate return.
     */
    public List<RadarTrack> update(
            String radarId,
            long timestampNanos,
            double azimuthOffsetRadians,
            RadarQueryResult result,
            long coastNanos,
            double acquireSnr,
            double maintainSnr,
            TrackGate gate
    ) {
        Objects.requireNonNull(radarId, "radarId");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(gate, "gate");
        long now = timestampNanos;
        long hold = Math.max(0L, coastNanos);
        double azimuthOffset = Double.isFinite(azimuthOffsetRadians) ? azimuthOffsetRadians : 0.0;

        synchronized (tracksByRadar) {
            Map<String, Entry> entries = tracksByRadar.computeIfAbsent(
                    radarId, ignored -> new LinkedHashMap<>()
            );
            double acquireThreshold = finiteNonNegative(acquireSnr);
            double maintainThreshold = finiteNonNegative(maintainSnr);
            Map<String, RadarDetection> observed = strongestTargetDetections(
                    result.detections(), entries, acquireThreshold, maintainThreshold
            );
            Map<String, RadarDetection> accepted = gateMeasurements(
                    entries, observed, azimuthOffset, now, gate
            );
            for (RadarDetection detection : accepted.values()) {
                String targetId = detection.sourceId();
                double azimuth = wrapAngle(azimuthOffset + detection.signedAzimuthRadians());
                Entry previous = entries.get(targetId);
                entries.put(targetId, previous == null
                        ? Entry.from(detection, azimuth, now)
                        : previous.update(detection, azimuth, now));
            }

            entries.entrySet().removeIf(entry -> elapsed(now, entry.getValue().lastSeenNanos) > hold);
            if (entries.isEmpty()) {
                tracksByRadar.remove(radarId);
                return List.of();
            }

            List<RadarTrack> tracks = new ArrayList<>(entries.size());
            for (Entry entry : entries.values()) {
                long age = elapsed(now, entry.lastSeenNanos);
                boolean coasting = !accepted.containsKey(entry.targetId);
                double coastFraction = coasting && hold > 0L
                        ? Math.max(0.0, 1.0 - age / (double) hold)
                        : 1.0;
                tracks.add(new RadarTrack(
                        radarId,
                        entry.targetId,
                        entry.kind,
                        entry.measuredRange,
                        entry.radialVelocity,
                        entry.signedAzimuthRadians,
                        entry.signedElevationRadians,
                        entry.snr * coastFraction,
                        entry.confidence * coastFraction,
                        entry.lastSeenNanos,
                        age,
                        coasting,
                        entry.attributes
                ));
            }
            tracks.sort(Comparator.comparing(RadarTrack::coasting)
                    .thenComparing(Comparator.comparingDouble(RadarTrack::snr).reversed())
                    .thenComparing(RadarTrack::targetId));
            return List.copyOf(tracks);
        }
    }

    private static Map<String, RadarDetection> gateMeasurements(
            Map<String, Entry> entries,
            Map<String, RadarDetection> observed,
            double azimuthOffset,
            long now,
            TrackGate gate
    ) {
        Map<String, RadarDetection> accepted = new LinkedHashMap<>();
        for (RadarDetection detection : observed.values()) {
            Entry previous = entries.get(detection.sourceId());
            if (previous == null || withinGate(previous, detection, azimuthOffset, now, gate)) {
                accepted.put(detection.sourceId(), detection);
            }
        }
        return accepted;
    }

    private static boolean withinGate(
            Entry previous,
            RadarDetection detection,
            double azimuthOffset,
            long now,
            TrackGate gate
    ) {
        double candidateAzimuth = wrapAngle(azimuthOffset + detection.signedAzimuthRadians());
        double azimuthDelta = Math.abs(wrapAngle(candidateAzimuth - previous.signedAzimuthRadians));
        if (azimuthDelta > gate.azimuthRadians()) {
            return false;
        }
        double elevationDelta = Math.abs(wrapAngle(
                detection.signedElevationRadians() - previous.signedElevationRadians
        ));
        if (elevationDelta > gate.elevationRadians()) {
            return false;
        }
        if (Double.isFinite(previous.measuredRange)
                && Double.isFinite(detection.measuredRange())
                && Double.isFinite(gate.rangeMeters())
                && gate.rangeMeters() > 0.0) {
            double elapsedSeconds = Math.max(0.0, elapsed(now, previous.lastSeenNanos) * 1.0e-9);
            double motionTolerance = Math.abs(previous.radialVelocity) * elapsedSeconds * 1.5;
            double rangeTolerance = Math.max(gate.rangeMeters(), motionTolerance + gate.rangeMeters());
            if (Math.abs(detection.measuredRange() - previous.measuredRange) > rangeTolerance) {
                return false;
            }
        }
        return true;
    }

    public void clear() {
        tracksByRadar.clear();
    }

    private static Map<String, RadarDetection> strongestTargetDetections(
            List<RadarDetection> detections,
            Map<String, Entry> existing,
            double acquireSnr,
            double maintainSnr
    ) {
        Map<String, RadarDetection> result = new LinkedHashMap<>();
        for (RadarDetection detection : detections) {
            if (detection.sourceId() == null
                    || (detection.kind() != RadarDetectionKind.DIRECT
                    && detection.kind() != RadarDetectionKind.DECOY)) {
                continue;
            }
            double threshold = existing.containsKey(detection.sourceId())
                    ? maintainSnr : acquireSnr;
            if (detection.snr() < threshold) {
                continue;
            }
            RadarDetection previous = result.get(detection.sourceId());
            if (previous == null || detection.snr() > previous.snr()) {
                result.put(detection.sourceId(), detection);
            }
        }
        return result;
    }

    private static double finiteNonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    private static long elapsed(long now, long then) {
        return now >= then ? now - then : 0L;
    }

    private static double blend(double previous, double current) {
        if (!Double.isFinite(current)) {
            return previous;
        }
        if (!Double.isFinite(previous)) {
            return current;
        }
        return previous + MEASUREMENT_ALPHA * (current - previous);
    }

    private static double blendAngle(double previous, double current) {
        return wrapAngle(previous + MEASUREMENT_ALPHA * wrapAngle(current - previous));
    }

    private static double wrapAngle(double value) {
        return Math.atan2(Math.sin(value), Math.cos(value));
    }

    /**
     * One resolved-cell measurement gate for a track. Non-finite or zero values disable the
     * corresponding axis; {@code rangeMeters} may be widened by the previous radial velocity
     * times the elapsed time so fast legitimate closing targets are not rejected.
     */
    public record TrackGate(
            double azimuthRadians,
            double elevationRadians,
            double rangeMeters
    ) {
        public TrackGate {
            azimuthRadians = nonNegative(azimuthRadians);
            elevationRadians = nonNegative(elevationRadians);
            rangeMeters = nonNegative(rangeMeters);
        }

        static TrackGate disabled() {
            return new TrackGate(
                    Double.POSITIVE_INFINITY,
                    Double.POSITIVE_INFINITY,
                    Double.POSITIVE_INFINITY
            );
        }

        private static double nonNegative(double value) {
            return Double.isFinite(value) ? Math.max(0.0, value) : Double.POSITIVE_INFINITY;
        }
    }

    private record Entry(
            String targetId,
            RadarDetectionKind kind,
            double measuredRange,
            double radialVelocity,
            double signedAzimuthRadians,
            double signedElevationRadians,
            double snr,
            double confidence,
            long lastSeenNanos,
            RadarTargetAttributes attributes
    ) {
        static Entry from(RadarDetection detection, double azimuth, long now) {
            return new Entry(
                    detection.sourceId(), detection.kind(), detection.measuredRange(),
                    detection.radialVelocity(), azimuth, detection.signedElevationRadians(),
                    detection.snr(), detection.confidence(), now,
                    detection.attributes()
            );
        }

        Entry update(RadarDetection detection, double azimuth, long now) {
            return new Entry(
                    targetId,
                    detection.kind(),
                    blend(measuredRange, detection.measuredRange()),
                    blend(radialVelocity, detection.radialVelocity()),
                    blendAngle(signedAzimuthRadians, azimuth),
                    blendAngle(signedElevationRadians, detection.signedElevationRadians()),
                    blend(snr, detection.snr()),
                    blend(confidence, detection.confidence()),
                    now,
                    detection.attributes()
            );
        }
    }
}
