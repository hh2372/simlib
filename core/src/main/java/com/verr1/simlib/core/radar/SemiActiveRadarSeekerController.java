package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Semi-active homing receiver: the missile carries no transmitter. It homes on the energy
 * a fire-control radar's locked beam splashes onto the designated target. Requirements for
 * track: an illumination emission ({@code lockIllumination}) whose cone covers the target,
 * clear LOS on both legs (illuminator→target and seeker→target), and enough bistatic SNR.
 * Measurement is a raw bearing to the target — no lead, no guidance law.
 */
public final class SemiActiveRadarSeekerController {
    /** Diagnostic per-update trace to stdout, enabled with env SIMLIB_SEEKER_TRACE=1. */
    private static final boolean SEEKER_TRACE = "1".equals(System.getenv("SIMLIB_SEEKER_TRACE"));

    /** Bistatic score normalization: P_t × RCS / (R1_km² × R2_km²) / NORMALIZER. */
    private static final double BISTATIC_NORMALIZER = 100.0;

    private final GameplayRadarProfile profile;
    private final Supplier<IffPolicy> iffPolicy;
    private String targetId;
    private RadarTrack track;
    private SemiActiveRadarSeekerResult previous;
    private String illuminatorRadarId;

    public SemiActiveRadarSeekerController(GameplayRadarProfile profile) {
        this(profile, IffPolicy::factionBased);
    }

    /** @param iffPolicy per-world policy supplier, queried per update. */
    public SemiActiveRadarSeekerController(
            GameplayRadarProfile profile,
            Supplier<IffPolicy> iffPolicy
    ) {
        this.profile = Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.SEMI_ACTIVE_SEEKER) {
            throw new IllegalArgumentException("semi-active seeker controller requires SEMI_ACTIVE_SEEKER profile");
        }
        this.iffPolicy = Objects.requireNonNull(iffPolicy, "iffPolicy");
    }

    public GameplayRadarProfile profile() {
        return profile;
    }

    public synchronized SemiActiveRadarSeekerResult update(
            SemiActiveRadarSeekerRequest request,
            PassiveSensorAccess access
    ) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(access, "access");
        RadarPlatformState platform = request.platform();
        long now = platform.timestampNanos();
        if (!Objects.equals(targetId, request.targetId())) {
            targetId = request.targetId();
            track = null;
            previous = null;
            illuminatorRadarId = null;
        }
        if (previous != null
                && now - previous.timestampNanos() < profile.updateIntervalNanos()) {
            return previous.held(now);
        }

        if (targetId == null || targetId.isBlank()) {
            previous = result(platform, GameplayRadarMode.SEEKER_SEARCH,
                    null, null, null, "no target designated");
            return previous;
        }
        Optional<RadarTargetState> targetOptional = access.target(targetId);
        if (targetOptional.isEmpty()) {
            return missed(platform, "target unavailable");
        }
        RadarTargetState target = targetOptional.get();
        if (!iffPolicy.get().isLockable(target)) {
            return missed(platform, "friendly target rejected");
        }
        Vec3d toTarget = GameplayRadarMath.subtract(target.position(), platform.origin());
        double seekerRange = GameplayRadarMath.length(toTarget);
        if (seekerRange < profile.minimumRange() || seekerRange > profile.maximumRange()) {
            return missed(platform, "outside range");
        }
        Vec3d seekerDir = GameplayRadarMath.normalize(toTarget, platform.forward());
        double offBoresight = GameplayRadarMath
                .angles(platform.forward(), platform.up(), seekerDir).offBoresight();
        if (offBoresight > profile.gimbalHalfAngleRadians()) {
            return missed(platform, "outside gimbal");
        }

        // Find the best illuminator: a locked fire-control beam whose cone covers the target.
        RadarEmission illuminator = null;
        double bestSnr = 0.0;
        for (RadarEmission emission : access.emissions(now)) {
            if (!emission.lockIllumination()) {
                continue;
            }
            Vec3d emitterToTarget = GameplayRadarMath.subtract(target.position(), emission.origin());
            double emitterRange = GameplayRadarMath.length(emitterToTarget);
            if (emitterRange < 1.0) {
                continue;
            }
            Vec3d beamDir = GameplayRadarMath.normalize(emitterToTarget, emission.forward());
            double beamOffset = GameplayRadarMath
                    .angles(emission.forward(), platform.up(), beamDir).offBoresight();
            if (beamOffset > emission.beamHalfAngleRadians() * 2.0) {
                continue;
            }
            // Both propagation legs must be clear; the target hull never occludes
            // its own reflection, and the seeker's own body (a mirrored missile entity
            // on the segment start) never shades its own receive/illumination leg.
            if (!access.losClear(emission.origin(), target.position(), targetId,
                    platform.sourceEntityId())) {
                continue;
            }
            if (!access.losClear(platform.origin(), target.position(), targetId,
                    platform.sourceEntityId())) {
                continue;
            }
            double r1Km = Math.max(0.05, emitterRange / 1000.0);
            double r2Km = Math.max(0.05, seekerRange / 1000.0);
            double snr = emission.transmitPower() * target.radarCrossSection()
                    / (r1Km * r1Km * r2Km * r2Km) / BISTATIC_NORMALIZER;
            if (snr > bestSnr) {
                bestSnr = snr;
                illuminator = emission;
            }
        }

        double threshold = track == null ? profile.acquireSnr() : profile.maintainSnr();
        if (SEEKER_TRACE) {
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[seeker-trace] %s SARH t=%.3f target=%s illuminator=%s snr=%.2f thr=%.2f emissions=%d",
                    platform.radarId(), now / 1.0e9, targetId,
                    illuminator == null ? "null" : illuminator.radarId(), bestSnr, threshold,
                    access.emissions(now).size()));
        }
        if (illuminator == null || bestSnr < threshold) {
            return missed(platform, illuminator == null
                    ? "no illuminator" : "reflection below threshold");
        }

        // Raw measurement: pure line of sight to the reflected target position.
        Vec3d targetDirection = seekerDir;
        double rangeKm = seekerRange / 1000.0;
        var angles = GameplayRadarMath.angles(platform.forward(), platform.up(), seekerDir);
        illuminatorRadarId = illuminator.radarId();
        track = new RadarTrack(
                platform.radarId(), targetId, RadarDetectionKind.DIRECT,
                seekerRange, 0.0,
                angles.azimuth(), angles.elevation(),
                bestSnr, Math.min(1.0, bestSnr / (threshold * 4.0)),
                now, 0L, false,
                target.attributes()
        );
        previous = result(platform, GameplayRadarMode.SEEKER_TRACK,
                track, targetDirection, illuminatorRadarId, "tracking reflection");
        return previous;
    }

    public synchronized void clear() {
        targetId = null;
        track = null;
        previous = null;
        illuminatorRadarId = null;
    }

    private SemiActiveRadarSeekerResult missed(RadarPlatformState platform, String status) {
        if (track != null) {
            long age = Math.max(0L, platform.timestampNanos() - track.lastSeenNanos());
            if (age <= profile.coastNanos()) {
                double fraction = 1.0 - age / (double) profile.coastNanos();
                track = new RadarTrack(
                        track.radarId(), track.targetId(), track.kind(),
                        track.measuredRange(), track.radialVelocity(),
                        track.signedAzimuthRadians(), track.signedElevationRadians(),
                        track.snr() * fraction, track.confidence() * fraction,
                        track.lastSeenNanos(), age, true,
                        track.attributes()
                );
                previous = result(platform, GameplayRadarMode.COAST,
                        track, null, illuminatorRadarId, status);
                return previous;
            }
        }
        track = null;
        illuminatorRadarId = null;
        previous = result(platform, GameplayRadarMode.LOST,
                null, null, null, status);
        return previous;
    }

    private SemiActiveRadarSeekerResult result(
            RadarPlatformState platform,
            GameplayRadarMode mode,
            RadarTrack nextTrack,
            Vec3d targetDirection,
            String illuminator,
            String status
    ) {
        return new SemiActiveRadarSeekerResult(
                platform.radarId(), mode, platform.timestampNanos(), true,
                targetId, nextTrack, targetDirection, illuminator, status
        );
    }
}
