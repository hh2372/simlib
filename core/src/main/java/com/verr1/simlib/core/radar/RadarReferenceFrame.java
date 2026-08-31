package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

import java.util.Objects;

/**
 * Stable reference pose used to express radar measurements. The radar still emits and
 * selects targets from its current pose, but reported range, azimuth and elevation are
 * corrected to this frame so a moving platform does not smear stationary targets into a
 * diagonal echo or flicker between range cells.
 */
public record RadarReferenceFrame(
        Vec3d origin,
        Vec3d forward,
        Vec3d up
) {
    public RadarReferenceFrame {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(forward, "forward");
        Objects.requireNonNull(up, "up");
    }

    public static RadarReferenceFrame of(
            Vec3d origin,
            Vec3d forward,
            Vec3d up
    ) {
        return new RadarReferenceFrame(origin, forward, up);
    }
}
