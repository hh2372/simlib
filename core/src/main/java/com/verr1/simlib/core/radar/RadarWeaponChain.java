package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Medium-fidelity weapon chain: launch permission, mid-course/terminal state machine,
 * terminal seeker handoff and impact/miss/fuel exhaustion settlement. The chain is
 * entity-ID addressed and deliberately does not own projectile ballistics or guidance
 * computation — prediction and lead belong to downstream gameplay modules.
 */
public final class RadarWeaponChain {
    private static final double TERMINAL_RANGE_METERS = 1_500.0;
    /** Terminal outcomes stay visible this long so the client can settle the display. */
    private static final long TERMINAL_RETENTION_NANOS = 10_000_000_000L;

    private final Map<String, Entry> weapons = new ConcurrentHashMap<>();
    private final RadarTargetMemory targetMemory;
    /** Per-world pluggable IFF for launch gating; defaults to faction-enum behavior. */
    private volatile IffPolicy iffPolicy = FactionIffPolicy.INSTANCE;

    public RadarWeaponChain() {
        this(null);
    }

    public RadarWeaponChain(RadarTargetMemory targetMemory) {
        this.targetMemory = targetMemory;
    }

    public void setIffPolicy(IffPolicy policy) {
        iffPolicy = Objects.requireNonNull(policy, "policy");
    }

    public IffPolicy iffPolicy() {
        return iffPolicy;
    }

    public RadarLaunchResult requestLaunch(RadarLaunchRequest request) {
        return requestLaunch(request, System.nanoTime());
    }

    /** Logical-clock variant: {@code nowNanos} drives launch and retention timestamps. */
    public RadarLaunchResult requestLaunch(RadarLaunchRequest request, long nowNanos) {
        Objects.requireNonNull(request, "request");
        String weaponId = request.weaponId();
        if (weapons.containsKey(weaponId)) {
            return new RadarLaunchResult(
                    weaponId, false, "weapon already active",
                    RadarWeaponState.LAUNCHING
            );
        }
        if (!request.locked()) {
            return new RadarLaunchResult(
                    weaponId, false, "no fire-control lock",
                    RadarWeaponState.IDLE
            );
        }
        if (!iffPolicy.isLockable(request.target())) {
            return new RadarLaunchResult(
                    weaponId, false, "friendly target rejected",
                    RadarWeaponState.IDLE
            );
        }
        long now = nowNanos;
        weapons.put(weaponId, new Entry(
                weaponId,
                request.targetId(),
                request.launcherRadarId(),
                request.maximumFlightSeconds(),
                now,
                now,
                null,
                RadarWeaponState.LAUNCHING
        ));
        return new RadarLaunchResult(
                weaponId, true, "launch authorized",
                RadarWeaponState.LAUNCHING
        );
    }

    public RadarWeaponStatus updateGuidance(RadarWeaponGuidanceUpdate update) {
        Objects.requireNonNull(update, "update");
        pruneCompleted(update.timestampNanos());
        Entry entry = weapons.get(update.weaponId());
        if (entry == null) {
            return new RadarWeaponStatus(
                    update.weaponId(), RadarWeaponState.IDLE, null,
                    null, 0L, update.timestampNanos()
            );
        }
        synchronized (entry) {
            if (entry.state == RadarWeaponState.IMPACT
                    || entry.state == RadarWeaponState.MISS
                    || entry.state == RadarWeaponState.FUEL_EXHAUSTED) {
                return entry.status();
            }
            long elapsed = Math.max(0L, update.timestampNanos() - entry.launchedNanos);
            if (elapsed * 1.0e-9 >= entry.maximumFlightSeconds) {
                entry.state = RadarWeaponState.FUEL_EXHAUSTED;
                entry.lastUpdateNanos = update.timestampNanos();
                return entry.status();
            }
            boolean terminal = update.terminalHandoffRequested()
                    || update.platform() != null
                    && distance(update.platform().origin(), update.target().position())
                    <= TERMINAL_RANGE_METERS;
            if (terminal && entry.handoff == null) {
                entry.handoff = handoff(
                        entry.targetId,
                        entry.launcherRadarId,
                        "weapon:" + entry.weaponId,
                        update.timestampNanos()
                );
            }
            entry.state = terminal ? RadarWeaponState.TERMINAL : RadarWeaponState.MID_COURSE;
            entry.lastUpdateNanos = update.timestampNanos();
            return entry.status();
        }
    }

    public RadarWeaponStatus finish(String weaponId, RadarWeaponState outcome) {
        return finish(weaponId, outcome, System.nanoTime());
    }

    /** Logical-clock variant: {@code nowNanos} is written as the settlement timestamp. */
    public RadarWeaponStatus finish(String weaponId, RadarWeaponState outcome, long nowNanos) {
        Objects.requireNonNull(weaponId, "weaponId");
        Entry entry = weapons.get(weaponId);
        if (entry == null) {
            return new RadarWeaponStatus(
                    weaponId, RadarWeaponState.IDLE, null, null, 0L, 0L
            );
        }
        synchronized (entry) {
            if (outcome == RadarWeaponState.IMPACT
                    || outcome == RadarWeaponState.MISS
                    || outcome == RadarWeaponState.FUEL_EXHAUSTED) {
                entry.state = outcome;
                entry.lastUpdateNanos = nowNanos;
            }
            return entry.status();
        }
    }

    /**
     * Removes terminal entries whose settlement is older than the retention window and
     * returns how many were removed. Called from {@link #updateGuidance} so it drains
     * naturally without any external timer.
     */
    public int pruneCompleted(long nowNanos) {
        int removed = 0;
        for (Entry entry : weapons.values()) {
            RadarWeaponState state = entry.state;
            if ((state == RadarWeaponState.IMPACT
                    || state == RadarWeaponState.MISS
                    || state == RadarWeaponState.FUEL_EXHAUSTED)
                    && nowNanos - entry.lastUpdateNanos > TERMINAL_RETENTION_NANOS
                    && weapons.remove(entry.weaponId, entry)) {
                removed++;
            }
        }
        return removed;
    }

    public RadarWeaponStatus status(String weaponId) {
        Entry entry = weaponId == null ? null : weapons.get(weaponId);
        return entry == null
                ? new RadarWeaponStatus(
                        weaponId, RadarWeaponState.IDLE, null, null, 0L, 0L
                )
                : entry.status();
    }

    public List<RadarWeaponStatus> statuses() {
        List<RadarWeaponStatus> result = new ArrayList<>(weapons.size());
        weapons.forEach((weaponId, entry) -> result.add(entry.status()));
        result.sort(Comparator.comparing(RadarWeaponStatus::weaponId));
        return List.copyOf(result);
    }

    public void clear() {
        weapons.clear();
    }

    private RadarTrackHandoff handoff(
            String targetId,
            String sourceRadarId,
            String targetRadarId,
            long timestampNanos
    ) {
        if (targetMemory != null) {
            return targetMemory.handoff(targetId, sourceRadarId, targetRadarId, timestampNanos);
        }
        return new RadarTrackHandoff(
                targetId, sourceRadarId, targetRadarId,
                RadarTrackHandoffStatus.COMPLETE, timestampNanos, true
        );
    }

    private static double distance(
            com.verr1.simlib.core.math.Vec3d left,
            com.verr1.simlib.core.math.Vec3d right
    ) {
        double dx = left.x() - right.x();
        double dy = left.y() - right.y();
        double dz = left.z() - right.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static final class Entry {
        private final String weaponId;
        private final String targetId;
        private final String launcherRadarId;
        private final double maximumFlightSeconds;
        private final long launchedNanos;
        private long lastUpdateNanos;
        private RadarTrackHandoff handoff;
        private RadarWeaponState state;

        private Entry(
                String weaponId,
                String targetId,
                String launcherRadarId,
                double maximumFlightSeconds,
                long launchedNanos,
                long lastUpdateNanos,
                RadarTrackHandoff handoff,
                RadarWeaponState state
        ) {
            this.weaponId = weaponId;
            this.targetId = targetId;
            this.launcherRadarId = launcherRadarId;
            this.maximumFlightSeconds = maximumFlightSeconds;
            this.launchedNanos = launchedNanos;
            this.lastUpdateNanos = lastUpdateNanos;
            this.handoff = handoff;
            this.state = state;
        }

        RadarWeaponStatus status() {
            return new RadarWeaponStatus(
                    weaponId, state, targetId, handoff,
                    launchedNanos, lastUpdateNanos
            );
        }
    }
}
