package com.verr1.simlib.core.radar;

/** Lifecycle of a radar-to-radar target handoff. */
public enum RadarTrackHandoffStatus {
    /** Track is claimed by one radar and waiting for a successor. */
    ACTIVE,
    /** Successor radar has taken over the same target ID. */
    COMPLETE,
    /** The target is not known to the shared track file. */
    REJECTED
}
