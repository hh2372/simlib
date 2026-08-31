package com.verr1.simlib.core.radar;

/** Operational mode; measurements and track values remain continuous across these modes. */
public enum GameplayRadarMode {
    SEARCH,
    TRACK_WHILE_SCAN,
    ACQUIRE,
    SINGLE_TARGET_TRACK,
    SEEKER_SEARCH,
    SEEKER_TRACK,
    COAST,
    LOST
}
