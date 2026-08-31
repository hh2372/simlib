package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * World-coordinate memory for radar targets. Every radar controller and future library
 * module can share one instance: targets are remembered as absolute pose samples so a
 * maneuver or a short illumination gap does not make the radar forget where the target was.
 */
public final class RadarTargetMemory {
    private static final int MAX_SAMPLES = 64;
    private static final long WORLD_TRACK_COAST_NANOS = 2_000_000_000L;
    /** Tracks are dropped after this long without a new observation. */
    private static final long TRACK_RETENTION_NANOS = 60_000_000_000L;

    private final Map<String, Track> tracks = new ConcurrentHashMap<>();

    public void remember(RadarTargetState state, long timestampNanos) {
        observe("memory", state, timestampNanos);
    }

    public RadarWorldTrack observe(
            String radarId,
            RadarTargetState state,
            long timestampNanos
    ) {
        Objects.requireNonNull(state, "state");
        Track track = tracks.computeIfAbsent(state.targetId(), ignored -> new Track());
        return track.observe(radarId, state, timestampNanos);
    }

    public Optional<RadarWorldTrack> worldTrack(String targetId) {
        return worldTrack(targetId, System.nanoTime());
    }

    /** Logical-clock variant: coasting is judged against {@code nowNanos}, not the wall clock. */
    public Optional<RadarWorldTrack> worldTrack(String targetId, long nowNanos) {
        Track track = targetId == null ? null : tracks.get(targetId);
        return track == null ? Optional.empty() : Optional.of(track.worldTrack(nowNanos));
    }

    public java.util.List<RadarWorldTrack> worldTracks() {
        java.util.List<RadarWorldTrack> result = new ArrayList<>(tracks.size());
        tracks.forEach((targetId, track) -> result.add(track.worldTrack()));
        result.sort(Comparator.comparing(RadarWorldTrack::targetId));
        return java.util.List.copyOf(result);
    }

    public RadarTrackHandoff handoff(
            String targetId,
            String sourceRadarId,
            String targetRadarId,
            long timestampNanos
    ) {
        Track track = targetId == null ? null : tracks.get(targetId);
        if (track == null) {
            return new RadarTrackHandoff(
                    targetId, sourceRadarId, targetRadarId,
                    RadarTrackHandoffStatus.REJECTED, timestampNanos, false
            );
        }
        return track.handoff(sourceRadarId, targetRadarId, timestampNanos);
    }

    public Optional<String> lastRadarId(String targetId) {
        Track track = targetId == null ? null : tracks.get(targetId);
        return track == null ? Optional.empty() : Optional.ofNullable(track.lastRadarId());
    }

    public Optional<RadarTargetState> predict(
            String targetId,
            long timestampNanos,
            long maxAgeNanos
    ) {
        Track track = targetId == null ? null : tracks.get(targetId);
        return track == null ? Optional.empty() : track.predict(timestampNanos, maxAgeNanos);
    }

    /**
     * Removes tracks whose newest sample is older than the retention window and returns how
     * many were dropped. This is the only growth guard; nothing else ever removes tracks.
     */
    public int pruneStale(long nowNanos) {
        int removed = 0;
        for (String targetId : tracks.keySet()) {
            Track track = tracks.get(targetId);
            if (track != null
                    && nowNanos - track.latestTimestampNanos() > TRACK_RETENTION_NANOS
                    && tracks.remove(targetId, track)) {
                removed++;
            }
        }
        return removed;
    }

    public void remove(String targetId) {
        if (targetId != null) {
            tracks.remove(targetId);
        }
    }

    public void clear() {
        tracks.clear();
    }

    private static final class Track {
        private final ArrayDeque<Sample> samples = new ArrayDeque<>(MAX_SAMPLES);
        private String lastRadarId;
        private long firstSeenNanos;

        synchronized RadarWorldTrack observe(
                String radarId,
                RadarTargetState state,
                long timestampNanos
        ) {
            rememberSamples(timestampNanos, state);
            if (firstSeenNanos == 0L) {
                firstSeenNanos = timestampNanos;
            }
            if (radarId != null && !radarId.isBlank()) {
                lastRadarId = radarId;
            }
            return worldTrack();
        }

        synchronized void remember(long timestampNanos, RadarTargetState state) {
            rememberSamples(timestampNanos, state);
            if (firstSeenNanos == 0L) {
                firstSeenNanos = timestampNanos;
            }
        }

        private void rememberSamples(long timestampNanos, RadarTargetState state) {
            Sample last = samples.peekLast();
            if (last != null && timestampNanos <= last.timestampNanos()) {
                if (timestampNanos == last.timestampNanos()) {
                    samples.removeLast();
                } else {
                    return;
                }
            }
            samples.addLast(new Sample(timestampNanos, state));
            while (samples.size() > MAX_SAMPLES) {
                samples.removeFirst();
            }
        }

        synchronized Optional<RadarTargetState> predict(long timestampNanos, long maxAgeNanos) {
            Sample latest = samples.peekLast();
            if (latest == null) {
                return Optional.empty();
            }
            long age = Math.max(0L, timestampNanos - latest.timestampNanos());
            if (Double.isFinite(maxAgeNanos) && maxAgeNanos >= 0L && age > maxAgeNanos) {
                return Optional.empty();
            }
            if (age == 0L) {
                return Optional.of(latest.state());
            }
            RadarTargetState state = latest.state();
            double seconds = age * 1.0e-9;
            Vec3d predicted = new Vec3d(
                    state.position().x() + state.velocity().x() * seconds,
                    state.position().y() + state.velocity().y() * seconds,
                    state.position().z() + state.velocity().z() * seconds
            );
            return Optional.of(new RadarTargetState(
                    state.targetId(), predicted, state.velocity(),
                    state.boundingRadius(), state.radarCrossSection(), state.decoy(),
                    state.attributes()
            ));
        }

        synchronized RadarWorldTrack worldTrack() {
            return worldTrack(System.nanoTime());
        }

        synchronized RadarWorldTrack worldTrack(long nowNanos) {
            Sample latest = samples.peekLast();
            if (latest == null) {
                return new RadarWorldTrack(
                        "", Vec3d.ZERO, Vec3d.ZERO,
                        RadarTargetAttributes.UNKNOWN, lastRadarId,
                        firstSeenNanos, 0L, 0.0, true
                );
            }
            long age = Math.max(0L, latest.timestampNanos() - firstSeenNanos);
            boolean coasting = nowNanos - latest.timestampNanos() > WORLD_TRACK_COAST_NANOS;
            double confidence = coasting ? 0.4 : 0.95;
            return new RadarWorldTrack(
                    latest.state().targetId(),
                    latest.state().position(),
                    latest.state().velocity(),
                    latest.state().attributes(),
                    lastRadarId,
                    firstSeenNanos,
                    latest.timestampNanos(),
                    confidence,
                    coasting
            );
        }

        synchronized long latestTimestampNanos() {
            Sample latest = samples.peekLast();
            return latest == null ? Long.MIN_VALUE : latest.timestampNanos();
        }

        synchronized RadarTrackHandoff handoff(
                String sourceRadarId,
                String targetRadarId,
                long timestampNanos
        ) {
            if (samples.isEmpty()) {
                return new RadarTrackHandoff(
                        lastRadarId == null ? "" : lastRadarId,
                        sourceRadarId, targetRadarId,
                        RadarTrackHandoffStatus.REJECTED, timestampNanos, false
                );
            }
            if (lastRadarId == null || sourceRadarId == null
                    || sourceRadarId.equals(targetRadarId)) {
                if (targetRadarId != null && !targetRadarId.isBlank()) {
                    lastRadarId = targetRadarId;
                }
                return new RadarTrackHandoff(
                        samples.peekLast().state().targetId(),
                        sourceRadarId, targetRadarId,
                        RadarTrackHandoffStatus.ACTIVE, timestampNanos, true
                );
            }
            lastRadarId = targetRadarId;
            return new RadarTrackHandoff(
                    samples.peekLast().state().targetId(),
                    sourceRadarId, targetRadarId,
                    RadarTrackHandoffStatus.COMPLETE, timestampNanos, true
            );
        }

        synchronized String lastRadarId() {
            return lastRadarId;
        }
    }

    private record Sample(long timestampNanos, RadarTargetState state) {
    }
}
