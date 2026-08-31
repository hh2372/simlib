package com.verr1.simlib.core.debug.guidance;

/** Missile lifecycle and terminal states for the guidance verification simulation. */
public enum MissileState {
    FLYING,
    HIT,
    MISS_TIMEOUT,
    CRASHED
}
