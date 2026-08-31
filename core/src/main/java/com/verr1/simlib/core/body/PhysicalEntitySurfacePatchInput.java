package com.verr1.simlib.core.body;


import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;
import com.verr1.simlib.core.body.BodyBounds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record PhysicalEntitySurfacePatchInput(
        String entityId,
        BodyBounds localBounds,
        List<ExposedGridFace> upsertFaces,
        List<ExposedGridFaceKey> removeFaces,
        int textureResolution,
        List<Integer> textureLodResolutions
) {
    public PhysicalEntitySurfacePatchInput(
            String entityId,
            BodyBounds localBounds,
            List<ExposedGridFace> upsertFaces,
            List<ExposedGridFaceKey> removeFaces,
            int textureResolution
    ) {
        this(entityId, localBounds, upsertFaces, removeFaces, textureResolution,
                defaultLodResolutions(textureResolution));
    }

    public PhysicalEntitySurfacePatchInput {
        Objects.requireNonNull(entityId, "entityId");
        if (entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        Objects.requireNonNull(localBounds, "localBounds");
        upsertFaces = List.copyOf(Objects.requireNonNull(upsertFaces, "upsertFaces"));
        removeFaces = List.copyOf(Objects.requireNonNull(removeFaces, "removeFaces"));
        if (textureResolution <= 0) {
            throw new IllegalArgumentException("textureResolution must be positive");
        }
        textureLodResolutions = normalizeLodResolutions(textureLodResolutions, textureResolution);
    }

    private static List<Integer> defaultLodResolutions(int textureResolution) {
        List<Integer> values = new ArrayList<>();
        int resolution = textureResolution;
        while (resolution > 1) {
            values.add(resolution);
            resolution = Math.max(1, resolution / 2);
        }
        values.add(1);
        return values;
    }

    private static List<Integer> normalizeLodResolutions(List<Integer> source, int textureResolution) {
        List<Integer> values = new ArrayList<>();
        values.add(textureResolution);
        if (source != null) {
            for (Integer value : source) {
                if (value != null && value > 0) {
                    values.add(value);
                }
            }
        }
        values.add(1);
        return values.stream()
                .map(value -> Math.min(textureResolution, value))
                .distinct()
                .sorted(Comparator.reverseOrder())
                .toList();
    }
}
