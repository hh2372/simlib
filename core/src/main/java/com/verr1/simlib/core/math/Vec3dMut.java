package com.verr1.simlib.core.math;


import com.verr1.simlib.core.propagation.VisibilityEstimator;
/**
 * Mutable companion to {@link Vec3d} for hot-path arithmetic.
 * Eliminates object allocation in inner loops at the cost of requiring
 * manual lifecycle management.  Every mutating method returns {@code this}
 * so that callers can chain operations.
 *
 * <p>Thread-safety: instances are NOT thread-safe.  Each thread / query
 * should maintain its own scratch instance(s).</p>
 */
public final class Vec3dMut {
    public double x;
    public double y;
    public double z;

    public Vec3dMut() {
    }

    public Vec3dMut(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public Vec3dMut(Vec3d v) {
        this.x = v.x();
        this.y = v.y();
        this.z = v.z();
    }

    // ---- factories ---------------------------------------------------------

    public static Vec3dMut from(Vec3d v) {
        return new Vec3dMut(v.x(), v.y(), v.z());
    }

    // ---- setters -----------------------------------------------------------

    public Vec3dMut set(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
        return this;
    }

    public Vec3dMut set(Vec3d v) {
        this.x = v.x();
        this.y = v.y();
        this.z = v.z();
        return this;
    }

    public Vec3dMut set(Vec3dMut v) {
        this.x = v.x;
        this.y = v.y;
        this.z = v.z;
        return this;
    }

    // ---- conversion --------------------------------------------------------

    public Vec3d toImmutable() {
        return new Vec3d(x, y, z);
    }

    // ---- mutable arithmetic (writes result into this) ----------------------

    /** this = a + b */
    public Vec3dMut add(Vec3d a, Vec3d b) {
        this.x = a.x() + b.x();
        this.y = a.y() + b.y();
        this.z = a.z() + b.z();
        return this;
    }

    /** this = a + b */
    public Vec3dMut add(Vec3dMut a, Vec3dMut b) {
        this.x = a.x + b.x;
        this.y = a.y + b.y;
        this.z = a.z + b.z;
        return this;
    }

    /** this += v */
    public Vec3dMut addLocal(Vec3dMut v) {
        this.x += v.x;
        this.y += v.y;
        this.z += v.z;
        return this;
    }

    /** this -= v */
    public Vec3dMut subtractLocal(Vec3dMut v) {
        this.x -= v.x;
        this.y -= v.y;
        this.z -= v.z;
        return this;
    }

    /** this = a * scalar */
    public Vec3dMut scale(Vec3d a, double s) {
        this.x = a.x() * s;
        this.y = a.y() * s;
        this.z = a.z() * s;
        return this;
    }

    /** this = a * scalar */
    public Vec3dMut scale(Vec3dMut a, double s) {
        this.x = a.x * s;
        this.y = a.y * s;
        this.z = a.z * s;
        return this;
    }

    /** this = normalized(a); throws if length ~ 0 */
    public Vec3dMut normalize(Vec3dMut a) {
        double len = Math.sqrt(a.x * a.x + a.y * a.y + a.z * a.z);
        double inv = 1.0 / len;
        this.x = a.x * inv;
        this.y = a.y * inv;
        this.z = a.z * inv;
        return this;
    }

    /** this = normalized(v); throws if length ~ 0 */
    public Vec3dMut normalize(Vec3d v) {
        double len = Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
        double inv = 1.0 / len;
        this.x = v.x() * inv;
        this.y = v.y() * inv;
        this.z = v.z() * inv;
        return this;
    }

    // ---- pure functions (no mutation of this) ------------------------------

    public double dot(Vec3dMut v) {
        return this.x * v.x + this.y * v.y + this.z * v.z;
    }

    public double dot(Vec3d v) {
        return this.x * v.x() + this.y * v.y() + this.z * v.z();
    }

    public static double dot(Vec3dMut a, Vec3dMut b) {
        return a.x * b.x + a.y * b.y + a.z * b.z;
    }

    public double lengthSq() {
        return x * x + y * y + z * z;
    }

    public double length() {
        return Math.sqrt(lengthSq());
    }

    // ---- helper used by ConePatchSignalQuery / VisibilityEstimator ---------

    /** this = a × b (cross product writes into this) */
    public Vec3dMut cross(Vec3dMut a, Vec3dMut b) {
        double cx = a.y * b.z - a.z * b.y;
        double cy = a.z * b.x - a.x * b.z;
        double cz = a.x * b.y - a.y * b.x;
        this.x = cx;
        this.y = cy;
        this.z = cz;
        return this;
    }

    public Vec3dMut cross(Vec3d a, Vec3d b) {
        double cx = a.y() * b.z() - a.z() * b.y();
        double cy = a.z() * b.x() - a.x() * b.z();
        double cz = a.x() * b.y() - a.y() * b.x();
        this.x = cx;
        this.y = cy;
        this.z = cz;
        return this;
    }
}
