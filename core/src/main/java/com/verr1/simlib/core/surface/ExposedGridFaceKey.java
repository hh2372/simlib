package com.verr1.simlib.core.surface;

import com.verr1.simlib.core.signal.SensorFace;

import java.util.Objects;

public record ExposedGridFaceKey(
        int blockX,
        int blockY,
        int blockZ,
        SensorFace face
) {
    public ExposedGridFaceKey {
        Objects.requireNonNull(face, "face");
    }

    public static ExposedGridFaceKey of(ExposedGridFace face) {
        Objects.requireNonNull(face, "face");
        return new ExposedGridFaceKey(face.blockX(), face.blockY(), face.blockZ(), face.face());
    }
}
