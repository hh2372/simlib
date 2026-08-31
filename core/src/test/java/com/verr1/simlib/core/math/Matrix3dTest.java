package com.verr1.simlib.core.math;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Matrix3dTest {
    private static final double EPSILON = 1.0e-9;

    @Test
    void identityTransformsVectorAndConvertsToIdentityQuaternion() {
        Vec3d transformed = Matrix3d.IDENTITY.transform(new Vec3d(1.0, 2.0, 3.0));
        assertEquals(new Vec3d(1.0, 2.0, 3.0), transformed);

        Quaterniond quaternion = Matrix3d.IDENTITY.toQuaternion();
        assertEquals(0.0, quaternion.x(), EPSILON);
        assertEquals(0.0, quaternion.y(), EPSILON);
        assertEquals(0.0, quaternion.z(), EPSILON);
        assertEquals(1.0, quaternion.w(), EPSILON);
    }

    @Test
    void parsesRowMajorNinetyDegreeYaw() {
        Matrix3d matrix = Matrix3d.fromRowMajor(new double[]{
                0.0, 0.0, 1.0,
                0.0, 1.0, 0.0,
                -1.0, 0.0, 0.0
        });

        Vec3d transformed = matrix.transform(new Vec3d(1.0, 0.0, 0.0));
        assertEquals(0.0, transformed.x(), EPSILON);
        assertEquals(0.0, transformed.y(), EPSILON);
        assertEquals(-1.0, transformed.z(), EPSILON);

        Quaterniond quaternion = matrix.toQuaternion();
        assertEquals(0.0, quaternion.x(), EPSILON);
        assertEquals(Math.sqrt(0.5), quaternion.y(), EPSILON);
        assertEquals(0.0, quaternion.z(), EPSILON);
        assertEquals(Math.sqrt(0.5), quaternion.w(), EPSILON);
    }

    @Test
    void rejectsInvalidMatrixInput() {
        assertThrows(IllegalArgumentException.class, () -> Matrix3d.fromRowMajor(new double[8]));
        assertThrows(IllegalArgumentException.class, () -> new Matrix3d(
                1.0, 0.0, 0.0,
                0.0, Double.NaN, 0.0,
                0.0, 0.0, 1.0
        ));
    }

    @Test
    void normalizesSlightlyScaledRotationForQuaternion() {
        Matrix3d matrix = new Matrix3d(
                0.0, 0.0, 1.0001,
                0.0, 0.9999, 0.0,
                -1.0002, 0.0, 0.0
        );

        assertTrue(matrix.normalizedOrthonormal().isOrthonormal(1.0e-9));
        Quaterniond quaternion = matrix.toQuaternion();
        double length = Math.sqrt(
                quaternion.x() * quaternion.x()
                        + quaternion.y() * quaternion.y()
                        + quaternion.z() * quaternion.z()
                        + quaternion.w() * quaternion.w()
        );
        assertEquals(1.0, length, EPSILON);
    }
}
