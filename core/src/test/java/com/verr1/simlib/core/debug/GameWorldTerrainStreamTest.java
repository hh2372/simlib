package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.world.TerrainTileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Simulates the in-game world (memory-only chunks, no .slor file store) and checks the
 * viewer terrain pipeline: manifest must list tiles and the tile endpoint must return
 * a non-empty mesh body for a world whose chunks only exist in the LodWorld memory.
 */
class GameWorldTerrainStreamTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void manifestAndTileServeInMemoryOnlyWorld() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            // 16x16 chunks around origin -> 4 tiles, exactly like the MC bridge loads.
            List<LodTerrainChunk> chunks = new ArrayList<>();
            for (int cx = -8; cx < 8; cx++) {
                for (int cz = -8; cz < 8; cz++) {
                    chunks.add(chunk(cx, cz));
                }
            }
            lodServer.engine().world("minecraft_overworld").loadTerrainChunks(chunks);
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19093, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                String manifest = get(client, webServer.url()
                        + "api/terrain/manifest?world=minecraft_overworld");
                System.out.println("MANIFEST[:600]=" + manifest.substring(0, Math.min(600, manifest.length())));
                assertTrue(manifest.contains("\"tiles\":["),
                        "manifest must expose tiles for a memory-only world");
                assertTrue(!manifest.contains("\"tiles\":[]"),
                        "manifest tiles must not be empty, was: " + manifest.substring(0, 200));

                String tile = get(client, webServer.url()
                        + "api/terrain/tile?world=minecraft_overworld&x=0&z=0&lod=0");
                System.out.println("TILE len=" + tile.length() + " head="
                        + tile.substring(0, Math.min(120, tile.length())));
                assertTrue(tile.length() > 64, "tile body must carry mesh data");
            }
        }
    }

    @Test
    void startupWindowMatchesLegacyFullIndexAcrossRegionBoundary() {
        try (var server = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            String world = "minecraft_overworld";
            server.engine().terrainStore().saveAll(world,
                    List.of(chunk(-33, 0), chunk(-32, 0), chunk(-31, 0), chunk(70, 0)));
            server.engine().world(world).loadTerrainChunks(List.of(chunk(-30, 0)));
            var local = new TerrainTileService(server);
            var full = new TerrainTileService(server);
            String window = local.nearbyManifestJson(world, -4, 0);
            String all = full.manifestJson(world);
            assertTrue(window.contains("\"partial\":true"));
            assertTrue(window.contains("\"x\":-5,") && window.contains("\"x\":-4,"));
            assertTrue(!window.contains("\"x\":8,") && all.contains("\"x\":8,"));
            for (int level = 0; level <= 4; level++) {
                byte[] first = local.tile(world, -4, 0, level);
                assertTrue(first.length > 64);
                org.junit.jupiter.api.Assertions.assertArrayEquals(full.tile(world, -4, 0, level), first);
            }
        }
    }

    private static LodTerrainChunk chunk(int cx, int cz) {
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int gx = 0; gx < 4; gx++) {
            for (int gz = 0; gz < 4; gz++) {
                // Height varies with position so the tile mesh has real exposed faces
                // (subcellMask 0xff = all 8 subcells; a flat plateau with mask 0 renders
                // as an empty tile - learned the hard way via the headless viewer probe).
                int y = 8 + (Math.floorMod(cx + gx * 3, 5)) + (Math.floorMod(cz + gz * 2, 3));
                cells.add(new LodTerrainCell(
                        cx, cz, gx, y, gz,
                        LodTerrainCell.Type.SURFACE,
                        1.0f, 1.0f, 1.0f,
                        y * 4, y * 4 + 4, 1.0f, 0xff
                ));
            }
        }
        return new LodTerrainChunk(
                "minecraft_overworld", cx, cz, LodTerrainChunk.DEFAULT_CELL_SIZE, 1L, cells);
    }

    private static String get(HttpClient client, String url) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("GET " + url + " -> " + response.statusCode()
                    + ": " + response.body());
        }
        return response.body();
    }
}
