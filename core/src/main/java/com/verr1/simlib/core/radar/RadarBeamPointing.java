package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

/**
 * Beam pointing helper shared by the controllers and by the emission recording in
 * {@code LodWorld}. Recording an emission needs the same direction the controller actually
 * queried, otherwise a marked RWR antenna would be tested against the platform nose instead of
 * the current sweep position.
 */
public final class RadarBeamPointing {
    private RadarBeamPointing() {
    }

    /**
     * Rotates {@code forward} by a scan azimuth around {@code up}, then by a scan elevation
     * around the resulting right axis. A positive elevation tilts the beam up, matching the
     * profile elevation range.
     */
    public static Vec3d of(Vec3d forward, Vec3d up, double azimuthRadians, double elevationRadians) {
        Vec3d safeForward = GameplayRadarMath.normalize(
                forward, new Vec3d(0.0, 0.0, 1.0)
        );
        Vec3d safeUp = GameplayRadarMath.normalize(up, new Vec3d(0.0, 1.0, 0.0));
        double azimuth = Double.isFinite(azimuthRadians) ? azimuthRadians : 0.0;
        double elevation = Double.isFinite(elevationRadians) ? elevationRadians : 0.0;
        Vec3d azimuthPointing = GameplayRadarMath.normalize(
                GameplayRadarMath.rotateAroundAxis(safeForward, safeUp, azimuth),
                safeForward
        );
        Vec3d right = GameplayRadarMath.normalize(
                GameplayRadarMath.cross(safeUp, safeForward),
                new Vec3d(1.0, 0.0, 0.0)
        );
        return GameplayRadarMath.normalize(
                GameplayRadarMath.rotateAroundAxis(azimuthPointing, right, -elevation),
                azimuthPointing
        );
    }
}
