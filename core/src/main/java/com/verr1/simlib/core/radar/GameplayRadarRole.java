package com.verr1.simlib.core.radar;

/** Gameplay-level radar installation role. */
public enum GameplayRadarRole {
    SEARCH,
    FIRE_CONTROL,
    ACTIVE_SEEKER,
    /** Missile receiver homing on fire-control illumination (no own transmitter). */
    SEMI_ACTIVE_SEEKER,
    /** Anti-radiation seeker homing directly onto hostile emitters. */
    PASSIVE_SEEKER
}
