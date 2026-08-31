package com.verr1.simlib.core.surface;

import com.verr1.simlib.core.signal.SensorFace;

import java.util.List;
import java.util.Objects;

/**
 * A maximal rectangular aggregate of coplanar authoritative block faces that share a face
 * direction, exact plane, material and temperature. It is the geometry unit used by
 * near-field IR projection and by display reconstruction: instead of emitting thousands of
 * one-block quads, a flat deck becomes one large face patch while empty bounding-box
 * regions produce no patch at all (they stay transparent).
 */
public record SurfaceFacePatch(
        SensorFace face,
        int minU,
        int maxU,
        int minV,
        int maxV,
        double plane,
        double areaSquareMeters,
        double temperatureKelvin,
        String materialId,
        List<ExposedGridFace> faces
) {
    public SurfaceFacePatch {
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(materialId, "materialId");
        faces = List.copyOf(Objects.requireNonNull(faces, "faces"));
        if (minU > maxU || minV > maxV) {
            throw new IllegalArgumentException("patch cell range must be non-empty");
        }
        if (!Double.isFinite(plane)) {
            throw new IllegalArgumentException("plane must be finite");
        }
        if (!(areaSquareMeters > 0.0) || !Double.isFinite(areaSquareMeters)) {
            throw new IllegalArgumentException("areaSquareMeters must be finite and positive");
        }
        if (!Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0) {
            throw new IllegalArgumentException("temperatureKelvin must be finite and positive");
        }
    }

    public int cellCount() {
        return (maxU - minU + 1) * (maxV - minV + 1);
    }
}
