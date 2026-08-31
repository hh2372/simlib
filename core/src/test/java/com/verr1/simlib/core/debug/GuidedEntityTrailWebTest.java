package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.world.LodWorldServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidedEntityTrailWebTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void realGuidedEntitiesUseTheTestTrailRenderingPath() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory);
             LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19093, false)) {
            long worldVersion = lodServer.engine().world("minecraft_overworld").version();
            lodServer.updateGuidedEntityTrail(
                    "minecraft_overworld", "mc:missile", "IR",
                    new Vec3d(10.0, 70.0, 20.0), false);
            lodServer.updateGuidedEntityTrail(
                    "minecraft_overworld", "mc:missile", "IR",
                    new Vec3d(11.0, 71.0, 22.0), true);
            assertEquals(worldVersion, lodServer.engine().world("minecraft_overworld").version(),
                    "trajectory visualization must not trigger world snapshot refreshes");
            webServer.start();

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2)).build();
            String trails = get(client, webServer.url()
                    + "api/guidance/entity-trails?world=minecraft_overworld");
            assertTrue(trails.contains("\"id\":\"mc:missile\""));
            assertTrue(trails.contains("[10.000,70.000,20.000,false]"));
            assertTrue(trails.contains("[11.000,71.000,22.000,true]"));

            String page = get(client, webServer.url());
            assertTrue(page.contains("/api/guidance/entity-trails?world="));
            assertTrue(page.contains("guidedEntityTrails"));
            assertTrue(page.contains(".concat((guidedEntityTrails && guidedEntityTrails.active)"));
        }
    }

    private static String get(HttpClient client, String url) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("GET " + url + " -> " + response.statusCode());
        }
        return response.body();
    }
}
