package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;

final class GameplayRadarMath {
    private static final double EPSILON = 1.0e-9;

    private GameplayRadarMath() {
    }

    static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    static Vec3d cross(Vec3d left, Vec3d right) {
        return new Vec3d(
                left.y() * right.z() - left.z() * right.y(),
                left.z() * right.x() - left.x() * right.z(),
                left.x() * right.y() - left.y() * right.x()
        );
    }

    static double length(Vec3d value) {
        return Math.sqrt(dot(value, value));
    }

    static Vec3d normalize(Vec3d value, Vec3d fallback) {
        double length = length(value);
        return length > EPSILON ? scale(value, 1.0 / length) : fallback;
    }

    static Vec3d rotateAroundAxis(Vec3d value, Vec3d axis, double angle) {
        Vec3d unitAxis = normalize(axis, new Vec3d(0.0, 1.0, 0.0));
        double cosine = Math.cos(angle);
        double sine = Math.sin(angle);
        return add(
                add(scale(value, cosine), scale(cross(unitAxis, value), sine)),
                scale(unitAxis, dot(unitAxis, value) * (1.0 - cosine))
        );
    }

    static Angles angles(Vec3d forwardValue, Vec3d upValue, Vec3d directionValue) {
        Vec3d forward = normalize(forwardValue, new Vec3d(0.0, 0.0, 1.0));
        Vec3d up = normalize(upValue, new Vec3d(0.0, 1.0, 0.0));
        Vec3d right = normalize(cross(up, forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d orthogonalUp = normalize(cross(forward, right), up);
        Vec3d direction = normalize(directionValue, forward);
        double ahead = dot(direction, forward);
        double side = dot(direction, right);
        double vertical = dot(direction, orthogonalUp);
        return new Angles(
                Math.atan2(side, ahead),
                Math.atan2(vertical, Math.sqrt(ahead * ahead + side * side)),
                Math.acos(Math.max(-1.0, Math.min(1.0, ahead)))
        );
    }

    static long elapsed(long now, long then) {
        return now >= then ? now - then : 0L;
    }

    record Angles(double azimuth, double elevation, double offBoresight) {
    }
}
