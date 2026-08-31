package com.verr1.simlib.core.event;

import com.verr1.simlib.core.radar.RadarTargetState;

import java.util.Objects;

/**
 * Mutable, cancellable pre-launch hook fired synchronously before a radar weapon launch
 * request is admitted into the weapon chain. Listeners run on the <b>caller's thread</b>
 * (for platform callers this is the game main thread), must be fast, and must not call
 * back into core write paths or sensor queries.
 *
 * <p>{@link #setCanceled(true)} vetoes the launch: the weapon never enters the chain, no
 * status is tracked and the caller receives a rejected {@code RadarLaunchResult} carrying
 * {@link #cancelReason()}. This complements the built-in locked/IFF checks (which still
 * run for uncanceled launches) with a downstream-controlled permission point — e.g. ammo
 * inventory, protected targets or scenario rules.</p>
 */
public final class RadarLaunchHook {
    private final String worldId;
    private final String weaponId;
    private final String launcherRadarId;
    private final String targetId;
    private final RadarTargetState target;
    private final boolean locked;
    private final long timestampNanos;
    private boolean canceled;
    private String cancelReason = "";

    public RadarLaunchHook(
            String worldId,
            String weaponId,
            String launcherRadarId,
            String targetId,
            RadarTargetState target,
            boolean locked,
            long timestampNanos
    ) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
        this.weaponId = Objects.requireNonNull(weaponId, "weaponId");
        this.targetId = Objects.requireNonNull(targetId, "targetId");
        this.target = Objects.requireNonNull(target, "target");
        this.launcherRadarId = launcherRadarId;
        this.locked = locked;
        this.timestampNanos = timestampNanos;
    }

    public String worldId() {
        return worldId;
    }

    public String weaponId() {
        return weaponId;
    }

    /** Fire-control radar that reported the lock, may be null. */
    public String launcherRadarId() {
        return launcherRadarId;
    }

    public String targetId() {
        return targetId;
    }

    /** Target snapshot carried by the launch request. */
    public RadarTargetState target() {
        return target;
    }

    /** Caller-reported lock flag; the built-in chain still validates it after the hook. */
    public boolean locked() {
        return locked;
    }

    public long timestampNanos() {
        return timestampNanos;
    }

    public boolean isCanceled() {
        return canceled;
    }

    public void setCanceled(boolean canceled) {
        this.canceled = canceled;
    }

    /** Cancels the launch with a reason surfaced in the rejected {@code RadarLaunchResult}. */
    public void cancel(String reason) {
        this.canceled = true;
        this.cancelReason = reason == null ? "" : reason;
    }

    public String cancelReason() {
        return cancelReason;
    }
}
