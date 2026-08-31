package com.verr1.simlib.core.surface;


import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.Objects;

/**
 * One authoritative exposed block face before it is mapped onto an entity bounding box.
 * Temperature is the only thermal input. Radar and infrared properties are derived after
 * the face is mapped onto the entity bounding box. {@code depth} is an optional additional
 * inward inset normalized to the entity size; the block-face coordinate itself supplies the
 * primary geometric depth.
 */
public record ExposedGridFace(
        int blockX,
        int blockY,
        int blockZ,
        SensorFace face,
        double temperatureKelvin,
        float depth,
        boolean exposed,
        String materialId,
        double areaSquareMeters
) {
    public ExposedGridFace(
            int blockX,
            int blockY,
            int blockZ,
            SensorFace face,
            double temperatureKelvin,
            float depth,
            boolean exposed,
            String materialId
    ) {
        this(
                blockX, blockY, blockZ, face, temperatureKelvin, depth, exposed,
                materialId, 1.0
        );
    }

    public ExposedGridFace(
            int blockX,
            int blockY,
            int blockZ,
            SensorFace face,
            double temperatureKelvin,
            float depth,
            boolean exposed
    ) {
        this(
                blockX, blockY, blockZ, face, temperatureKelvin, depth, exposed,
                SensorMaterialProfile.DEFAULT_ID, 1.0
        );
    }

    public ExposedGridFace {
        Objects.requireNonNull(face, "face");
        if (!Double.isFinite(temperatureKelvin) || temperatureKelvin < 0.0) {
            throw new IllegalArgumentException("temperatureKelvin must be finite and non-negative");
        }
        if (!Float.isFinite(depth)) {
            throw new IllegalArgumentException("depth must be finite");
        }
        depth = clamp01(depth);
        materialId = materialId == null || materialId.isBlank()
                ? SensorMaterialProfile.DEFAULT_ID
                : materialId;
        areaSquareMeters = Double.isFinite(areaSquareMeters)
                ? Math.max(0.0, areaSquareMeters)
                : 1.0;
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}
