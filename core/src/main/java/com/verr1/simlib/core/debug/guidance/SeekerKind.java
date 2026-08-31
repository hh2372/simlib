package com.verr1.simlib.core.debug.guidance;

/** Seeker technology mounted on a simulation missile. */
public enum SeekerKind {
    RADAR,
    IR,
    /** No onboard seeker: homes on the fire-control data link plus inertial navigation. */
    DATALINK,
    /** Semi-active homing: passive receiver tracking fire-control illumination splash. */
    SARH,
    /** Anti-radiation: homes directly onto hostile emitter origins. */
    PASSIVE
}
