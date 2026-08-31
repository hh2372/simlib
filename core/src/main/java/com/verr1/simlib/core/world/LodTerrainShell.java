package com.verr1.simlib.core.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class LodTerrainShell {
    private static final int SURFACE_PENETRATION_CELLS = 3;

    private LodTerrainShell() {
    }

    public static LodTerrainChunk extract(LodTerrainChunk chunk, NeighborProvider neighborProvider) {
        Set<CellKey> occupied = new HashSet<>();
        Set<ChunkKey> knownChunks = new HashSet<>();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Optional<LodTerrainChunk> neighbor = dx == 0 && dz == 0
                        ? Optional.of(chunk)
                        : neighborProvider.neighbor(chunk.chunkX() + dx, chunk.chunkZ() + dz);
                neighbor.ifPresent(value -> {
                    knownChunks.add(new ChunkKey(value.chunkX(), value.chunkZ()));
                    addOccupiedCells(occupied, value);
                });
            }
        }

        List<LodTerrainCell> shellCells = new ArrayList<>();
        for (LodTerrainCell cell : chunk.cells()) {
            if (cell.isRenderable() && isShellCell(cell, occupied, knownChunks)) {
                shellCells.add(cell);
            }
        }
        return new LodTerrainChunk(
                chunk.worldId(),
                chunk.chunkX(),
                chunk.chunkZ(),
                chunk.cellSize(),
                chunk.version(),
                shellCells
        );
    }

    private static void addOccupiedCells(Set<CellKey> occupied, LodTerrainChunk chunk) {
        for (LodTerrainCell cell : chunk.cells()) {
            if (cell.isRenderable()) {
                occupied.add(cellKey(cell));
            }
        }
    }

    private static boolean isShellCell(LodTerrainCell cell, Set<CellKey> occupied, Set<ChunkKey> knownChunks) {
        CellKey start = cellKey(cell);
        if (!occupied.contains(start)) {
            return false;
        }
        Set<CellKey> visited = new HashSet<>();
        List<CellKey> frontier = List.of(start);
        visited.add(start);
        for (int depth = 0; depth < SURFACE_PENETRATION_CELLS; depth++) {
            List<CellKey> nextFrontier = new ArrayList<>();
            for (CellKey current : frontier) {
                for (CellKey neighbor : current.neighbors()) {
                    if (!occupied.contains(neighbor)) {
                        if (isKnownColumn(neighbor, knownChunks)) {
                            return true;
                        }
                        continue;
                    }
                    if (visited.add(neighbor)) {
                        nextFrontier.add(neighbor);
                    }
                }
            }
            frontier = nextFrontier;
        }
        return false;
    }

    private static CellKey cellKey(LodTerrainCell cell) {
        return new CellKey(
                chunkLocalToGlobalCell(cell.chunkX(), cell.localCellX()),
                cell.cellY(),
                chunkLocalToGlobalCell(cell.chunkZ(), cell.localCellZ())
        );
    }

    private static int chunkLocalToGlobalCell(int chunk, int localCell) {
        return chunk * 4 + localCell;
    }

    private static boolean isKnownColumn(CellKey key, Set<ChunkKey> knownChunks) {
        return knownChunks.contains(new ChunkKey(Math.floorDiv(key.x(), 4), Math.floorDiv(key.z(), 4)));
    }

    public interface NeighborProvider {
        Optional<LodTerrainChunk> neighbor(int chunkX, int chunkZ);
    }

    private record CellKey(int x, int y, int z) {
        List<CellKey> neighbors() {
            return List.of(
                    new CellKey(x + 1, y, z),
                    new CellKey(x - 1, y, z),
                    new CellKey(x, y + 1, z),
                    new CellKey(x, y - 1, z),
                    new CellKey(x, y, z + 1),
                    new CellKey(x, y, z - 1)
            );
        }
    }

    private record ChunkKey(int chunkX, int chunkZ) {
    }
}
