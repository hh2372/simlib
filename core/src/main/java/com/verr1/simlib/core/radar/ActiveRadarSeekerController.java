package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Active seeker with acquisition, entity-ID lock, chaff competition, coast and raw bearing output. */
public final class ActiveRadarSeekerController {
    /** Diagnostic per-update trace to stdout, enabled with env SIMLIB_SEEKER_TRACE=1. */
    private static final boolean SEEKER_TRACE = "1".equals(System.getenv("SIMLIB_SEEKER_TRACE"));

    private final GameplayRadarProfile profile;
    private final SingleTargetTrackCore trackCore;
    private final RadarTargetMemory targetMemory;
    private final Supplier<IffPolicy> iffPolicy;
    private String lockedTargetId;
    private ActiveRadarSeekerResult previous;
    private RadarTrackHandoff lastHandoff;

    public ActiveRadarSeekerController(GameplayRadarProfile profile) {
        this(profile, null);
    }

    public ActiveRadarSeekerController(
            GameplayRadarProfile profile,
            RadarTargetMemory targetMemory
    ) {
        this(profile, targetMemory, IffPolicy::factionBased);
    }

    /**
     * @param iffPolicy per-world policy supplier; queried per update so a later
     *                  {@code LodWorld.setIffPolicy} applies to live controllers
     */
    public ActiveRadarSeekerController(
            GameplayRadarProfile profile,
            RadarTargetMemory targetMemory,
            Supplier<IffPolicy> iffPolicy
    ) {
        this.profile = Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.ACTIVE_SEEKER) {
            throw new IllegalArgumentException("active seeker controller requires ACTIVE_SEEKER profile");
        }
        this.trackCore = new SingleTargetTrackCore(profile, targetMemory);
        this.targetMemory = targetMemory;
        this.iffPolicy = Objects.requireNonNull(iffPolicy, "iffPolicy");
    }

    public GameplayRadarProfile profile() {
        return profile;
    }

    public synchronized ActiveRadarSeekerResult update(
            ActiveRadarSeekerRequest request,
            RadarTargetProvider targets,
            RadarQueryExecutor executor
    ) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(executor, "executor");
        RadarPlatformState platform = request.platform();
        long now = platform.timestampNanos();
        if (previous != null && !trackCore.isDue(now)) {
            if (SEEKER_TRACE) {
                System.out.println("[seeker-trace] " + platform.radarId() + " HELD locked="
                        + lockedTargetId);
            }
            return previous.held(now);
        }
        trackCore.scheduleNext(now);

        RadarTargetState lockedTarget = lockedTargetId == null
                ? null : targets.target(lockedTargetId).orElse(null);
        if (lockedTarget != null && !iffPolicy.get().isLockable(lockedTarget)) {
            lockedTarget = null;
            lockedTargetId = null;
            trackCore.resetTrack();
        }
        boolean tracking = lockedTarget != null && insideSeekerVolume(platform, lockedTarget);
        if (lockedTargetId != null && !tracking) {
            return missed(request, "locked target outside seeker volume", null);
        }

        var pointing = tracking
                ? GameplayRadarMath.normalize(
                        GameplayRadarMath.subtract(lockedTarget.position(), platform.origin()),
                        platform.forward()
                )
                : GameplayRadarMath.normalize(platform.forward(), new com.verr1.simlib.core.math.Vec3d(0.0, 0.0, 1.0));
        if (SEEKER_TRACE && tracking) {
            Vec3d tp = lockedTarget.position();
            Vec3d po = platform.origin();
            double dist = GameplayRadarMath.length(GameplayRadarMath.subtract(tp, po));
            Vec3d truthDir = GameplayRadarMath.normalize(
                    GameplayRadarMath.subtract(tp, po), platform.forward());
            double pointErr = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0,
                    GameplayRadarMath.dot(pointing, truthDir)))));
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[seeker-trace] %s aim locked=%s tpos=(%.1f,%.1f,%.1f) porg=(%.1f,%.1f,%.1f) dist=%.1f pointErrDeg=%.4f fwd=(%.3f,%.3f,%.3f)",
                    platform.radarId(), lockedTargetId, tp.x(), tp.y(), tp.z(),
                    po.x(), po.y(), po.z(), dist, pointErr,
                    platform.forward().x(), platform.forward().y(), platform.forward().z()));
        }
        double halfAngle = tracking
                ? profile.trackBeamHalfAngleRadians()
                : profile.acquisitionHalfAngleRadians();
        RadarQueryResult queryResult = trackCore.queryAndPpi(
                platform, pointing, halfAngle, executor, now, lockedTargetId
        );

        Candidate selected = selectCandidate(
                request, queryResult, targets, lockedTargetId
        );
        if (SEEKER_TRACE) {
            double topSnr = queryResult.detections().stream()
                    .mapToDouble(RadarDetection::snr).max().orElse(Double.NaN);
            StringBuilder detIds = new StringBuilder();
            for (RadarDetection detection : queryResult.detections()) {
                detIds.append(' ').append(detection.sourceId()).append('/')
                        .append(String.format(java.util.Locale.ROOT, "%.2f", detection.snr()))
                        .append('/').append(detection.kind());
            }
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[seeker-trace] %s t=%.3f tracking=%s locked=%s dets=%d topSnr=%.2f sel=%s illum=(%.4f,%.4f) det:%s",
                    platform.radarId(), now / 1.0e9, tracking, lockedTargetId,
                    queryResult.detections().size(), topSnr,
                    selected == null ? "null" : selected.target.targetId(),
                    trackCore.illuminationAzimuthOffsetDeg(),
                    trackCore.illuminationElevationOffsetDeg(),
                    detIds));
            StringBuilder echoIds = new StringBuilder();
            for (RadarEcho echo : queryResult.echoes()) {
                echoIds.append(' ').append(echo.targetId())
                        .append(String.format(java.util.Locale.ROOT, "/snr=%.2f/pow=%.2e/mask=%s/cells=%d/vis=%.2f",
                                echo.snr(), echo.receivedPower(), echo.clutterMasked(),
                                echo.extentCells().size(), echo.visibleFraction()));
            }
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[seeker-trace] %s echoes=%d quality(budgetEx=%s,rays=%d) echo:%s",
                    platform.radarId(), queryResult.echoes().size(),
                    queryResult.quality().budgetExhausted(),
                    queryResult.quality().raysUsed(), echoIds));
        }
        if (selected == null) {
            return missed(request, tracking
                    ? "locked return below threshold" : "no acquisition", queryResult);
        }

        boolean newLock = lockedTargetId == null
                || !lockedTargetId.equals(selected.target.targetId());
        Optional<String> sourceRadar = targetMemory == null
                ? Optional.empty()
                : targetMemory.lastRadarId(selected.target.targetId());
        lockedTargetId = selected.target.targetId();
        RadarTrack track = trackCore.observe(platform, selected.target, selected.detection);
        if (newLock && targetMemory != null) {
            lastHandoff = targetMemory.handoff(
                    selected.target.targetId(),
                    sourceRadar.orElse(null),
                    platform.radarId(),
                    now
            );
        }
        // Raw measurement only: pure line of sight to the currently detected position.
        // Prediction and lead computation belong to downstream gameplay modules.
        Vec3d targetDirection = GameplayRadarMath.normalize(
                GameplayRadarMath.subtract(selected.target.position(), platform.origin()),
                platform.forward()
        );
        previous = result(
                platform, GameplayRadarMode.SEEKER_TRACK, track, targetDirection,
                queryResult, selected.target.decoy() ? "tracking decoy" : "tracking target"
        );
        return previous;
    }

    public synchronized void clear() {
        lockedTargetId = null;
        lastHandoff = null;
        trackCore.clear();
        previous = null;
    }

    private Candidate selectCandidate(
            ActiveRadarSeekerRequest request,
            RadarQueryResult result,
            RadarTargetProvider targets,
            String currentTargetId
    ) {
        Candidate current = candidateFor(result, targets, currentTargetId, request.preferredTargetId());
        Candidate best = result.detections().stream()
                .filter(detection -> detection.kind() == RadarDetectionKind.DIRECT
                        || detection.kind() == RadarDetectionKind.DECOY)
                .map(detection -> candidate(detection, targets, request.preferredTargetId()))
                .filter(Objects::nonNull)
                .max(Comparator.comparingDouble(Candidate::score))
                .orElse(null);

        if (current != null && current.detection.snr() >= profile.maintainSnr()) {
            double switchRatio = 1.2 + profile.chaffResistance() * 2.0;
            return best != null && !best.target.targetId().equals(current.target.targetId())
                    && best.score > current.score * switchRatio ? best : current;
        }
        return best != null && best.detection.snr() >= profile.acquireSnr() ? best : null;
    }

    private Candidate candidateFor(
            RadarQueryResult result,
            RadarTargetProvider targets,
            String targetId,
            String preferredTargetId
    ) {
        if (targetId == null) {
            return null;
        }
        RadarDetection detection = RadarControllerSupport.detectionFor(result, targetId);
        return detection == null ? null : candidate(detection, targets, preferredTargetId);
    }

    private Candidate candidate(
            RadarDetection detection,
            RadarTargetProvider targets,
            String preferredTargetId
    ) {
        if (detection.sourceId() == null) {
            return null;
        }
        Optional<RadarTargetState> target = targets.target(detection.sourceId());
        if (target.isEmpty() || !iffPolicy.get().isLockable(target.get())) {
            return null;
        }
        double score = detection.snr();
        if (target.get().decoy()) {
            score *= Math.max(0.02, 1.0 - profile.chaffResistance());
        }
        if (target.get().targetId().equals(preferredTargetId)) {
            score *= 1.5;
        }
        return new Candidate(detection, target.get(), score);
    }

    private ActiveRadarSeekerResult missed(
            ActiveRadarSeekerRequest request,
            String status,
            RadarQueryResult queryResult
    ) {
        RadarPlatformState platform = request.platform();
        RadarTrack track = trackCore.coast(platform.timestampNanos());
        if (track == null) {
            lockedTargetId = null;
            lastHandoff = null;
            previous = result(
                    platform,
                    status.equals("no acquisition")
                            ? GameplayRadarMode.SEEKER_SEARCH : GameplayRadarMode.LOST,
                    null, null, queryResult, status
            );
            return previous;
        }
        // Coast keeps the track alive but reports no extrapolated direction: the seeker
        // only emits raw measurements, so downstream modules decide how to bridge the gap.
        previous = result(
                platform, GameplayRadarMode.COAST, track, null, queryResult, status
        );
        return previous;
    }

    private boolean insideSeekerVolume(RadarPlatformState platform, RadarTargetState target) {
        var offset = GameplayRadarMath.subtract(target.position(), platform.origin());
        double range = GameplayRadarMath.length(offset);
        if (range < profile.minimumRange() || range > profile.maximumRange()) {
            return false;
        }
        var angles = GameplayRadarMath.angles(platform.forward(), platform.up(), offset);
        return angles.offBoresight() <= profile.gimbalHalfAngleRadians();
    }

    private ActiveRadarSeekerResult result(
            RadarPlatformState platform,
            GameplayRadarMode mode,
            RadarTrack nextTrack,
            Vec3d targetDirection,
            RadarQueryResult queryResult,
            String status
    ) {
        return new ActiveRadarSeekerResult(
                platform.radarId(), mode, platform.timestampNanos(), true,
                lockedTargetId, nextTrack, targetDirection, queryResult, status,
                trackCore.ppiSnapshot(platform.timestampNanos()),
                lastHandoff
        );
    }

    private record Candidate(RadarDetection detection, RadarTargetState target, double score) {
    }
}
