package com.verr1.simlib.core.event;

import com.verr1.simlib.core.radar.RadarWeaponState;

import java.util.Objects;

/**
 * A radar weapon reached a terminal settlement (IMPACT, MISS or FUEL_EXHAUSTED). Emitted
 * once per weapon at the transition, from either the explicit finish entry or the
 * fuel-exhaustion path inside guidance update. Terminal entries remain queryable for their
 * retention window after the event.
 */
public record WeaponResolveEvent(
        String worldId,
        long timestampNanos,
        String weaponId,
        String targetId,
        RadarWeaponState outcome,
        Object payload
) implements SimlibEvent {
    /** Backward-compatible constructor without a hook payload. */
    public WeaponResolveEvent(
            String worldId,
            long timestampNanos,
            String weaponId,
            String targetId,
            RadarWeaponState outcome
    ) {
        this(worldId, timestampNanos, weaponId, targetId, outcome, null);
    }

    public WeaponResolveEvent {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(weaponId, "weaponId");
        Objects.requireNonNull(outcome, "outcome");
    }
}
