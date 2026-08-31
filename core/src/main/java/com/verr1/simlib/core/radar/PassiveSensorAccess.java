package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.List;
import java.util.Optional;

/**
 * World access bundle for passive receivers (semi-active and anti-radiation seekers):
 * the live emission list, designated-target lookup and a two-legged LOS check. The
 * hosting {@code LodWorld} wires this to its frame-captured context so a controller
 * never reads mutable world state directly.
 */
public interface PassiveSensorAccess {
    /** Active emissions aged against the caller's clock (3 s TTL). */
    List<RadarEmission> emissions(long nowNanos);

    /** World-state of a radar target (position/velocity/RCS/attributes). */
    Optional<RadarTargetState> target(String targetId);

    /**
     * True when the straight segment has no terrain or dynamic occlusion. {@code ignoreEntityId}
     * excludes that entity's own hull (the target never occludes its own reflection or emission).
     */
    boolean losClear(Vec3d from, Vec3d to, String ignoreEntityId);

    /**
     * Two-exclusion variant: additionally ignores the seeker/missile's own body. Without it a
     * physical missile body sitting at (or, with pose extrapolation, just ahead of) the seeker
     * origin shades the receive/illumination legs and blinks the track.
     */
    default boolean losClear(Vec3d from, Vec3d to, String ignoreEntityId, String seekerSourceEntityId) {
        return losClear(from, to, ignoreEntityId);
    }
}
