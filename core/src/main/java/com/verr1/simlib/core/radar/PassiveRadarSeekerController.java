package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Passive anti-radiation seeker: homes directly onto hostile emitters from their own
 * emissions (search sweeps, fire-control locks, jammers). No transmitter, no target entity
 * needed — the radar itself is the beacon. Prefers the strongest in-cone emission whose
 * emitter resolves to a radar target (the ship), else homes onto the antenna origin.
 */
public final class PassiveRadarSeekerController {
    /** Diagnostic per-update trace to stdout, enabled with env SIMLIB_SEEKER_TRACE=1. */
    private static final boolean SEEKER_TRACE = "1".equals(System.getenv("SIMLIB_SEEKER_TRACE"));

    /** Free-space normalization: snr = transmitPower × PASSIVE_GAIN / R_km². */
    private static final double PASSIVE_GAIN = 100.0;

    private final GameplayRadarProfile profile;
    private final Supplier<IffPolicy> iffPolicy;
    private String emitterId;
    private RadarTrack track;
    private PassiveRadarSeekerResult previous;

    public PassiveRadarSeekerController(GameplayRadarProfile profile) {
        this(profile, IffPolicy::factionBased);
    }

    /** @param iffPolicy per-world policy supplier, queried per update. */
    public PassiveRadarSeekerController(
            GameplayRadarProfile profile,
            Supplier<IffPolicy> iffPolicy
    ) {
        this.profile = Objects.requireNonNull(profile, "profile");
        if (profile.role() != GameplayRadarRole.PASSIVE_SEEKER) {
            throw new IllegalArgumentException("passive seeker controller requires PASSIVE_SEEKER profile");
        }
        this.iffPolicy = Objects.requireNonNull(iffPolicy, "iffPolicy");
    }

    public GameplayRadarProfile profile() {
        return profile;
    }

    public synchronized PassiveRadarSeekerResult update(
            PassiveRadarSeekerRequest request,
            PassiveSensorAccess access
    ) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(access, "access");
        RadarPlatformState platform = request.platform();
        long now = platform.timestampNanos();
        if (previous != null
                && now - previous.timestampNanos() < profile.updateIntervalNanos()) {
            return previous.held(now);
        }

        // Score every emission: free-space power at the seeker, cone + band + LOS gates.
        RadarEmission best = null;
        double bestSnr = 0.0;
        Vec3d bestAim = null;
        for (RadarEmission emission : access.emissions(now)) {
            if (Objects.equals(emission.radarId(), request.ignoreRadarId())
                    || Objects.equals(emission.sourceEntityId(), platform.sourceEntityId())) {
                continue;
            }
            // Anti-radiation only attacks hostile/neutral emitters, never friendly.
            if (!iffPolicy.get().isThreatEmitter(emission)) {
                continue;
            }
            Vec3d offset = GameplayRadarMath.subtract(emission.origin(), platform.origin());
            double range = GameplayRadarMath.length(offset);
            if (range < profile.minimumRange() || range > profile.maximumRange()) {
                continue;
            }
            Vec3d dir = GameplayRadarMath.normalize(offset, platform.forward());
            double offBoresight = GameplayRadarMath
                    .angles(platform.forward(), platform.up(), dir).offBoresight();
            if (offBoresight > profile.gimbalHalfAngleRadians()) {
                continue;
            }
            // A ship-mounted radar's beacon resolves to the ship target itself.
            Vec3d aim = emission.origin();
            if (emission.sourceEntityId() != null) {
                Optional<RadarTargetState> host = access.target(emission.sourceEntityId());
                if (host.isPresent()) {
                    aim = host.get().position();
                }
            }
            // The emitter's own hull never occludes its own emission; the seeker's own
            // body never shades its own receive leg either.
            if (!access.losClear(platform.origin(), aim, emission.sourceEntityId(),
                    platform.sourceEntityId())) {
                continue;
            }
            double rangeKm = range / 1000.0;
            double snr = emission.transmitPower() * PASSIVE_GAIN / (rangeKm * rangeKm);
            // Locked illuminators are preferred anti-radiation targets.
            if (emission.lockIllumination()) {
                snr *= 1.5;
            }
            if (snr > bestSnr) {
                bestSnr = snr;
                best = emission;
                bestAim = aim;
            }
        }

        double threshold = track == null ? profile.acquireSnr() : profile.maintainSnr();
        if (SEEKER_TRACE) {
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[seeker-trace] %s PASSIVE t=%.3f best=%s snr=%.2f thr=%.2f emissions=%d",
                    platform.radarId(), now / 1.0e9,
                    best == null ? "null" : best.radarId(), bestSnr, threshold,
                    access.emissions(now).size()));
        }
        if (best == null || bestSnr < threshold) {
            return missed(platform, best == null ? "no emitter in cone" : "signal below threshold");
        }

        emitterId = best.radarId();
        Vec3d targetDirection = GameplayRadarMath.normalize(
                GameplayRadarMath.subtract(bestAim, platform.origin()), platform.forward());
        double range = GameplayRadarMath.length(
                GameplayRadarMath.subtract(bestAim, platform.origin()));
        var angles = GameplayRadarMath.angles(platform.forward(), platform.up(), targetDirection);
        track = new RadarTrack(
                platform.radarId(), emitterId, RadarDetectionKind.DIRECT,
                range, 0.0,
                angles.azimuth(), angles.elevation(),
                bestSnr, Math.min(1.0, bestSnr / (threshold * 4.0)),
                now, 0L, false,
                RadarTargetAttributes.UNKNOWN
        );
        previous = result(platform, GameplayRadarMode.SEEKER_TRACK,
                track, targetDirection, "homing on emitter");
        return previous;
    }

    public synchronized void clear() {
        emitterId = null;
        track = null;
        previous = null;
    }

    private PassiveRadarSeekerResult missed(RadarPlatformState platform, String status) {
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
                        track, null, status);
                return previous;
            }
        }
        track = null;
        emitterId = null;
        previous = result(platform, GameplayRadarMode.LOST,
                null, null, status);
        return previous;
    }

    private PassiveRadarSeekerResult result(
            RadarPlatformState platform,
            GameplayRadarMode mode,
            RadarTrack nextTrack,
            Vec3d targetDirection,
            String status
    ) {
        return new PassiveRadarSeekerResult(
                platform.radarId(), mode, platform.timestampNanos(), true,
                emitterId, nextTrack, targetDirection, status
        );
    }
}
