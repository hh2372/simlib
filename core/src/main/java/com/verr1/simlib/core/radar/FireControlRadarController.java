package com.verr1.simlib.core.radar;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import com.verr1.simlib.core.math.Vec3d;

/** Narrow-beam, entity-designated fire-control radar with lock/coast/break behavior. */
public final class FireControlRadarController {
    private final GameplayRadarProfile profile;
    private final SingleTargetTrackCore trackCore;
    private final RadarTargetMemory targetMemory;
    private final Supplier<IffPolicy> iffPolicy;
    private String targetId;
    private FireControlRadarResult previous;
    private RadarTrackHandoff lastHandoff;

    public FireControlRadarController(GameplayRadarProfile profile) {
        this(profile, null);
    }

    public FireControlRadarController(
            GameplayRadarProfile profile,
            RadarTargetMemory targetMemory
    ) {
        this(profile, targetMemory, IffPolicy::factionBased);
    }

    /**
     * @param iffPolicy per-world policy supplier; queried per update so a later
     *                  {@code LodWorld.setIffPolicy} applies to live controllers
     */
    public FireControlRadarController(
            GameplayRadarProfile profile,
            RadarTargetMemory targetMemory,
            Supplier<IffPolicy> iffPolicy
    ) {
        this.profile = Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.FIRE_CONTROL) {
            throw new IllegalArgumentException("fire-control controller requires FIRE_CONTROL profile");
        }
        this.trackCore = new SingleTargetTrackCore(profile, targetMemory);
        this.targetMemory = targetMemory;
        this.iffPolicy = Objects.requireNonNull(iffPolicy, "iffPolicy");
    }

    public GameplayRadarProfile profile() {
        return profile;
    }

    public synchronized FireControlRadarResult update(
            FireControlRadarRequest request,
            RadarTargetProvider targets,
            RadarQueryExecutor executor
    ) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(executor, "executor");
        RadarPlatformState platform = request.platform();
        long now = platform.timestampNanos();
        if (!Objects.equals(targetId, request.targetId())) {
            targetId = request.targetId();
            previous = null;
            lastHandoff = null;
            trackCore.resetTrack();
        }
        if (previous != null && !trackCore.isDue(now)) {
            return previous.held(now);
        }
        trackCore.scheduleNext(now);
        if (targetId == null || targetId.isBlank()) {
            previous = result(platform, GameplayRadarMode.LOST, null, null, null, "no target");
            return previous;
        }

        Optional<RadarTargetState> targetOptional = targets.target(targetId);
        if (targetOptional.isEmpty()) {
            return missed(platform, request, "target unavailable");
        }
        RadarTargetState target = targetOptional.get();
        if (!iffPolicy.get().isLockable(target)) {
            if (trackCore.track() != null) {
                trackCore.resetTrack();
            }
            return missed(platform, request, "friendly target rejected");
        }
        var offset = GameplayRadarMath.subtract(target.position(), platform.origin());
        double range = GameplayRadarMath.length(offset);
        var pointing = GameplayRadarMath.normalize(offset, platform.forward());
        var angles = GameplayRadarMath.angles(platform.forward(), platform.up(), pointing);
        if (range < profile.minimumRange() || range > profile.maximumRange()) {
            return missed(platform, request, "outside range");
        }
        if (angles.offBoresight() > profile.gimbalHalfAngleRadians()) {
            return missed(platform, request, "outside gimbal");
        }

        boolean acmAcquire = trackCore.track() == null
                && profile.operatingMode() == RadarOperatingMode.ACM;
        double beamHalfAngle = acmAcquire
                ? profile.acquisitionHalfAngleRadians()
                : profile.trackBeamHalfAngleRadians();
        RadarQueryResult queryResult = trackCore.queryAndPpi(
                platform, pointing, beamHalfAngle, executor, now, targetId
        );
        RadarDetection detection = RadarControllerSupport.detectionFor(queryResult, targetId);
        double threshold = trackCore.track() == null
                ? (acmAcquire ? profile.acquireSnr() * 0.85 : profile.acquireSnr())
                : profile.maintainSnr();
        if (detection == null || detection.snr() < threshold) {
            if (trackCore.track() == null) {
                previous = result(
                        platform, GameplayRadarMode.ACQUIRE,
                        null, null, queryResult, "acquiring"
                );
                return previous;
            }
            return missed(platform, request, "return below lock threshold", queryResult);
        }

        Optional<String> sourceRadar = targetMemory == null
                ? Optional.empty()
                : targetMemory.lastRadarId(targetId);
        boolean newLock = trackCore.track() == null;
        RadarTrack track = trackCore.observe(platform, target, detection);
        if (newLock && targetMemory != null) {
            lastHandoff = targetMemory.handoff(
                    targetId, sourceRadar.orElse(null), platform.radarId(), now
            );
        }
        // Raw measurement only: pure line of sight to the currently detected position.
        // Fire solutions and lead prediction belong to downstream gameplay modules.
        Vec3d targetDirection = GameplayRadarMath.normalize(offset, platform.forward());
        previous = result(
                platform, GameplayRadarMode.SINGLE_TARGET_TRACK,
                track, targetDirection, queryResult, "tracking"
        );
        return previous;
    }

    public synchronized void clear() {
        targetId = null;
        lastHandoff = null;
        trackCore.clear();
        previous = null;
    }

    private FireControlRadarResult missed(
            RadarPlatformState platform,
            FireControlRadarRequest request,
            String status
    ) {
        return missed(platform, request, status, null);
    }

    private FireControlRadarResult missed(
            RadarPlatformState platform,
            FireControlRadarRequest request,
            String status,
            RadarQueryResult queryResult
    ) {
        RadarTrack track = trackCore.coast(platform.timestampNanos());
        if (track == null) {
            lastHandoff = null;
            previous = result(platform, GameplayRadarMode.LOST, null, null, queryResult, status);
            return previous;
        }
        // Coast keeps the track alive but reports no extrapolated direction: prediction
        // belongs to downstream gameplay modules.
        previous = result(platform, GameplayRadarMode.COAST, track, null, queryResult, status);
        return previous;
    }

    private FireControlRadarResult result(
            RadarPlatformState platform,
            GameplayRadarMode mode,
            RadarTrack nextTrack,
            Vec3d targetDirection,
            RadarQueryResult queryResult,
            String status
    ) {
        return new FireControlRadarResult(
                platform.radarId(), mode, platform.timestampNanos(), true,
                targetId, nextTrack, targetDirection, queryResult, status,
                trackCore.ppiSnapshot(platform.timestampNanos()),
                lastHandoff
        );
    }
}
