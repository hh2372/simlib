package com.verr1.simlib.core.hud;

/** Z-order groups for HUD rendering. Platform adapters sort by this order. */
public enum HudLayer {
    BACKGROUND,
    RADAR_PPI,
    /** Independent ship/target vector elements, drawn above the PPI phosphor. */
    RADAR_TARGET,
    IR_IMAGE,
    WORLD_BOX,
    CONTACTS,
    WEAPON,
    RWR,
    OVERLAY
}
