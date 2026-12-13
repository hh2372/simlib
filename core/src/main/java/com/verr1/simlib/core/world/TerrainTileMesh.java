package com.verr1.simlib.core.world;

import java.util.Objects;

/**
 * Compact indexed terrain mesh for one independently streamable render tile.
 *
 * <p>Positions are stored in units of positionScale metres. X/Z are relative to the
 * tile origin while Y is relative to world Y=0. Colors are RGBA bytes. Four
 * vertices and six indices are emitted for every greedy-merged quad.</p>
 */
public record TerrainTileMesh(
        int tileX,
        int tileZ,
        int tileChunks,
        int lodStep,
        long terrainVersion,
        long contentVersion,
        short[] positions,
        byte[] colors,
        int[] indices,
        float minY,
        float maxY,
        float positionScale
) {
    public TerrainTileMesh(int tileX, int tileZ, int tileChunks, int lodStep, long terrainVersion,
                           long contentVersion, short[] positions, byte[] colors, int[] indices,
                           float minY, float maxY) {
        this(tileX,tileZ,tileChunks,lodStep,terrainVersion,contentVersion,positions,colors,indices,
                minY,maxY,POSITION_SCALE);
    }

    public static final float POSITION_SCALE = 2.0f;

    public TerrainTileMesh {
        if (tileChunks <= 0) {
            throw new IllegalArgumentException("tileChunks must be positive");
        }
        if (lodStep <= 0) {
            throw new IllegalArgumentException("lodStep must be positive");
        }
        positions = Objects.requireNonNull(positions, "positions");
        colors = Objects.requireNonNull(colors, "colors");
        indices = Objects.requireNonNull(indices, "indices");
        if (positions.length % 3 != 0) {
            throw new IllegalArgumentException("positions must contain xyz triples");
        }
        int vertices = positions.length / 3;
        if (colors.length != vertices * 4) {
            throw new IllegalArgumentException("colors must contain one RGBA tuple per vertex");
        }
        for (int index : indices) {
            if (index < 0 || index >= vertices) {
                throw new IllegalArgumentException("index outside vertex array: " + index);
            }
        }
        positions = positions.clone();
        colors = colors.clone();
        indices = indices.clone();
    }

    public int vertexCount() {
        return positions.length / 3;
    }

    public int indexCount() {
        return indices.length;
    }

    public int faceCount() {
        return indices.length / 6;
    }

    public float originX() {
        return tileX * tileChunks * 16.0f;
    }

    public float originZ() {
        return tileZ * tileChunks * 16.0f;
    }

    public static TerrainTileMesh empty(
            int tileX,
            int tileZ,
            int tileChunks,
            int lodStep,
            long terrainVersion,
            long contentVersion
    ) {
        return new TerrainTileMesh(
                tileX,
                tileZ,
                tileChunks,
                lodStep,
                terrainVersion,
                contentVersion,
                new short[0],
                new byte[0],
                new int[0],
                0.0f,
                0.0f
        );
    }
}
