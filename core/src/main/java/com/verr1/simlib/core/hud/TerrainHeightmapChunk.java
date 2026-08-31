package com.verr1.simlib.core.hud;

import java.util.Arrays;
import java.util.Objects;

/**
 * Compact per-chunk terrain height field for client-side fake clutter. Each cell stores one
 * short height plus one byte of flags; this is intentionally much smaller than the full
 * LOD terrain or the authoritative server clutter raster.
 */
public record TerrainHeightmapChunk(
        String worldId,
        int chunkX,
        int chunkZ,
        int cellSize,
        long version,
        short[] heights,
        byte[] flags
) {
    public static final int CHUNK_EDGE = 16;
    public static final short NO_TERRAIN = Short.MIN_VALUE;
    public static final byte FLAG_WATER = 1;
    public static final byte FLAG_CANOPY = 2;

    public TerrainHeightmapChunk {
        Objects.requireNonNull(worldId, "worldId");
        if (cellSize <= 0 || CHUNK_EDGE % cellSize != 0) {
            throw new IllegalArgumentException("cellSize must divide 16, got " + cellSize);
        }
        int expected = cellCountPerEdge(cellSize) * cellCountPerEdge(cellSize);
        short[] heightSource = Objects.requireNonNull(heights, "heights");
        if (heightSource.length != expected) {
            throw new IllegalArgumentException(
                    "heights length must be " + expected + ", got " + heightSource.length
            );
        }
        heights = Arrays.copyOf(heightSource, expected);
        byte[] flagSource = flags == null ? new byte[expected] : flags;
        if (flagSource.length != expected) {
            throw new IllegalArgumentException(
                    "flags length must be " + expected + ", got " + flagSource.length
            );
        }
        flags = Arrays.copyOf(flagSource, expected);
    }

    @Override
    public short[] heights() {
        return Arrays.copyOf(heights, heights.length);
    }

    @Override
    public byte[] flags() {
        return Arrays.copyOf(flags, flags.length);
    }

    public boolean isEmpty() {
        for (short height : heights) {
            if (height != NO_TERRAIN) {
                return false;
            }
        }
        return true;
    }

    public int cellCountPerEdge() {
        return cellCountPerEdge(cellSize);
    }

    public int cellIndex(int localCellX, int localCellZ) {
        int edge = cellCountPerEdge();
        return localCellZ * edge + localCellX;
    }

    public int cellWorldX(int localCellX) {
        return chunkX * CHUNK_EDGE + localCellX * cellSize + cellSize / 2;
    }

    public int cellWorldZ(int localCellZ) {
        return chunkZ * CHUNK_EDGE + localCellZ * cellSize + cellSize / 2;
    }

    public String key() {
        return worldId + ":" + chunkX + ":" + chunkZ;
    }

    private static int cellCountPerEdge(int cellSize) {
        return CHUNK_EDGE / cellSize;
    }
}
