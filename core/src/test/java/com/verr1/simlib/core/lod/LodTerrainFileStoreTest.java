package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodTerrainFileStore;
import com.verr1.simlib.core.world.LodTerrainSnapshot;
import com.verr1.simlib.core.world.LodWorldEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodTerrainFileStoreTest {
    @TempDir
    Path tempDir;

    @Test
    void storesMultipleChunksInOneRegionFile() throws Exception {
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        LodTerrainChunk first = chunk(0, 0, cell(0, 0));
        LodTerrainChunk second = chunk(1, 0, cell(1, 0));

        store.save(first);
        store.save(second);

        assertTrue(store.exists("main", 0, 0));
        assertTrue(store.exists("main", 1, 0));
        assertEquals(first, store.load("main", 0, 0).orElseThrow());
        assertEquals(second, store.load("main", 1, 0).orElseThrow());
        assertEquals(2, store.loadWorld("main").size());
        assertTrue(Files.isRegularFile(tempDir.resolve("main").resolve("r.0.0.slor")));
        assertFalse(Files.exists(tempDir.resolve("main").resolve("0_0.slob")));
        assertFalse(Files.exists(tempDir.resolve("main").resolve("1_0.slob")));
    }

    @Test
    void fullTerrainQueriesDoNotReturnResidentShell() {
        LodTerrainChunk fullChunk = denseChunk(0, 0);
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            for (int chunkZ = -1; chunkZ <= 1; chunkZ++) {
                for (int chunkX = -1; chunkX <= 1; chunkX++) {
                    if (chunkX != 0 || chunkZ != 0) {
                        engine.putTerrainChunk("main", denseChunk(chunkX, chunkZ));
                    }
                }
            }
            engine.putTerrainChunk("main", fullChunk);

            LodTerrainChunk shell = engine.terrainChunk("main", 0, 0, false).orElseThrow();
            LodTerrainChunk full = engine.terrainChunk("main", 0, 0, true).orElseThrow();
            List<LodTerrainChunk> batch = engine.terrainChunks(
                    "main",
                    List.of(new LodTerrainSnapshot.ChunkInfo(0, 0, fullChunk.version(), 0L, fullChunk.cells().size()))
            );

            assertTrue(shell.cells().size() < fullChunk.cells().size());
            assertEquals(fullChunk.cells().size(), full.cells().size());
            assertEquals(1, batch.size());
            assertEquals(fullChunk.cells().size(), batch.get(0).cells().size());
        }

        try (LodWorldEngine reopened = LodWorldEngine.create(tempDir)) {
            LodTerrainChunk persisted = reopened.terrainChunk("main", 0, 0, true).orElseThrow();
            assertEquals(fullChunk.cells().size(), persisted.cells().size());
        }
    }

    @Test
    void fluidCellsRoundTripWithWaterTypeAndMaterial() throws Exception {
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        LodTerrainCell water = new LodTerrainCell(
                0, 0, 0, 15, 0,
                LodTerrainCell.Type.FLUID,
                0.0f, 0.0f, 1.0f,
                60, 63, 1.0f, 0xff,
                SensorMaterialProfile.WATER_ID
        );

        store.save(chunk(0, 0, water));

        LodTerrainChunk loaded = store.load("main", 0, 0).orElseThrow();
        assertEquals(1, loaded.cells().size());
        assertEquals(water, loaded.cells().get(0));
        assertEquals(LodTerrainCell.Type.FLUID, loaded.cells().get(0).type());
        assertEquals(SensorMaterialProfile.WATER_ID, loaded.cells().get(0).materialId());
    }

    @Test
    void legacyV4SurfaceWaterMigratesToFluidOnLoad() throws Exception {
        Path worldDir = tempDir.resolve("main");
        Files.createDirectories(worldDir);
        try (DataOutputStream output = new DataOutputStream(
                Files.newOutputStream(worldDir.resolve("0_0.slob")))) {
            output.writeInt(0x534C4F42); // SLOB
            output.writeShort(4);
            output.writeShort(4);
            output.writeInt(0);
            output.writeInt(0);
            output.writeLong(0L);
            output.writeInt(1);
            output.writeByte(0);
            output.writeShort(15);
            output.writeByte(LodTerrainCell.Type.SURFACE.ordinal());
            output.writeByte(255); // solidRatio 1.0
            output.writeByte(0);   // opaqueRatio 0.0
            output.writeByte(255); // surfaceCoverage 1.0
            output.writeShort(60);
            output.writeShort(63);
            output.writeByte(255); // skyVisibleRatio 1.0
            output.writeByte(0xff);
            output.writeByte(com.verr1.simlib.core.sensor.SensorMaterialCode.WATER);
        }

        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        LodTerrainCell loaded = store.load("main", 0, 0).orElseThrow().cells().get(0);

        assertEquals(LodTerrainCell.Type.FLUID, loaded.type());
        assertEquals(SensorMaterialProfile.WATER_ID, loaded.materialId());
    }

    private static LodTerrainChunk chunk(int chunkX, int chunkZ, LodTerrainCell cell) {
        return new LodTerrainChunk("main", chunkX, chunkZ, LodTerrainChunk.DEFAULT_CELL_SIZE, 0L, List.of(cell));
    }

    private static LodTerrainCell cell(int chunkX, int chunkZ) {
        return new LodTerrainCell(
                chunkX,
                chunkZ,
                0,
                8,
                0,
                LodTerrainCell.Type.SURFACE,
                1.0f,
                1.0f,
                0.0f,
                32,
                35,
                1.0f,
                0xff,
                SensorMaterialProfile.SOIL_ID
        );
    }

    private static LodTerrainChunk denseChunk(int chunkX, int chunkZ) {
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int cellY = 0; cellY < 8; cellY++) {
            for (int localZ = 0; localZ < 4; localZ++) {
                for (int localX = 0; localX < 4; localX++) {
                    cells.add(new LodTerrainCell(
                            chunkX,
                            chunkZ,
                            localX,
                            cellY,
                            localZ,
                            LodTerrainCell.Type.SOLID,
                            1.0f,
                            1.0f,
                            0.0f,
                            cellY * 4,
                            cellY * 4 + 3,
                            0.0f
                    ));
                }
            }
        }
        return new LodTerrainChunk("main", chunkX, chunkZ, LodTerrainChunk.DEFAULT_CELL_SIZE, 0L, cells);
    }
}
