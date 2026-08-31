package com.verr1.simlib.core.body;


import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodBlock;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;

import java.util.List;
import java.util.Objects;

/**
 * Runtime sensor entity backed by six-face LOD textures plus optional authoritative faces.
 * Far-field sensor queries use {@code texture}/{@code textureLods}; resolvable near-field IR
 * frames and radar cells may project {@code rawFaces} directly so depth layers and separated
 * scattering regions remain correct at oblique views.
 */
public record PhysicalCubeEntity(
        String entityId,
        Type type,
        BodyBounds bounds,
        BodyTransformSnapshot transform,
        SixFaceSignalTexture texture,
        List<ExposedGridFace> rawFaces,
        List<SixFaceSignalTexture> textureLods
) {
    public PhysicalCubeEntity(
            String entityId,
            Type type,
            BodyBounds bounds,
            BodyTransformSnapshot transform,
            SixFaceSignalTexture texture
    ) {
        this(entityId, type, bounds, transform, texture, List.of(), List.of(texture));
    }

    public PhysicalCubeEntity(
            String entityId,
            Type type,
            BodyBounds bounds,
            BodyTransformSnapshot transform,
            SixFaceSignalTexture texture,
            List<ExposedGridFace> rawFaces
    ) {
        this(entityId, type, bounds, transform, texture, rawFaces, List.of(texture));
    }

    public PhysicalCubeEntity {
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(transform, "transform");
        Objects.requireNonNull(texture, "texture");
        rawFaces = List.copyOf(Objects.requireNonNull(rawFaces, "rawFaces"));
        textureLods = normalizeLods(texture, textureLods);
    }

    public static PhysicalCubeEntity fromLodBlock(String entityId, BodyBounds bounds, LodBlock block, int resolution) {
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(resolution);
        texture.fillUniformTemperature(block.temperatureKelvin(), block.depth(), true);
        return new PhysicalCubeEntity(
                entityId,
                Type.LOD_BLOCK,
                bounds,
                BodyTransformSnapshot.identity(bounds.center()),
                texture
        );
    }

    public PhysicalCubeEntity copy() {
        List<SixFaceSignalTexture> copiedLods = textureLods.stream()
                .map(SixFaceSignalTexture::copy)
                .toList();
        SixFaceSignalTexture primary = copiedLods.isEmpty() ? texture.copy() : copiedLods.get(0);
        return new PhysicalCubeEntity(entityId, type, bounds, transform, primary, rawFaces, copiedLods);
    }

    public float totalThermalSignal() {
        return texture.totalThermalSignal();
    }

    public float peakThermalSignal() {
        return texture.peakThermalSignal();
    }

    public SixFaceSignalTexture textureForDistance(double distance) {
        if (textureLods.size() <= 1) {
            return texture;
        }
        double scaledDistance = Math.max(0.0, distance) / Math.max(1.0, boundingRadius());
        int index = 0;
        double threshold = 8.0;
        while (index + 1 < textureLods.size() && scaledDistance > threshold) {
            index++;
            threshold *= 2.0;
        }
        return textureLods.get(index);
    }

    public double boundingRadius() {
        return Math.sqrt(
                bounds.sizeX() * bounds.sizeX()
                        + bounds.sizeY() * bounds.sizeY()
                        + bounds.sizeZ() * bounds.sizeZ()
        ) * 0.5;
    }

    private static List<SixFaceSignalTexture> normalizeLods(
            SixFaceSignalTexture texture,
            List<SixFaceSignalTexture> textureLods
    ) {
        if (textureLods == null || textureLods.isEmpty()) {
            return List.of(texture);
        }
        return List.copyOf(textureLods);
    }

    public enum Type {
        LOD_BLOCK,
        GLOWING_COLLISION_BOX,
        VOLUMETRIC_THERMAL_SOURCE,
        PHYSICAL_BODY
    }
}
