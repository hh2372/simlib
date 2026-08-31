package com.verr1.simlib.core.radar;

/** Lifecycle of one radar-guided weapon. */
public enum RadarWeaponState {
    IDLE,
    LAUNCHING,
    MID_COURSE,
    TERMINAL,
    IMPACT,
    MISS,
    FUEL_EXHAUSTED
}
