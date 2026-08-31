package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodTerrainFileStore;
import com.verr1.simlib.core.world.LodTerrainShell;
import com.verr1.simlib.core.world.LodWorld;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodTerrainShellTest {
    @TempDir
    Path tempDir;

    @Test
    void solidChunkDoesNotBecomeWholeShellFromUnknownHorizontalEdges() {
        LodTerrainChunk chunk = solidChunk(0, 0, 0, 7);

        LodTerrainChunk shell = LodTerrainShell.extract(chunk, (chunkX, chunkZ) -> Optional.empty());

        assertFalse(shell.cells().stream().anyMatch(cell -> cell.cellY() == 3));
        assertFalse(shell.cells().stream().anyMatch(cell -> cell.cellY() == 4));
    }

    @Test
    void singleCellUpdateDoesNotIntroduceInteriorSolidCell() throws Exception {
        LodWorld world = new LodWorld("test", 4.0, () -> {});
        try (LodTerrainFileStore store = new LodTerrainFileStore(tempDir)) {
            world.putTerrainCell(solidCellAt(0, 0, 1, 8, 1), store);
        }

        assertEquals(0, world.terrainCellCount());
    }

    @Test
    void penetratesThreeCellsFromAirButDropsDeeperInterior() {
        Map<String, LodTerrainChunk> chunks = new HashMap<>();
        for (int chunkX = -1; chunkX <= 1; chunkX++) {
            for (int chunkZ = -1; chunkZ <= 1; chunkZ++) {
                chunks.put(chunkKey(chunkX, chunkZ), solidChunk(chunkX, chunkZ, 0, 7));
            }
        }
        LodTerrainCell y0 = solidCellAt(0, 0, 1, 0, 1);
        LodTerrainCell y1 = solidCellAt(0, 0, 1, 1, 1);
        LodTerrainCell y2 = solidCellAt(0, 0, 1, 2, 1);
        LodTerrainCell y3 = solidCellAt(0, 0, 1, 3, 1);
        LodTerrainCell y4 = solidCellAt(0, 0, 1, 4, 1);
        LodTerrainCell y5 = solidCellAt(0, 0, 1, 5, 1);
        LodTerrainCell y6 = solidCellAt(0, 0, 1, 6, 1);
        LodTerrainCell y7 = solidCellAt(0, 0, 1, 7, 1);
        LodTerrainChunk chunk = chunks.get(chunkKey(0, 0));

        LodTerrainChunk shell = LodTerrainShell.extract(chunk, (chunkX, chunkZ) -> Optional.ofNullable(chunks.get(chunkKey(chunkX, chunkZ))));

        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y0.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y1.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y2.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y5.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y6.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y7.blockPosition())));
        assertFalse(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y3.blockPosition())));
        assertFalse(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(y4.blockPosition())));
    }

    @Test
    void penetratesHorizontallyFromAir() {
        LodTerrainCell exposed = solidCell(0);
        LodTerrainCell oneCellIn = solidCell(1);
        LodTerrainCell twoCellsIn = solidCell(2);
        LodTerrainChunk chunk = new LodTerrainChunk("test", 0, 0, 4, 1L, List.of(exposed, oneCellIn, twoCellsIn));

        LodTerrainChunk shell = LodTerrainShell.extract(chunk, (chunkX, chunkZ) -> Optional.of(chunk));

        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(exposed.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(oneCellIn.blockPosition())));
        assertTrue(shell.cells().stream().anyMatch(cell -> cell.blockPosition().equals(twoCellsIn.blockPosition())));
    }

    private static LodTerrainCell solidCell(int localCellX) {
        return new LodTerrainCell(
                0,
                0,
                localCellX,
                8,
                0,
                LodTerrainCell.Type.SOLID,
                1.0f,
                1.0f,
                0.0f,
                32,
                35,
                0.0f
        );
    }

    private static LodTerrainCell solidCellAt(int localCellX, int cellY, int localCellZ) {
        return solidCellAt(0, 0, localCellX, cellY, localCellZ);
    }

    private static LodTerrainCell solidCellAt(int chunkX, int chunkZ, int localCellX, int cellY, int localCellZ) {
        return new LodTerrainCell(
                chunkX,
                chunkZ,
                localCellX,
                cellY,
                localCellZ,
                LodTerrainCell.Type.SOLID,
                1.0f,
                1.0f,
                0.0f,
                cellY * 4,
                cellY * 4 + 3,
                0.0f
        );
    }

    private static LodTerrainChunk solidChunk(int chunkX, int chunkZ, int minY, int maxY) {
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int localCellX = 0; localCellX < 4; localCellX++) {
            for (int localCellZ = 0; localCellZ < 4; localCellZ++) {
                for (int cellY = minY; cellY <= maxY; cellY++) {
                    cells.add(solidCellAt(chunkX, chunkZ, localCellX, cellY, localCellZ));
                }
            }
        }
        return new LodTerrainChunk("test", chunkX, chunkZ, 4, 1L, cells);
    }

    private static String chunkKey(int chunkX, int chunkZ) {
        return chunkX + ":" + chunkZ;
    }
}
