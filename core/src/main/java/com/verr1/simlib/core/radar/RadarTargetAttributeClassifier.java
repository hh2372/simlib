package com.verr1.simlib.core.radar;

/**
 * Neutral mapping from platform-observable vessel facts to radar target attributes. The rule
 * lives in the core so every platform submits the same identity/threat semantics and only has
 * to report neutral facts (crewed flag, hull volume, display name) instead of building the
 * record itself.
 */
public final class RadarTargetAttributeClassifier {
    /** Hull volume in blocks that already saturates the reported threat level. */
    public static final double THREAT_SATURATION_VOLUME_BLOCKS = 20_000.0;

    /** Threat floor for any tracked vessel so a detected hull is never reported as harmless. */
    public static final double MINIMUM_VESSEL_THREAT = 0.1;

    private RadarTargetAttributeClassifier() {
    }

    /**
     * Classifies a vessel-sized radar target. A vessel that currently carries a friendly crew
     * member is reported as {@link TargetFaction#FRIEND} so {@link RadarIff} refuses fire-control
     * locks on it; anything else stays {@link TargetFaction#UNKNOWN} until a gameplay layer
     * asserts a stronger identity.
     */
    public static RadarTargetAttributes forVessel(
            boolean friendlyCrewAboard,
            double hullVolumeBlocks,
            String displayName
    ) {
        TargetFaction faction = friendlyCrewAboard ? TargetFaction.FRIEND : TargetFaction.UNKNOWN;
        return new RadarTargetAttributes(
                faction,
                RadarTargetType.SHIP,
                vesselThreatLevel(hullVolumeBlocks),
                displayName == null ? "" : displayName
        );
    }

    /** Normalised threat level for a hull volume, clamped into the reported attribute range. */
    public static double vesselThreatLevel(double hullVolumeBlocks) {
        if (!Double.isFinite(hullVolumeBlocks) || hullVolumeBlocks <= 0.0) {
            return MINIMUM_VESSEL_THREAT;
        }
        double scaled = hullVolumeBlocks / THREAT_SATURATION_VOLUME_BLOCKS;
        return Math.max(MINIMUM_VESSEL_THREAT, Math.min(1.0, scaled));
    }
}
