package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;

/**
 * Radar-warning receiver. It converts emitter power and geometry into a threat list; lock
 * illumination, lock-oriented modes and close range raise the displayed threat level. One sensor
 * serves every receiver in a world: warnings are stored per receiver id so several platforms can
 * share the same emission list without overwriting each other.
 *
 * <p>Two entry points exist. {@link #update(String, List, Vec3d, Vec3d, Vec3d, Set, long)} is the
 * omnidirectional form used by HUD and viewer probes: any emission in range warns the receiver.
 * {@link #evaluate(RadarRwrReceiver, List, BiPredicate, long)} is the marked-block form: an
 * emission must actually illuminate the antenna, then pass IFF, power and band gates before an
 * alert is raised. The second form reports rejected evaluations as {@link RadarRwrAlert} verdicts
 * so a platform can distinguish "not scanned" from "scanned but filtered".</p>
 */
public final class RadarRwrSensor {
    private static final double MIN_DETECTED_POWER = 1.0e-9;
    private static final double MAX_RANGE_METERS = 80_000.0;

    /**
     * Antennas sit inside a hull, so a beam edge within this margin of the antenna still counts
     * as illuminating it. Without the margin a one-block antenna would only alert on an exact
     * beam-center hit and RWR would look broken during a normal sweep.
     */
    private static final double BEAM_EDGE_MARGIN_RADIANS = Math.toRadians(1.5);

    private final Map<String, List<RadarRwrWarning>> warningsByReceiver =
            new ConcurrentHashMap<>();
    private final Map<String, List<RadarRwrAlert>> alertsByReceiver =
            new ConcurrentHashMap<>();
    /** Per-world pluggable IFF; defaults to the historical faction-enum behavior. */
    private volatile IffPolicy iffPolicy = FactionIffPolicy.INSTANCE;

    public void setIffPolicy(IffPolicy policy) {
        iffPolicy = Objects.requireNonNull(policy, "policy");
    }

    public IffPolicy iffPolicy() {
        return iffPolicy;
    }

    public List<RadarRwrWarning> update(
            List<RadarEmission> emissions,
            Vec3d receiverPosition,
            Vec3d forward,
            Vec3d up,
            long timestampNanos
    ) {
        return update(
                "default", emissions, receiverPosition, forward, up,
                Set.of(), timestampNanos
        );
    }

    /**
     * Recomputes one receiver's threat list without a beam-hit test. {@code ignoredRadarIds}
     * drops the receiver's own emitters so a platform never warns about its own radar.
     */
    public List<RadarRwrWarning> update(
            String receiverId,
            List<RadarEmission> emissions,
            Vec3d receiverPosition,
            Vec3d forward,
            Vec3d up,
            Set<String> ignoredRadarIds,
            long timestampNanos
    ) {
        Objects.requireNonNull(receiverId, "receiverId");
        Objects.requireNonNull(emissions, "emissions");
        Objects.requireNonNull(receiverPosition, "receiverPosition");
        Set<String> ignored = ignoredRadarIds == null ? Set.of() : ignoredRadarIds;
        Vec3d safeForward = forward == null ? new Vec3d(0.0, 0.0, 1.0) : forward;
        Vec3d safeUp = up == null ? new Vec3d(0.0, 1.0, 0.0) : up;
        List<RadarRwrWarning> result = new ArrayList<>();
        for (RadarEmission emission : emissions) {
            if (emission == null || ignored.contains(emission.radarId())) {
                continue;
            }
            double range = length(subtract(emission.origin(), receiverPosition));
            if (!(range > 0.0) || range > MAX_RANGE_METERS) {
                continue;
            }
            double receivedPower = receivedPower(emission, range);
            if (receivedPower < MIN_DETECTED_POWER) {
                continue;
            }
            result.add(warningFor(
                    emission, receiverPosition, safeForward, safeUp, range, timestampNanos
            ));
        }
        return storeWarnings(receiverId, result);
    }

    /**
     * Evaluates every emission against one marked receiver antenna and runs the full alert
     * chain: beam illumination, optional line of sight, IFF, received power, then band coverage.
     *
     * @param lineOfSight optional {@code (emission, receiver) -> reachable} test; {@code null}
     *                    skips occlusion so callers without a world can still evaluate geometry
     */
    public List<RadarRwrAlert> evaluate(
            RadarRwrReceiver receiver,
            List<RadarEmission> emissions,
            BiPredicate<RadarEmission, RadarRwrReceiver> lineOfSight,
            long timestampNanos
    ) {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(emissions, "emissions");
        List<RadarRwrAlert> alerts = new ArrayList<>();
        List<RadarRwrWarning> warnings = new ArrayList<>();
        for (RadarEmission emission : emissions) {
            if (emission == null) {
                continue;
            }
            RadarRwrAlert alert = evaluateOne(
                    receiver, emission, lineOfSight, timestampNanos
            );
            if (alert == null) {
                continue;
            }
            alerts.add(alert);
            if (alert.alerted()) {
                warnings.add(alert.warning());
            }
        }
        alerts.sort(Comparator
                .comparing((RadarRwrAlert alert) -> alert.verdict().ordinal())
                .thenComparing(RadarRwrAlert::radarId));
        List<RadarRwrAlert> alertSnapshot = List.copyOf(alerts);
        if (alertSnapshot.isEmpty()) {
            alertsByReceiver.remove(receiver.receiverId());
        } else {
            alertsByReceiver.put(receiver.receiverId(), alertSnapshot);
        }
        storeWarnings(receiver.receiverId(), warnings);
        return alertSnapshot;
    }

    private RadarRwrAlert evaluateOne(
            RadarRwrReceiver receiver,
            RadarEmission emission,
            BiPredicate<RadarEmission, RadarRwrReceiver> lineOfSight,
            long timestampNanos
    ) {
        // An emitter riding the same body as the antenna is the platform's own radar.
        if (receiver.hostEntityId() != null
                && receiver.hostEntityId().equals(emission.sourceEntityId())) {
            return null;
        }
        Vec3d offset = subtract(emission.origin(), receiver.worldPosition());
        double range = length(offset);
        if (!(range > 0.0) || range > MAX_RANGE_METERS) {
            return null;
        }
        double receivedPower = receivedPower(emission, range);

        // 1. Did the scan actually sweep across this antenna?
        Vec3d towardReceiver = normalize(
                subtract(receiver.worldPosition(), emission.origin()), emission.forward()
        );
        double offBoresight = Math.acos(Math.max(-1.0, Math.min(1.0,
                dot(normalize(emission.forward(), new Vec3d(0.0, 0.0, 1.0)), towardReceiver))));
        boolean illuminated =
                offBoresight <= emission.beamHalfAngleRadians() + BEAM_EDGE_MARGIN_RADIANS;
        if (!illuminated) {
            return reject(
                    receiver, emission, RadarRwrAlert.Verdict.NOT_ILLUMINATED,
                    receivedPower, false, timestampNanos
            );
        }

        // 2. The beam must physically reach the antenna.
        if (lineOfSight != null && !lineOfSight.test(emission, receiver)) {
            return reject(
                    receiver, emission, RadarRwrAlert.Verdict.OCCLUDED,
                    receivedPower, true, timestampNanos
            );
        }

        // 3. IFF: a friendly emitter illuminating a friendly antenna is not a threat.
        if (iffPolicy.isFriendlyEmitter(receiver.ownFaction(), emission.emitterFaction())) {
            return reject(
                    receiver, emission, RadarRwrAlert.Verdict.FRIENDLY_EMITTER,
                    receivedPower, true, timestampNanos
            );
        }

        // 4. Received power must clear the antenna sensitivity.
        if (receivedPower < receiver.sensitivityPower()) {
            return reject(
                    receiver, emission, RadarRwrAlert.Verdict.BELOW_SENSITIVITY,
                    receivedPower, true, timestampNanos
            );
        }

        // 5. The emitter must transmit inside the antenna band.
        if (!receiver.coversWavelength(emission.wavelength())) {
            return reject(
                    receiver, emission, RadarRwrAlert.Verdict.OUT_OF_BAND,
                    receivedPower, true, timestampNanos
            );
        }

        RadarRwrWarning warning = warningFor(
                emission, receiver.worldPosition(), receiver.forward(), receiver.up(),
                range, timestampNanos
        );
        return new RadarRwrAlert(
                receiver.receiverId(), receiver.hostEntityId(), emission.radarId(),
                RadarRwrAlert.Verdict.ALERTED, warning, receivedPower, emission.wavelength(),
                emission.emitterFaction(), true, timestampNanos
        );
    }

    private static RadarRwrAlert reject(
            RadarRwrReceiver receiver,
            RadarEmission emission,
            RadarRwrAlert.Verdict verdict,
            double receivedPower,
            boolean beamIlluminated,
            long timestampNanos
    ) {
        return new RadarRwrAlert(
                receiver.receiverId(), receiver.hostEntityId(), emission.radarId(),
                verdict, null, receivedPower, emission.wavelength(),
                emission.emitterFaction(), beamIlluminated, timestampNanos
        );
    }

    private static double receivedPower(RadarEmission emission, double range) {
        return emission.transmitPower() / Math.max(1.0, 4.0 * Math.PI * range * range);
    }

    private static RadarRwrWarning warningFor(
            RadarEmission emission,
            Vec3d receiverPosition,
            Vec3d forward,
            Vec3d up,
            double range,
            long timestampNanos
    ) {
        Vec3d direction = normalize(subtract(emission.origin(), receiverPosition), forward);
        GameplayRadarMath.Angles angles = GameplayRadarMath.angles(forward, up, direction);
        boolean lock = emission.lockIllumination()
                || emission.operatingMode() == RadarOperatingMode.ACM
                || emission.operatingMode() == RadarOperatingMode.HDN;
        double rangeFactor = Math.max(0.0, 1.0 - range / MAX_RANGE_METERS);
        double threat = Math.max(0.0, Math.min(1.0, 0.35 + 0.5 * rangeFactor
                + (lock ? 0.25 : 0.0)));
        return new RadarRwrWarning(
                emission.radarId(),
                range,
                angles.azimuth(),
                angles.elevation(),
                threat,
                emission.operatingMode(),
                lock,
                timestampNanos
        );
    }

    private List<RadarRwrWarning> storeWarnings(
            String receiverId, List<RadarRwrWarning> warnings
    ) {
        warnings.sort(Comparator.comparingDouble(RadarRwrWarning::threatLevel).reversed()
                .thenComparing(RadarRwrWarning::radarId));
        List<RadarRwrWarning> snapshot = List.copyOf(warnings);
        if (snapshot.isEmpty()) {
            warningsByReceiver.remove(receiverId);
        } else {
            warningsByReceiver.put(receiverId, snapshot);
        }
        return snapshot;
    }

    /** Latest warnings for one receiver. */
    public List<RadarRwrWarning> warnings(String receiverId) {
        List<RadarRwrWarning> current = receiverId == null
                ? null : warningsByReceiver.get(receiverId);
        return current == null ? List.of() : current;
    }

    /** Every receiver's warnings merged, strongest threat first. */
    public List<RadarRwrWarning> warnings() {
        if (warningsByReceiver.isEmpty()) {
            return List.of();
        }
        List<RadarRwrWarning> merged = new ArrayList<>();
        warningsByReceiver.values().forEach(merged::addAll);
        merged.sort(Comparator.comparingDouble(RadarRwrWarning::threatLevel).reversed()
                .thenComparing(RadarRwrWarning::radarId));
        return List.copyOf(merged);
    }

    /** Latest alert events for one marked receiver, including rejected evaluations. */
    public List<RadarRwrAlert> alerts(String receiverId) {
        List<RadarRwrAlert> current = receiverId == null
                ? null : alertsByReceiver.get(receiverId);
        return current == null ? List.of() : current;
    }

    public void clear() {
        warningsByReceiver.clear();
        alertsByReceiver.clear();
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    private static Vec3d normalize(Vec3d value, Vec3d fallback) {
        double length = length(value);
        return length > 1.0e-9
                ? new Vec3d(value.x() / length, value.y() / length, value.z() / length)
                : fallback;
    }

    private static double length(Vec3d value) {
        return Math.sqrt(value.x() * value.x()
                + value.y() * value.y()
                + value.z() * value.z());
    }
}
