package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/**
 * Deterministic seeker measurement noise for radar-family seekers (active radar, SARH,
 * anti-radiation): applies a small reproducible angular error to the raw bearing so the
 * missile's steering command is not the exact truth vector. The noise is a function of
 * (seekerId, tickEpoch, axis), so repeated calls in the same tick agree and successive
 * ticks decorrelate smoothly.
 */
final class SeekerAngleNoise {
    /** Default bearing error amplitude in radians (~0.16°, typical for an X-band seeker). */
    static final double DEFAULT_AMPLITUDE_RADIANS = 2.8e-3;

    private SeekerAngleNoise() {
    }

    /**
     * Perturbs {@code direction} by a deterministic small angle. Two independent
     * perpendicular components (azimuth and elevation wobble) are driven by two hash
     * streams so the resulting tip is a 2-D jitter, not a single-axis offset.
     */
    static Vec3d apply(Vec3d direction, String seekerId, long epochNanos, double amplitude) {
        if (amplitude <= 0.0 || !Double.isFinite(amplitude)) {
            return direction;
        }
        long azHash = mix(seekerId, epochNanos, 0x9E3779B9L);
        long elHash = mix(seekerId, epochNanos, 0xC2B2AE35L);
        double azimuthError = (hashUnit(azHash) * 2.0 - 1.0) * amplitude;
        double elevationError = (hashUnit(elHash) * 2.0 - 1.0) * amplitude;

        Vec3d up = Math.abs(direction.y()) < 0.9 ? new Vec3d(0.0, 1.0, 0.0) : new Vec3d(1.0, 0.0, 0.0);
        Vec3d right = GuidanceMath.normalize(GuidanceMath.cross(direction, up), up);
        Vec3d trueUp = GuidanceMath.cross(right, direction);

        Vec3d result = direction;
        result = GuidanceMath.add(result, GuidanceMath.scale(right, azimuthError));
        result = GuidanceMath.add(result, GuidanceMath.scale(trueUp, elevationError));
        return GuidanceMath.normalize(result, direction);
    }

    private static long mix(String seekerId, long epochNanos, long salt) {
        long h = seekerId.hashCode() * 31L + salt;
        h ^= epochNanos * 2654435761L;
        return h;
    }

    private static double hashUnit(long value) {
        long v = value;
        v = (v ^ (v >>> 16)) * 0x45D9F3BL;
        v = (v ^ (v >>> 16)) * 0x45D9F3BL;
        v = v ^ (v >>> 16);
        return (v & 0xFFFFFFFFL) / (double) 0xFFFFFFFFL;
    }
}
