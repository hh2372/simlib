package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.Objects;

/**
 * One dihedral corner scatterer in entity-local coordinates. Two perpendicular exposed
 * plates retro-reflect strongly toward any radar inside the wedge spanned by their
 * outward normals; flat-plate face models cannot reproduce this, so the feature is
 * carried explicitly alongside the LOD textures.
 */
public record RadarScatterer(
        Vec3d localPosition,
        Vec3d edgeDirection,
        Vec3d bisector,
        Vec3d plateNormalA,
        Vec3d plateNormalB,
        double apertureProductSquareMeters,
        double combinedReflectivity,
        SensorFace faceA,
        SensorFace faceB
) {
    private static final double EPSILON = 1.0e-9;
    private static final double DIHEDRAL_PATTERN_EXPONENT = 2.0;
    private static final double MAX_GEOMETRIC_GAIN = 64.0;

    public RadarScatterer {
        Objects.requireNonNull(localPosition, "localPosition");
        Objects.requireNonNull(edgeDirection, "edgeDirection");
        Objects.requireNonNull(bisector, "bisector");
        Objects.requireNonNull(plateNormalA, "plateNormalA");
        Objects.requireNonNull(plateNormalB, "plateNormalB");
        Objects.requireNonNull(faceA, "faceA");
        Objects.requireNonNull(faceB, "faceB");
        apertureProductSquareMeters = Double.isFinite(apertureProductSquareMeters)
                ? Math.max(0.0, apertureProductSquareMeters) : 0.0;
        combinedReflectivity = Double.isFinite(combinedReflectivity)
                ? Math.max(0.0, combinedReflectivity) : 0.0;
    }

    /**
     * Monostatic angular response [0..1] for a local-space unit direction from the
     * scatterer toward the radar. Zero outside the wedge of the two plate normals
     * and along the edge axis.
     */
    public double aspectResponse(Vec3d localDirectionToRadar) {
        double alongEdge = dot(localDirectionToRadar, edgeDirection);
        Vec3d planar = new Vec3d(
                localDirectionToRadar.x() - edgeDirection.x() * alongEdge,
                localDirectionToRadar.y() - edgeDirection.y() * alongEdge,
                localDirectionToRadar.z() - edgeDirection.z() * alongEdge
        );
        double planarLength = Math.sqrt(dot(planar, planar));
        if (planarLength <= EPSILON) {
            return 0.0;
        }
        Vec3d direction = new Vec3d(
                planar.x() / planarLength,
                planar.y() / planarLength,
                planar.z() / planarLength
        );
        if (dot(direction, plateNormalA) < 0.0 || dot(direction, plateNormalB) < 0.0) {
            return 0.0;
        }
        double alignment = Math.max(0.0, dot(direction, bisector));
        return Math.pow(alignment, DIHEDRAL_PATTERN_EXPONENT);
    }

    /**
     * Physical-optics dihedral cross-section, wavelength dependent but clamped so a
     * 1m voxel corner cannot outshine the whole ship by orders of magnitude.
     */
    public double crossSection(double wavelengthMeters, Vec3d localDirectionToRadar) {
        double response = aspectResponse(localDirectionToRadar);
        if (response <= 0.0 || apertureProductSquareMeters <= 0.0 || combinedReflectivity <= 0.0) {
            return 0.0;
        }
        double geometricGain = Double.isFinite(wavelengthMeters) && wavelengthMeters > EPSILON
                ? 8.0 * Math.PI * square(apertureProductSquareMeters)
                        / square(wavelengthMeters) / Math.max(EPSILON, apertureProductSquareMeters)
                : MAX_GEOMETRIC_GAIN;
        return combinedReflectivity
                * apertureProductSquareMeters
                * response
                * Math.min(geometricGain, MAX_GEOMETRIC_GAIN);
    }

    private static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    private static double square(double value) {
        return value * value;
    }
}
