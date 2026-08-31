package com.verr1.simlib.core.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LodWorldEngineMultiWorldTest {
    @TempDir
    Path tempDir;

    @Test
    void worldsAreIsolatedPerWorldId() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.putTerrainChunk("minecraft_overworld", solidChunk("minecraft_overworld", 0, 0));
            engine.putTerrainChunk("minecraft_the_nether", solidChunk("minecraft_the_nether", 0, 0));

            assertEquals(1, engine.world("minecraft_overworld").terrainChunkCount());
            assertEquals(1, engine.world("minecraft_the_nether").terrainChunkCount());
            assertEquals(1L, engine.world("minecraft_overworld").terrainVersion());
            assertEquals(1L, engine.world("minecraft_the_nether").terrainVersion());
        }
    }

    @Test
    void removingOneWorldDoesNotTouchAnother() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.putTerrainChunk("a", solidChunk("a", 0, 0));
            engine.putTerrainChunk("b", solidChunk("b", 0, 0));

            engine.removeWorld("a");

            assertEquals(0, engine.world("a").terrainChunkCount());
            assertEquals(1, engine.world("b").terrainChunkCount());
        }
    }

    @Test
    void identicalCoordinatesStaySeparateAcrossWorlds() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.putTerrainChunk("overworld", solidChunk("overworld", 31, -7));
            engine.putTerrainChunk("the_end", solidChunk("the_end", 31, -7));

            LodWorld overworld = engine.world("overworld");
            LodWorld end = engine.world("the_end");
            assertEquals(1, overworld.terrainChunkCount());
            assertEquals(1, end.terrainChunkCount());
            assertEquals(1L, overworld.terrainVersion());
            assertEquals(1L, end.terrainVersion());
        }
    }

    private static LodTerrainChunk solidChunk(String worldId, int chunkX, int chunkZ) {
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int y = 0; y <= 3; y++) {
            cells.add(new LodTerrainCell(
                    chunkX, chunkZ, 0, y, 0,
                    LodTerrainCell.Type.SOLID, 1.0f, 1.0f, 1.0f, y * 4, y * 4 + 4, 0.0f
            ));
        }
        return new LodTerrainChunk(worldId, chunkX, chunkZ, 4, 1L, cells);
    }
}
