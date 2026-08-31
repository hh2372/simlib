package com.verr1.simlib.core.radar;

import java.util.Objects;

/**
 * Neutral target metadata attached to radar states, echoes and tracks. The core stores the
 * attributes independently of physical surfaces so a platform layer can tag an entity
 * without changing its geometry or RCS.
 */
public record RadarTargetAttributes(
        TargetFaction faction,
        RadarTargetType targetType,
        double threatLevel,
        String displayName
) {
    public static final RadarTargetAttributes UNKNOWN = new RadarTargetAttributes(
            TargetFaction.UNKNOWN, RadarTargetType.UNKNOWN, 0.0, ""
    );

    public RadarTargetAttributes {
        faction = faction == null ? TargetFaction.UNKNOWN : faction;
        targetType = targetType == null ? RadarTargetType.UNKNOWN : targetType;
        threatLevel = Double.isFinite(threatLevel)
                ? Math.max(0.0, Math.min(1.0, threatLevel)) : 0.0;
        displayName = displayName == null ? "" : displayName;
    }

    public static RadarTargetAttributes of(
            TargetFaction faction,
            RadarTargetType targetType,
            double threatLevel
    ) {
        return new RadarTargetAttributes(faction, targetType, threatLevel, "");
    }

    public boolean friendly() {
        return faction == TargetFaction.FRIEND;
    }

    public boolean hostileOrUnknown() {
        return !friendly() && faction != TargetFaction.NEUTRAL;
    }

    public RadarTargetAttributes withDisplayName(String name) {
        return new RadarTargetAttributes(
                faction, targetType, threatLevel, Objects.requireNonNull(name, "name")
        );
    }
}
