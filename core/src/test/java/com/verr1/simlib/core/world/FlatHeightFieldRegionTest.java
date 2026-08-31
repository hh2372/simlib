package com.verr1.simlib.core.world;

import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlatHeightFieldRegionTest {
    private static final long MEBIBYTE = 1024L * 1024L;

    // Hermetic store: putTerrainCell reads the store as the merge base for cold chunks,
    // so these tests must not share the repo-default terrain directory across runs.
    @TempDir
    Path tempDir;

    @Test
    void distantSparseChunksDoNotAmplifyAllocation() {
        LodTerrainChunk near = new LodTerrainChunk(
                "w", 0, 0, LodTerrainChunk.DEFAULT_CELL_SIZE, 0L,
                List.of(cell(0, 0, 0, 4, 0.9f, SensorMaterialProfile.ROCK_ID))
        );
        LodTerrainChunk far = new LodTerrainChunk(
                "w", 1_000_000, 0, LodTerrainChunk.DEFAULT_CELL_SIZE, 0L,
                List.of(cell(1_000_000, 0, 0, 4, 0.8f, SensorMaterialProfile.METAL_ID))
        );
        FlatHeightField field = FlatHeightField.buildFromChunks(List.of(near, far));

        assertTrue(field.estimatedBytes() < 4L * MEBIBYTE, "sparse field must stay small, got " + field.estimatedBytes());
        assertNotEquals(-1, field.colIndex(0, 0));
        assertNotEquals(-1, field.colIndex(1_000_000 * 8, 0));
        assertEquals(0.9f, field.exactOpaqueRatio(0, 8, 0), 1.0f / 255.0f);
        assertEquals(0.8f, field.exactOpaqueRatio(1_000_000 * 8, 8, 0), 1.0f / 255.0f);
    }

    @Test
    void queriesAcrossRegionBoundaryResolveBothSides() {
        LodTerrainCell west = cell(31, 3, 0, 4, 0.9f, SensorMaterialProfile.METAL_ID);
        LodTerrainCell east = cell(32, 0, 0, 4, 0.75f, SensorMaterialProfile.SOIL_ID);
        FlatHeightField field = FlatHeightField.build(List.of(west, east));

        // chunk 31, local 3 -> subcells 254/255 (region 0); chunk 32, local 0 -> subcells 256/257 (region 1).
        assertEquals(0.9f, field.exactOpaqueRatio(255, 8, 0), 1.0f / 255.0f);
        assertEquals(0.75f, field.exactOpaqueRatio(256, 8, 0), 1.0f / 255.0f);
        assertEquals(SensorMaterialProfile.METAL_ID, field.materialIdAt(255.0 * 2.0 + 0.5, 8.0 * 2.0 + 0.5, 0.5));
        assertEquals(SensorMaterialProfile.SOIL_ID, field.materialIdAt(256.0 * 2.0 + 0.5, 8.0 * 2.0 + 0.5, 0.5));
    }

    @Test
    void singleColumnEditRebuildsOnlyItsOwnRegion() throws Exception {
        LodWorld world = new LodWorld("region-incremental", 4.0, () -> { });
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        try {
            world.putTerrainCell(cell(0, 0, 0, 4, 0.9f, SensorMaterialProfile.ROCK_ID), store);
            world.putTerrainCell(cell(64, 0, 0, 4, 0.8f, SensorMaterialProfile.METAL_ID), store);
            FlatHeightField before = heightFieldOf(world);
            FlatHeightFieldRegion untouchedRegion = before.regionAt(2, 0);
            FlatHeightFieldRegion editedRegion = before.regionAt(0, 0);
            assertNotNull(untouchedRegion);
            assertNotNull(editedRegion);

            world.putTerrainCell(cell(0, 0, 0, 6, 0.95f, SensorMaterialProfile.ROCK_ID), store);
            FlatHeightField after = heightFieldOf(world);
            assertSame(untouchedRegion, after.regionAt(2, 0), "untouched region must not be rebuilt");
            assertNotSame(editedRegion, after.regionAt(0, 0), "edited region must be replaced");
            assertEquals(0.95f, after.exactOpaqueRatio(0, 12, 0), 1.0f / 255.0f);
        } finally {
            store.close();
        }
    }

    @Test
    void removingLastCellDropsThePreviouslyPublishedRegion() throws Exception {
        LodWorld world = new LodWorld("region-remove-last", 4.0, () -> { });
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        try {
            LodTerrainCell present = cell(
                    0, 0, 0, 4, 0.9f, SensorMaterialProfile.ROCK_ID);
            world.putTerrainCell(present, store);
            assertNotNull(heightFieldOf(world).regionAt(0, 0));

            int baseY = present.cellY() * LodTerrainChunk.DEFAULT_CELL_SIZE;
            world.putTerrainCell(new LodTerrainCell(
                    present.chunkX(), present.chunkZ(), present.localCellX(), present.cellY(),
                    present.localCellZ(), LodTerrainCell.Type.EMPTY,
                    0.0f, 0.0f, 0.0f, baseY, baseY, 0.0f, 0,
                    SensorMaterialProfile.DEFAULT_ID
            ), store);

            assertNull(heightFieldOf(world).regionAt(0, 0),
                    "deleting the final cell must not leave stale IR/occlusion terrain");
        } finally {
            store.close();
        }
    }

    @Test
    void incrementalRegionBuildMatchesFullBuildQueries() {
        Random random = new Random(0x5EEDL);
        List<LodTerrainCell> cells = new ArrayList<>();
        // Sparse one-cell-per-column terrain spread over three regions so region boundaries
        // and per-region exact tables are exercised.
        for (int i = 0; i < 800; i++) {
            int regionX = i % 3;
            int chunkX = regionX * 32 + random.nextInt(32);
            int localCellX = random.nextInt(4);
            int localCellZ = random.nextInt(4);
            int cellY = 2 + random.nextInt(60);
            float opacity = 0.3f + random.nextFloat() * 0.7f;
            cells.add(cell(chunkX, localCellX, localCellZ, cellY, opacity, SensorMaterialProfile.ROCK_ID));
        }

        FlatHeightField full = FlatHeightField.build(cells);
        Map<Long, List<LodTerrainCell>> byRegion = bucketByRegion(cells);
        FlatHeightField incremental = FlatHeightField.empty();
        for (Map.Entry<Long, List<LodTerrainCell>> entry : byRegion.entrySet()) {
            Map<Long, FlatHeightFieldRegion> next = new HashMap<>(incremental.regionSnapshot());
            int regionX = (int) (entry.getKey() >>> 32);
            int regionZ = (int) (long) entry.getKey();
            next.put(entry.getKey(), FlatHeightFieldRegion.build(regionX, regionZ, entry.getValue()));
            incremental = incremental.withRegions(next);
        }

        for (int i = 0; i < 2_000; i++) {
            int subX = random.nextInt(3 * 256);
            int subY = random.nextInt(140);
            int subZ = random.nextInt(256);
            assertEquals(
                    full.exactOpaqueRatio(subX, subY, subZ),
                    incremental.exactOpaqueRatio(subX, subY, subZ),
                    "opacity mismatch at " + subX + "," + subY + "," + subZ
            );
        }
    }

    private static Map<Long, List<LodTerrainCell>> bucketByRegion(List<LodTerrainCell> cells) {
        Map<Long, List<LodTerrainCell>> result = new HashMap<>();
        for (LodTerrainCell cell : cells) {
            if (!cell.isRenderable()) {
                continue;
            }
            int cellOriginX = cell.chunkX() * 16 + cell.localCellX() * LodTerrainChunk.DEFAULT_CELL_SIZE;
            int cellOriginZ = cell.chunkZ() * 16 + cell.localCellZ() * LodTerrainChunk.DEFAULT_CELL_SIZE;
            int subX = cellOriginX / 2;
            int subZ = cellOriginZ / 2;
            int regionX = Math.floorDiv(subX, FlatHeightFieldRegion.REGION_SUBCELLS);
            int regionZ = Math.floorDiv(subZ, FlatHeightFieldRegion.REGION_SUBCELLS);
            long key = ((long) regionX << 32) | (regionZ & 0xFFFFFFFFL);
            result.computeIfAbsent(key, ignored -> new ArrayList<>()).add(cell);
        }
        return result;
    }

    private static FlatHeightField heightFieldOf(LodWorld world) throws Exception {
        Field field = LodWorld.class.getDeclaredField("terrainHeightField");
        field.setAccessible(true);
        return (FlatHeightField) field.get(world);
    }

    private static LodTerrainCell cell(
            int chunkX,
            int localCellX,
            int localCellZ,
            int cellY,
            float opacity,
            String materialId
    ) {
        int baseY = cellY * LodTerrainChunk.DEFAULT_CELL_SIZE;
        return new LodTerrainCell(
                chunkX, 0, localCellX, cellY, localCellZ,
                LodTerrainCell.Type.CANOPY,
                opacity, opacity, opacity,
                baseY, baseY + LodTerrainChunk.DEFAULT_CELL_SIZE - 1,
                1.0f, 0xff, materialId
        );
    }
}
