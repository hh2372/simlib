package com.verr1.simlib.core.world;

import java.util.List;
import java.util.Objects;

public record LodTerrainChunk(
        String worldId,
        int chunkX,
        int chunkZ,
        int cellSize,
        long version,
        List<LodTerrainCell> cells
) {
    public static final int DEFAULT_CELL_SIZE = 4;

    public LodTerrainChunk {
        Objects.requireNonNull(worldId, "worldId");
        if (cellSize <= 0) {
            throw new IllegalArgumentException("cellSize must be positive");
        }
        cells = List.copyOf(Objects.requireNonNull(cells, "cells"));
        version = contentVersion(chunkX, chunkZ, cellSize, cells);
    }

    public String key() {
        return key(worldId, chunkX, chunkZ);
    }

    public static String key(String worldId, int chunkX, int chunkZ) {
        return worldId + ":" + chunkX + ":" + chunkZ;
    }

    public boolean sameContent(LodTerrainChunk other) {
        return other != null
                && chunkX == other.chunkX
                && chunkZ == other.chunkZ
                && cellSize == other.cellSize
                && version == other.version
                && cells.equals(other.cells);
    }

    private static long contentVersion(int chunkX, int chunkZ, int cellSize, List<LodTerrainCell> cells) {
        long hash = 0xcbf29ce484222325L;
        hash = mix(hash, chunkX);
        hash = mix(hash, chunkZ);
        hash = mix(hash, cellSize);
        hash = mix(hash, cells.size());
        for (LodTerrainCell cell : cells) {
            hash = mix(hash, cell.localCellX());
            hash = mix(hash, cell.cellY());
            hash = mix(hash, cell.localCellZ());
            hash = mix(hash, cell.type().ordinal());
            hash = mix(hash, Float.floatToIntBits(cell.solidRatio()));
            hash = mix(hash, Float.floatToIntBits(cell.opaqueRatio()));
            hash = mix(hash, Float.floatToIntBits(cell.surfaceCoverage()));
            hash = mix(hash, cell.surfaceYMin());
            hash = mix(hash, cell.surfaceYMax());
            hash = mix(hash, Float.floatToIntBits(cell.skyVisibleRatio()));
            hash = mix(hash, cell.subcellMask());
        }
        return hash == 0L ? 1L : hash;
    }

    private static long mix(long hash, int value) {
        hash ^= value & 0xffffffffL;
        return hash * 0x100000001b3L;
    }
}
