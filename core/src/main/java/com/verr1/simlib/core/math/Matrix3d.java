package com.verr1.simlib.core.math;

public record Matrix3d(
        double m00,
        double m01,
        double m02,
        double m10,
        double m11,
        double m12,
        double m20,
        double m21,
        double m22
) {
    private static final double EPSILON = 1.0e-9;
    public static final Matrix3d IDENTITY = new Matrix3d(
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0
    );

    public Matrix3d {
        requireFinite(m00, "m00");
        requireFinite(m01, "m01");
        requireFinite(m02, "m02");
        requireFinite(m10, "m10");
        requireFinite(m11, "m11");
        requireFinite(m12, "m12");
        requireFinite(m20, "m20");
        requireFinite(m21, "m21");
        requireFinite(m22, "m22");
        m00 = cleanZero(m00);
        m01 = cleanZero(m01);
        m02 = cleanZero(m02);
        m10 = cleanZero(m10);
        m11 = cleanZero(m11);
        m12 = cleanZero(m12);
        m20 = cleanZero(m20);
        m21 = cleanZero(m21);
        m22 = cleanZero(m22);
    }

    public static Matrix3d fromRowMajor(double[] values) {
        if (values == null) {
            throw new NullPointerException("values");
        }
        if (values.length != 9) {
            throw new IllegalArgumentException("row-major matrix must contain exactly 9 values");
        }
        return new Matrix3d(
                values[0], values[1], values[2],
                values[3], values[4], values[5],
                values[6], values[7], values[8]
        );
    }

    public Vec3d transform(Vec3d vector) {
        if (vector == null) {
            throw new NullPointerException("vector");
        }
        return new Vec3d(
                m00 * vector.x() + m01 * vector.y() + m02 * vector.z(),
                m10 * vector.x() + m11 * vector.y() + m12 * vector.z(),
                m20 * vector.x() + m21 * vector.y() + m22 * vector.z()
        );
    }

    public boolean isOrthonormal(double tolerance) {
        double t = Math.max(0.0, tolerance);
        Vec3d c0 = new Vec3d(m00, m10, m20);
        Vec3d c1 = new Vec3d(m01, m11, m21);
        Vec3d c2 = new Vec3d(m02, m12, m22);
        return Math.abs(length(c0) - 1.0) <= t
                && Math.abs(length(c1) - 1.0) <= t
                && Math.abs(length(c2) - 1.0) <= t
                && Math.abs(dot(c0, c1)) <= t
                && Math.abs(dot(c0, c2)) <= t
                && Math.abs(dot(c1, c2)) <= t;
    }

    public Matrix3d normalizedOrthonormal() {
        Vec3d x = normalize(new Vec3d(m00, m10, m20), "first matrix column");
        Vec3d ySource = new Vec3d(m01, m11, m21);
        Vec3d y = subtract(ySource, scale(x, dot(ySource, x)));
        y = normalize(y, "second matrix column");
        Vec3d z = cross(x, y);
        z = normalize(z, "third matrix column");

        Vec3d zSource = new Vec3d(m02, m12, m22);
        if (dot(z, zSource) < 0.0) {
            z = scale(z, -1.0);
            y = scale(y, -1.0);
        }

        return new Matrix3d(
                x.x(), y.x(), z.x(),
                x.y(), y.y(), z.y(),
                x.z(), y.z(), z.z()
        );
    }

    public Quaterniond toQuaternion() {
        Matrix3d matrix = isOrthonormal(1.0e-6) ? this : normalizedOrthonormal();
        double trace = matrix.m00 + matrix.m11 + matrix.m22;
        double x;
        double y;
        double z;
        double w;
        if (trace > 0.0) {
            double s = Math.sqrt(trace + 1.0) * 2.0;
            w = 0.25 * s;
            x = (matrix.m21 - matrix.m12) / s;
            y = (matrix.m02 - matrix.m20) / s;
            z = (matrix.m10 - matrix.m01) / s;
        } else if (matrix.m00 > matrix.m11 && matrix.m00 > matrix.m22) {
            double s = Math.sqrt(1.0 + matrix.m00 - matrix.m11 - matrix.m22) * 2.0;
            w = (matrix.m21 - matrix.m12) / s;
            x = 0.25 * s;
            y = (matrix.m01 + matrix.m10) / s;
            z = (matrix.m02 + matrix.m20) / s;
        } else if (matrix.m11 > matrix.m22) {
            double s = Math.sqrt(1.0 + matrix.m11 - matrix.m00 - matrix.m22) * 2.0;
            w = (matrix.m02 - matrix.m20) / s;
            x = (matrix.m01 + matrix.m10) / s;
            y = 0.25 * s;
            z = (matrix.m12 + matrix.m21) / s;
        } else {
            double s = Math.sqrt(1.0 + matrix.m22 - matrix.m00 - matrix.m11) * 2.0;
            w = (matrix.m10 - matrix.m01) / s;
            x = (matrix.m02 + matrix.m20) / s;
            y = (matrix.m12 + matrix.m21) / s;
            z = 0.25 * s;
        }
        return normalizeQuaternion(new Quaterniond(x, y, z, w));
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }

    private static double cleanZero(double value) {
        return value == 0.0 ? 0.0 : value;
    }

    private static Quaterniond normalizeQuaternion(Quaterniond quaternion) {
        double length = Math.sqrt(
                quaternion.x() * quaternion.x()
                        + quaternion.y() * quaternion.y()
                        + quaternion.z() * quaternion.z()
                        + quaternion.w() * quaternion.w()
        );
        if (length <= EPSILON) {
            throw new IllegalArgumentException("rotation quaternion length is too small");
        }
        return new Quaterniond(
                quaternion.x() / length,
                quaternion.y() / length,
                quaternion.z() / length,
                quaternion.w() / length
        );
    }

    private static Vec3d normalize(Vec3d vector, String name) {
        double length = length(vector);
        if (length <= EPSILON) {
            throw new IllegalArgumentException(name + " length is too small");
        }
        return scale(vector, 1.0 / length);
    }

    private static double length(Vec3d vector) {
        return Math.sqrt(dot(vector, vector));
    }

    private static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static Vec3d cross(Vec3d a, Vec3d b) {
        return new Vec3d(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x()
        );
    }

    private static Vec3d subtract(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() - b.x(), a.y() - b.y(), a.z() - b.z());
    }

    private static Vec3d scale(Vec3d vector, double factor) {
        return new Vec3d(vector.x() * factor, vector.y() * factor, vector.z() * factor);
    }
}
