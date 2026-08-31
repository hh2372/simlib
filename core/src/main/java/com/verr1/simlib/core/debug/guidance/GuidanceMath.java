package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

/** Small vector helpers kept inside the guidance package (core math has no public algebra). */
final class GuidanceMath {
    private GuidanceMath() {
    }

    static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    static Vec3d subtract(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    static Vec3d scale(Vec3d a, double s) {
        return new Vec3d(a.x() * s, a.y() * s, a.z() * s);
    }

    static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x()
        );
    }

    static double length(Vec3d a) {
        return Math.sqrt(dot(a, a));
    }

    static Vec3d normalize(Vec3d a, Vec3d fallback) {
        double length = length(a);
        return length > 1.0e-12 ? scale(a, 1.0 / length) : fallback;
    }

    static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }
}
