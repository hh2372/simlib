package com.verr1.simlib.core.world;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.PropagationHit;
import com.verr1.simlib.core.propagation.PropagationRay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Query-side terrain backfill (miss-triggered transparent readback of persisted .slor data)
 * and the live-snapshot marker the platform bridge keys its re-snapshot scheduling off.
 */
class TerrainBackfillTest {
    @TempDir
    Path tempDir;

    @Test
    void serverTraceBackfillsPersistedTerrainOnMiss() {
        new LodTerrainFileStore(tempDir).save(denseChunk(0, 0));
        LodWorldServer server = LodWorldServer.createForTerrainRoot(tempDir);
        try {
            PropagationRay ray = new PropagationRay(
                    "down", new Vec3d(8.0, 48.0, 8.0), new Vec3d(8.0, -8.0, 8.0), null);
            // Bare engine query sees only the in-memory index: full miss before backfill.
            assertEquals(OccluderType.NONE, server.engine().tracePropagation("main", ray).occluderType());

            PropagationHit hit = server.tracePropagation("main", ray);

            assertEquals(OccluderType.TERRAIN, hit.occluderType(),
                    "miss-triggered backfill must make the persisted chunk hittable");
            assertTrue(Double.isFinite(hit.hitDistance()));
            assertTrue(server.terrainChunkLoaded("main", 0, 0));
            // Second query takes the resident path: still a hit, no further work needed.
            assertEquals(OccluderType.TERRAIN, server.tracePropagation("main", ray).occluderType());
        } finally {
            server.close();
        }
    }

    @Test
    void backfillWalksOnlyTraversedChunks() {
        LodTerrainFileStore store = new LodTerrainFileStore(tempDir);
        store.save(denseChunk(0, 0));
        store.save(denseChunk(1, 0));
        store.save(denseChunk(2, 0));
        store.save(denseChunk(0, 1));
        // Same z row, but a different terrain region: the segment never crosses it.
        store.save(denseChunk(33, 0));
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            int backfilled = engine.backfillPersistedTerrainAlongSegment(
                    "main", new Vec3d(2.0, 40.0, 2.0), new Vec3d(44.0, 2.0, 2.0));

            // The segment crosses chunks x=0,1,2 at z=0; region-resident backfill also
            // loads the traversed region's sibling (0,1) so the height-field rebuild is
            // complete.
            assertEquals(4, backfilled);
            assertTrue(engine.terrainChunkLoaded("main", 0, 0));
            assertTrue(engine.terrainChunkLoaded("main", 1, 0));
            assertTrue(engine.terrainChunkLoaded("main", 2, 0));
            assertTrue(engine.terrainChunkLoaded("main", 0, 1),
                    "region-resident backfill loads the traversed region's siblings");
            assertFalse(engine.terrainChunkLoaded("main", 33, 0),
                    "regions the segment never crossed must not be loaded");
        }
    }

    @Test
    void backfillOnVoidReturnsZeroAndCachesAbsence() {
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            Vec3d origin = new Vec3d(8.0, 48.0, 8.0);
            Vec3d target = new Vec3d(8.0, -8.0, 8.0);

            assertEquals(0, engine.backfillPersistedTerrainAlongSegment("main", origin, target));
            // Absence is remembered: repeated void rays stay free of disk work and return 0.
            assertEquals(0, engine.backfillPersistedTerrainAlongSegment("main", origin, target));
            assertFalse(engine.terrainChunkLoaded("main", 0, 0));
        }
    }

    @Test
    void diskBackfillDoesNotMarkChunkLiveButLiveSnapshotDoes() {
        LodTerrainChunk chunk = denseChunk(0, 0);
        new LodTerrainFileStore(tempDir).save(chunk);
        try (LodWorldEngine engine = LodWorldEngine.create(tempDir)) {
            assertEquals(1, engine.backfillPersistedTerrainAlongSegment(
                    "main", new Vec3d(8.0, 48.0, 8.0), new Vec3d(8.0, -8.0, 8.0)));
            assertTrue(engine.terrainChunkLoaded("main", 0, 0));
            assertFalse(engine.terrainChunkLiveSnapshotted("main", 0, 0),
                    "disk backfill alone must not suppress the bridge's live re-snapshot");

            engine.putTerrainChunk("main", chunk);

            assertTrue(engine.terrainChunkLiveSnapshotted("main", 0, 0),
                    "a live snapshot marks the chunk live");
        }
    }

    @Test
    void serverTraceOnVoidKeepsMiss() {
        LodWorldServer server = LodWorldServer.createForTerrainRoot(tempDir);
        try {
            PropagationRay ray = new PropagationRay(
                    "void", new Vec3d(8.0, 48.0, 8.0), new Vec3d(8.0, -8.0, 8.0), null);
            assertEquals(OccluderType.NONE, server.tracePropagation("main", ray).occluderType());
            // Negative cache path: still a miss, still no chunk materialized.
            assertEquals(OccluderType.NONE, server.tracePropagation("main", ray).occluderType());
            assertFalse(server.terrainChunkLoaded("main", 0, 0));
        } finally {
            server.close();
        }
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
