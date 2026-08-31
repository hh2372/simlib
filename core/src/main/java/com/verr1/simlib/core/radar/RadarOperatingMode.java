package com.verr1.simlib.core.radar;

/**
 * Gameplay radar operating mode. Modes alter detection gates and beam behavior; they never
 * change the underlying physics profile, so switching modes keeps existing tracks alive.
 */
public enum RadarOperatingMode {
    /** Search / normal range-Doppler processing. */
    SRC,
    /** Pulse-Doppler: stationary clutter and near-zero closing contacts are suppressed. */
    PD,
    /** High Doppler notch: only fast closing contacts survive, strongest ground rejection. */
    HDN,
    /** Close-combat acquisition: wider acquisition cone and a slightly relaxed lock threshold. */
    ACM
}
