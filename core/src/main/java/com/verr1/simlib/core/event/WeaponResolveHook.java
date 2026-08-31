package com.verr1.simlib.core.event;

import com.verr1.simlib.core.radar.RadarWeaponState;

import java.util.Objects;

/**
 * Mutable, cancellable pre-settlement hook fired synchronously before a terminal weapon
 * outcome is committed. Listeners run on the <b>caller's thread</b> (the thread that invoked
 * the core entry point — for platform callers this is the game main thread), must be fast,
 * and must not call back into core write paths or sensor queries: the weapon chain may hold
 * internal locks while the hook runs.
 *
 * <p>{@link #setCanceled(true)} vetoes the settlement: the weapon keeps its current
 * (non-terminal) state and no {@link WeaponResolveEvent} is emitted. A later uncanceled
 * finish may still settle it. Instead of vetoing, a listener may also rewrite the outcome
 * to a different terminal state ({@link #setOutcome}) — e.g. downgrade IMPACT to MISS for
 * a protected target — or attach a payload ({@link #attachPayload}) that is carried into
 * the emitted {@link WeaponResolveEvent} for downstream settlement listeners (damage,
 * effects, scoring).</p>
 */
public final class WeaponResolveHook {
    private final String worldId;
    private final String weaponId;
    private final String targetId;
    private RadarWeaponState outcome;
    private final long timestampNanos;
    private boolean canceled;
    private Object payload;

    public WeaponResolveHook(
            String worldId,
            String weaponId,
            String targetId,
            RadarWeaponState outcome,
            long timestampNanos
    ) {
        this.worldId = Objects.requireNonNull(worldId, "worldId");
        this.weaponId = Objects.requireNonNull(weaponId, "weaponId");
        this.outcome = Objects.requireNonNull(outcome, "outcome");
        this.targetId = targetId;
        this.timestampNanos = timestampNanos;
    }

    public String worldId() {
        return worldId;
    }

    public String weaponId() {
        return weaponId;
    }

    /** Locked target id, may be null for weapons without a recorded target. */
    public String targetId() {
        return targetId;
    }

    /** Terminal outcome the settlement is about to commit (possibly rewritten). */
    public RadarWeaponState outcome() {
        return outcome;
    }

    /**
     * Rewrites the terminal outcome the settlement will commit. Only terminal states
     * (IMPACT, MISS, FUEL_EXHAUSTED) are accepted; anything else throws
     * {@link IllegalArgumentException}.
     */
    public void setOutcome(RadarWeaponState outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome != RadarWeaponState.IMPACT
                && outcome != RadarWeaponState.MISS
                && outcome != RadarWeaponState.FUEL_EXHAUSTED) {
            throw new IllegalArgumentException("outcome must be terminal: " + outcome);
        }
        this.outcome = outcome;
    }

    /**
     * Attaches an opaque downstream payload that is propagated into the emitted
     * {@link WeaponResolveEvent#payload()}. Core never inspects it; ownership and typing
     * are entirely the listener's.
     */
    public void attachPayload(Object payload) {
        this.payload = payload;
    }

    /** Payload attached via {@link #attachPayload}, null when none. */
    public Object payload() {
        return payload;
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
}
