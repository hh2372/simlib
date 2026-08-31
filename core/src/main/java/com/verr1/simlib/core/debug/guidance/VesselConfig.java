package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.TargetFaction;

import java.util.List;
import java.util.Objects;

/** Declaration of one guidance-range vessel: any physical entity target. */
public record VesselConfig(
        String id,
        VesselArchetype archetype,
        Vec3d start,
        List<Vec3d> waypoints,
        double speedMps,
        TargetFaction faction
) {
    public VesselConfig {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        archetype = archetype == null ? VesselArchetype.SHIP : archetype;
        Objects.requireNonNull(start, "start");
        waypoints = waypoints == null || waypoints.isEmpty()
                ? List.of(start) : List.copyOf(waypoints);
        speedMps = Double.isFinite(speedMps) && speedMps > 0.0 ? speedMps : 5.0;
        faction = faction == null ? TargetFaction.HOSTILE : faction;
    }

    public VesselConfig(String id, VesselArchetype archetype, Vec3d start, List<Vec3d> waypoints, double speedMps) {
        this(id, archetype, start, waypoints, speedMps, TargetFaction.HOSTILE);
    }
}
