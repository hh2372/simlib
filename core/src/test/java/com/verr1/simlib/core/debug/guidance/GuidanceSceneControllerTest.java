package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.world.LodWorldServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceSceneControllerTest {

    @Test
    void startLoadsNoiseTerrainAndStopRemovesWorld(@TempDir Path tempDir) {
        try (LodWorldServer server = LodWorldServer.createForTerrainRoot(tempDir)) {
            server.start();
            GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                    .withTerrainRadiusChunks(16);
            GuidanceSceneController scene = new GuidanceSceneController(server, config);

            assertFalse(scene.isRunning());
            assertTrue(scene.start(), "start must bake/load the noise terrain and spawn vessels");
            assertTrue(scene.isRunning());
            assertTrue(server.terrainVersion(scene.worldId()) > 0,
                    "the noise terrain must be loaded into the guidance world");

            assertTrue(scene.stop());
            assertFalse(scene.isRunning());
            assertEquals(0L, server.terrainVersion(scene.worldId()),
                    "stop must remove the guidance world");
        }
    }
}
