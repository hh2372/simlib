package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared single-target lock tracking core used by fire-control radars and active missile
 * seekers. It owns the radar update pacing, PPI residue, smoothed track, coast decay and
 * target prediction. Controllers keep only their controller-specific mode and output
 * semantics: fire control solves the launch lead, while an active seeker selects candidates
 * and computes guidance.
 */
final class SingleTargetTrackCore {
    private final GameplayRadarProfile profile;
    private final RadarPpiField ppiField;
    private final RadarTargetMemory targetMemory;
    private RadarTrack track;
    private RadarReferenceFrame referenceFrame;
    private double illuminationAzimuthOffset;
    private double illuminationElevationOffset;
    private long nextUpdateNanos = Long.MIN_VALUE;

    SingleTargetTrackCore(GameplayRadarProfile profile) {
        this(profile, null);
    }

    SingleTargetTrackCore(GameplayRadarProfile profile, RadarTargetMemory targetMemory) {
        this.profile = Objects.requireNonNull(profile, "profile");
        this.targetMemory = targetMemory;
        this.ppiField = new RadarPpiField(
                profile.beamAzHalfWidthRadians(),
                profile.beamElHalfWidthRadians(),
                profile.processingProfile().rangeResolutionMeters()
        );
    }

    boolean isDue(long now) {
        return nextUpdateNanos == Long.MIN_VALUE || now >= nextUpdateNanos;
    }

    void scheduleNext(long now) {
        nextUpdateNanos = saturatingAdd(now, profile.updateIntervalNanos());
    }

    /**
     * Before lock, runs one acquisition query. Once a track exists, runs a continuous
     * illumination pattern of narrow sub-beams around the predicted LOS and returns the merged
     * result. Only the environment phosphor ages here: targets are projected separately into
     * {@link RadarTargetSpan} display elements, so a tracked hull never smears an afterglow
     * trail across the scope.
     */
    RadarQueryResult queryAndPpi(
            RadarPlatformState platform,
            Vec3d pointing,
            double halfAngle,
            RadarQueryExecutor executor,
            long now
    ) {
        return queryAndPpi(platform, pointing, halfAngle, executor, now, null);
    }

    /**
     * Same as {@link #queryAndPpi(RadarPlatformState, Vec3d, double, RadarQueryExecutor, long)}
     * but the illumination-center servo only integrates echoes of {@code feedbackTargetId}
     * (the tracked target). Without the filter, strong terrain clutter returns inside the
     * sub-beams drag the conical-scan center off the target and into the clutter.
     */
    RadarQueryResult queryAndPpi(
            RadarPlatformState platform,
            Vec3d pointing,
            double halfAngle,
            RadarQueryExecutor executor,
            long now,
            String feedbackTargetId
    ) {
        RadarReferenceFrame frame = referenceFrame == null
                ? RadarReferenceFrame.of(platform.origin(), platform.forward(), platform.up())
                : referenceFrame;
        if (referenceFrame == null) {
            RadarQueryResult queryResult = executor.query(
                    profile.query(platform, pointing, halfAngle, frame)
            );
            ppiField.decayTo(now);
            return queryResult;
        }

        List<TrackIlluminationPattern.BeamOffset> pattern =
                TrackIlluminationPattern.conical4(profile);
        Vec3d right = GameplayRadarMath.normalize(
                GameplayRadarMath.cross(platform.up(), platform.forward()),
                new Vec3d(1.0, 0.0, 0.0)
        );
        Vec3d centered = applyIlluminationCenter(platform, pointing, right);
        boolean trace = "1".equals(System.getenv("SIMLIB_SEEKER_TRACE"));
        List<RadarQueryResult> results = new ArrayList<>(pattern.size());
        int beamIndex = 0;
        for (TrackIlluminationPattern.BeamOffset offset : pattern) {
            Vec3d subPointing = applyIlluminationOffset(
                    centered, right, platform.up(), offset
            );
            RadarQueryResult queryResult = executor.query(
                    profile.query(platform, subPointing, halfAngle, frame)
            );
            ppiField.decayTo(now);
            if (trace) {
                StringBuilder ids = new StringBuilder();
                for (RadarEcho echo : queryResult.echoes()) {
                    ids.append(' ').append(echo.targetId())
                            .append(String.format(java.util.Locale.ROOT, "%.1f", echo.snr()));
                }
                System.out.println(String.format(java.util.Locale.ROOT,
                        "[seeker-trace] %s subbeam%d off=(%.3f,%.3f) point=(%.3f,%.3f,%.3f) echoes=%d cand=%d:%s",
                        platform.radarId(), beamIndex, offset.azimuthRadians(), offset.elevationRadians(),
                        subPointing.x(), subPointing.y(), subPointing.z(),
                        queryResult.echoes().size(), queryResult.candidateCount(), ids));
            }
            beamIndex++;
            results.add(queryResult);
        }
        updateIlluminationError(results, pattern, feedbackTargetId);
        return mergeIllumination(results);
    }

    private Vec3d applyIlluminationCenter(
            RadarPlatformState platform,
            Vec3d pointing,
            Vec3d right
    ) {
        Vec3d azimuthCentered = GameplayRadarMath.rotateAroundAxis(
                pointing, platform.up(), illuminationAzimuthOffset
        );
        return GameplayRadarMath.normalize(
                GameplayRadarMath.rotateAroundAxis(
                        azimuthCentered, right, -illuminationElevationOffset
                ),
                pointing
        );
    }

    private static Vec3d applyIlluminationOffset(
            Vec3d centered,
            Vec3d right,
            Vec3d up,
            TrackIlluminationPattern.BeamOffset offset
    ) {
        Vec3d elevationRotated = GameplayRadarMath.rotateAroundAxis(
                centered, right, -offset.elevationRadians()
        );
        return GameplayRadarMath.normalize(
                GameplayRadarMath.rotateAroundAxis(
                        elevationRotated, up, offset.azimuthRadians()
                ),
                centered
        );
    }

    private void updateIlluminationError(
            List<RadarQueryResult> results,
            List<TrackIlluminationPattern.BeamOffset> pattern,
            String feedbackTargetId
    ) {
        double totalPower = 0.0;
        double weightedAzimuth = 0.0;
        double weightedElevation = 0.0;
        for (int index = 0; index < results.size() && index < pattern.size(); index++) {
            double power = results.get(index).echoes().stream()
                    .filter(echo -> feedbackTargetId == null
                            || echo.targetId().equals(feedbackTargetId))
                    .mapToDouble(RadarEcho::receivedPower)
                    .sum();
            TrackIlluminationPattern.BeamOffset offset = pattern.get(index);
            totalPower += power;
            weightedAzimuth += power * offset.azimuthRadians();
            weightedElevation += power * offset.elevationRadians();
        }
        if (!(totalPower > 0.0)) {
            return;
        }
        illuminationAzimuthOffset += 0.5 * weightedAzimuth / totalPower;
        illuminationElevationOffset += 0.5 * weightedElevation / totalPower;
    }

    private static RadarQueryResult mergeIllumination(List<RadarQueryResult> results) {
        RadarQueryResult last = results.get(results.size() - 1);
        Map<String, RadarEcho> echoes = new LinkedHashMap<>();
        Map<String, RadarDetection> detections = new LinkedHashMap<>();
        int candidates = 0;
        int targets = 0;
        int rays = 0;
        int cacheHits = 0;
        for (RadarQueryResult result : results) {
            candidates = Math.max(candidates, result.candidateCount());
            targets = Math.max(targets, result.targetsEvaluated());
            rays += result.occlusionRaysUsed();
            cacheHits += result.visibilityCacheHits();
            for (RadarEcho echo : result.echoes()) {
                RadarEcho previous = echoes.get(echo.targetId());
                if (previous == null || echo.receivedPower() > previous.receivedPower()) {
                    echoes.put(echo.targetId(), echo);
                }
            }
            for (RadarDetection detection : result.detections()) {
                RadarDetection previous = detections.get(detection.detectionId());
                if (previous == null || detection.snr() > previous.snr()) {
                    detections.put(detection.detectionId(), detection);
                }
            }
        }
        List<RadarEcho> mergedEchoes = new ArrayList<>(echoes.values());
        mergedEchoes.sort(Comparator.comparingDouble(RadarEcho::receivedPower).reversed()
                .thenComparing(RadarEcho::targetId));
        List<RadarDetection> mergedDetections = new ArrayList<>(detections.values());
        mergedDetections.sort(Comparator.comparingDouble(RadarDetection::receivedPower).reversed()
                .thenComparing(RadarDetection::detectionId));
        return new RadarQueryResult(
                last.radarId(), mergedEchoes,
                candidates, targets, rays, cacheHits,
                last.worldVersion(), last.terrainVersion(),
                last.dynamicVersion(), last.radarVersion(),
                mergedDetections, last.quality(), last.beamRangeProfile()
        );
    }

    RadarTrack observe(
            RadarPlatformState platform,
        RadarTargetState target,
        RadarDetection detection
    ) {
        if (targetMemory != null) {
            targetMemory.observe(platform.radarId(), target, platform.timestampNanos());
        }
        RadarTrack previousTrack = track != null && track.targetId().equals(target.targetId())
                ? track : null;
        if (previousTrack == null) {
            referenceFrame = RadarReferenceFrame.of(
                    platform.origin(), platform.forward(), platform.up()
            );
        }
        track = RadarControllerSupport.observedTrack(
                platform, target, detection, previousTrack, referenceFrame
        );
        return track;
    }

    RadarTrack coast(long now) {
        track = RadarControllerSupport.coast(track, now, profile.coastNanos());
        return track;
    }

    List<SearchRadarFrame.PersistentCellView> ppiSnapshot(long now) {
        return ppiField.snapshot(now);
    }

    RadarTrack track() {
        return track;
    }

    /** Diagnostic: current illumination-center azimuth offset in degrees. */
    double illuminationAzimuthOffsetDeg() {
        return Math.toDegrees(illuminationAzimuthOffset);
    }

    /** Diagnostic: current illumination-center elevation offset in degrees. */
    double illuminationElevationOffsetDeg() {
        return Math.toDegrees(illuminationElevationOffset);
    }

    void resetTrack() {
        track = null;
        referenceFrame = null;
        illuminationAzimuthOffset = 0.0;
        illuminationElevationOffset = 0.0;
        nextUpdateNanos = Long.MIN_VALUE;
    }

    void clear() {
        resetTrack();
        ppiField.clear();
    }

    private static long saturatingAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }
}
