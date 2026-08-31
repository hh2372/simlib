package com.verr1.simlib.core.world;

import com.verr1.simlib.core.debug.LodDebugWebServer;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationRay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Terrain memory compaction ({@link LodWorld#compactTerrainMemory}): the in-memory chunk
 * working set is evicted while the flat height field (query index) is retained, and cold
 * edits afterwards transparently reload their region from disk — including the
 * region-resident backfill that keeps height-field region rebuilds complete and the
 * boundary-ring extraction context that keeps region-edge shells identical to a full load.
 */
class TerrainMemoryCompactTest {
    @TempDir
    Path tempDir;

    @Test
    void compactPersistsInMemoryOnlyChunksAndKeepsHeightField() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            // In-memory-generated terrain (benchmark buildTerrain shape): nothing on disk.
            engine.world("main").loadTerrainChunks(
                    List.of(towerChunk(0, 0, 0, 3)), engine.terrainStore());
            assertTrue(engine.terrainChunkLoaded("main", 0, 0));

            LodWorld.TerrainCompactResult result = engine.compactTerrainMemory("main");

            assertEquals(1, result.evictedChunks());
            assertEquals(1, result.persistedChunks(), "in-memory-only chunks must be persisted");
            assertFalse(engine.terrainChunkLoaded("main", 0, 0));
            // Persisted: a fresh store read gets the chunk back.
            assertTrue(engine.terrainStore().load("main", 0, 0).isPresent());
            // The height field survived: the downward ray still hits the tower.
            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", downRay(8.0)).occluderType());
        }
    }

    @Test
    void compactSkipsAlreadyPersistedChunks() {
        new LodTerrainFileStore(tempDir).save(towerChunk(0, 0, 0, 8));
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.loadCachedTerrainChunks("main");
            LodWorld.TerrainCompactResult result = engine.compactTerrainMemory("main");

            assertEquals(1, result.evictedChunks());
            assertEquals(0, result.persistedChunks(), "disk-backed chunks must not be rewritten");
            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", downRay(8.0)).occluderType());
        }
    }

    @Test
    void compactOnEmptyWorldIsSafe() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            LodWorld.TerrainCompactResult result = engine.compactTerrainMemory("main");
            assertEquals(0, result.evictedChunks());
            assertEquals(0, result.persistedChunks());
        }
    }

    @Test
    void coldCellEditAfterCompactMergesAgainstDiskBase() {
        // Two separated floating cells persisted on disk; the empty-base bug used to drop
        // them both when a cold edit arrived for the same chunk.
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        store.save(chunkWithCells(0, 0, List.of(
                cell(0, 0, 0, 1, 0),
                cell(0, 0, 2, 1, 2))));
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.loadCachedTerrainChunks("main");
            engine.compactTerrainMemory("main");
            assertFalse(engine.terrainChunkLoaded("main", 0, 0));

            engine.putTerrainCell("main", editCell(0, 0, 1, 1, 1));

            LodTerrainChunk reloaded = engine.terrainStore().load("main", 0, 0).orElseThrow();
            assertEquals(3, reloaded.cells().size(),
                    "the cold edit must merge into the persisted base, keeping both existing cells");
        }
    }

    @Test
    void coldEditAfterCompactPreservesSiblingRegionHeightField() {
        // Region (0,0) holds a tall tower (chunk 0,0) and a floater (chunk 1,0). A cold
        // edit in chunk (1,0) after compaction must rebuild the region from complete data —
        // rebuilding from the edited chunk alone would wipe the tower's height field.
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        store.save(towerChunk(0, 0, 0, 8));
        store.save(chunkWithCells(1, 0, List.of(cell(1, 0, 2, 3, 2))));
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.loadCachedTerrainChunks("main");
            PropagationRay towerRay = new PropagationRay(
                    "tower", new Vec3d(-8.0, 30.0, 8.0), new Vec3d(24.0, 30.0, 8.0), null);
            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", towerRay).occluderType());

            engine.compactTerrainMemory("main");
            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", towerRay).occluderType(),
                    "compaction must keep the height field");

            engine.putTerrainCell("main", editCell(1, 0, 0, 1, 0));

            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", towerRay).occluderType(),
                    "a cold edit's region rebuild must not wipe sibling chunks' height field");
            assertTrue(engine.terrainChunkLoaded("main", 0, 0),
                    "the region-resident backfill reloads the edited region into memory");
        }
    }

    @Test
    void coldEditKeepsRegionBoundaryShellContext() {
        // Chunks (31,0) [region 0] and (32,0) [region 1] are neighbors across a region
        // boundary. The tower in (32,0) is tall enough that only its top layers are shell
        // via vertical air; its low layers rely on air exposure across the boundary in the
        // known chunk (31,0). After compaction, a cold edit in region 1 must reload the
        // boundary ring so the rebuilt region keeps the full-depth boundary columns.
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        store.save(towerChunk(31, 0, 10, 10)); // high cells only: air provider at low y
        store.save(towerChunk(32, 0, 2, 6));   // tower spanning y=8..27
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            engine.loadCachedTerrainChunks("main");
            PropagationRay boundaryRay = new PropagationRay(
                    "boundary", new Vec3d(496.0, 10.0, 8.0), new Vec3d(528.0, 10.0, 8.0), null);
            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", boundaryRay).occluderType(),
                    "full-batch shells see the cross-boundary air; the low ray must hit");

            engine.compactTerrainMemory("main");
            engine.putTerrainCell("main", editCell(33, 0, 0, 1, 0));

            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", boundaryRay).occluderType(),
                    "region backfill must load the boundary ring so edge shells stay full-depth");
        }
    }

    @Test
    void coldCellEditOnVoidDiskCreatesChunkAndHeightField() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            // Chunk (1,0) covers world x=16..31, so the cell lands at x=20..23, z=8..11.
            engine.putTerrainCell("main", editCell(1, 0, 1, 5, 2));

            assertTrue(engine.terrainChunkLoaded("main", 1, 0));
            assertEquals(OccluderType.TERRAIN, engine.tracePropagation("main", downRay(20.0)).occluderType(),
                    "the new cell must enter the height field");
        }
    }

    @Test
    void serverCompactRunsOnWorkerQueueAndKeepsQueriesWorking() {
        new LodTerrainFileStore(tempDir).save(towerChunk(0, 0, 0, 8));
        try (LodWorldServer server = LodWorldServer.createForTerrainRoot(tempDir)) {
            server.start();
            server.loadCachedTerrainChunks("main");

            LodWorld.TerrainCompactResult result = server.compactTerrainMemory("main");

            assertNotNull(result);
            assertEquals(1, result.evictedChunks());
            assertEquals(0, result.persistedChunks());
            assertFalse(server.terrainChunkLoaded("main", 0, 0));
            // Server-level query path (miss-triggered backfill wraps the engine query):
            // the retained height field answers directly, no backfill needed.
            assertEquals(OccluderType.TERRAIN,
                    server.tracePropagation("main", downRay(8.0)).occluderType());
        }
    }

    @Test
    void compactEndpointEvictsAndRequiresWriteHeader() throws Exception {
        new LodTerrainFileStore(tempDir).save(towerChunk(0, 0, 0, 8));
        try (LodWorldServer server = LodWorldServer.createForTerrainRoot(tempDir)) {
            server.start();
            server.loadCachedTerrainChunks("main");
            try (LodDebugWebServer webServer = LodDebugWebServer.create(server, 19096, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                // Without the write header the endpoint is rejected (CSRF guard).
                HttpResponse<String> denied = client.send(
                        java.net.http.HttpRequest.newBuilder(
                                        URI.create(webServer.url() + "api/terrain/compact?world=main"))
                                .GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(403, denied.statusCode());

                HttpResponse<String> accepted = client.send(
                        java.net.http.HttpRequest.newBuilder(
                                        URI.create(webServer.url() + "api/terrain/compact?world=main"))
                                .header("X-Simlib-Write", "1")
                                .GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, accepted.statusCode());
                assertTrue(accepted.body().contains("\"evictedChunks\":1"), accepted.body());
                assertTrue(accepted.body().contains("\"persistedChunks\":0"), accepted.body());
                assertFalse(server.terrainChunkLoaded("main", 0, 0));
            }
        }
    }

    private static PropagationRay downRay(double x) {
        return new PropagationRay(
                "down", new Vec3d(x, 60.0, 8.0), new Vec3d(x, -8.0, 8.0), null);
    }

    /** Dense SOLID tower: every 4x4 local XZ cell for cellY in [minCellY, maxCellY]. */
    private static LodTerrainChunk towerChunk(int chunkX, int chunkZ, int minCellY, int maxCellY) {
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int cellY = minCellY; cellY <= maxCellY; cellY++) {
            for (int localZ = 0; localZ < 4; localZ++) {
                for (int localX = 0; localX < 4; localX++) {
                    cells.add(cell(chunkX, chunkZ, localX, cellY, localZ));
                }
            }
        }
        return new LodTerrainChunk("main", chunkX, chunkZ, LodTerrainChunk.DEFAULT_CELL_SIZE, 0L, cells);
    }

    private static LodTerrainChunk chunkWithCells(int chunkX, int chunkZ, List<LodTerrainCell> cells) {
        return new LodTerrainChunk("main", chunkX, chunkZ, LodTerrainChunk.DEFAULT_CELL_SIZE, 0L, cells);
    }

    /** A stored cell (surfaceCoverage 0, the shape the file store round-trips). */
    private static LodTerrainCell cell(int chunkX, int chunkZ, int localX, int cellY, int localZ) {
        return new LodTerrainCell(
                chunkX, chunkZ, localX, cellY, localZ,
                LodTerrainCell.Type.SOLID, 1.0f, 1.0f, 0.0f, cellY * 4, cellY * 4 + 3, 0.0f);
    }

    /** A cell supplied to putTerrainCell: positive surface coverage so the update is kept. */
    private static LodTerrainCell editCell(int chunkX, int chunkZ, int localX, int cellY, int localZ) {
        return new LodTerrainCell(
                chunkX, chunkZ, localX, cellY, localZ,
                LodTerrainCell.Type.SOLID, 1.0f, 1.0f, 1.0f, cellY * 4, cellY * 4 + 3, 0.0f);
    }
}
