package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.world.LodWorldServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /api/seeker/search} carries the contact-level line of sight (signed azimuth,
 * elevation, LOS vector) and honours the detector-sensitivity parameters
 * ({@code noiseFloorSignal} / {@code minimumSnr}) that filter candidates below the SNR
 * gate before they consume the candidate budget.
 */
class SeekerSearchEndpointTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void contactJsonCarriesLineOfSightAndSnrGateFiltersWeakTargets() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            // Two hot blocks straight ahead at different distances: the near weak one and
            // the far strong one. Values are raw debug boxes in the default "main" world.
            putDebugHeatSource(lodServer, "weak-blob", 20.0, 300.0);
            putDebugHeatSource(lodServer, "hot-target", 60.0, 1500.0);
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19093, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                String ungated = get(client, webServer.url()
                        + "api/seeker/search?world=main&origin=0,2,0&forward=0,0,1&up=0,1,0");
                assertTrue(ungated.contains("\"targetId\":\"weak-blob\""));
                assertTrue(ungated.contains("\"targetId\":\"hot-target\""));
                assertTrue(ungated.contains("\"signedAzimuthRadians\""));
                assertTrue(ungated.contains("\"signedElevationRadians\""));
                assertTrue(ungated.contains("\"lineOfSight\":["));
                // Straight-ahead fixture: azimuth and elevation are ~0, LOS points +Z.
                assertTrue(ungated.contains("\"lineOfSight\":[0.0,0.0,1.0]")
                        || ungated.contains("\"lineOfSight\":[0,0,1]"));

                // Read the raw signals out of the ungated response to place the noise floor
                // between weak and strong.
                double weak = rawSignalOf(ungated, "weak-blob");
                double strong = rawSignalOf(ungated, "hot-target");
                assertTrue(weak < strong, "fixture expects weak < strong raw signal");
                double noiseFloor = (weak + strong) * 0.5;

                String gated = get(client, webServer.url()
                        + "api/seeker/search?world=main&origin=0,2,0&forward=0,0,1&up=0,1,0"
                        + "&noiseFloorSignal=" + noiseFloor + "&minimumSnr=1.0");
                assertFalse(gated.contains("\"targetId\":\"weak-blob\""),
                        "sub-threshold blob must not consume a candidate slot");
                assertTrue(gated.contains("\"targetId\":\"hot-target\""));
            }
        }
    }

    private static void putDebugHeatSource(
            LodWorldServer lodServer, String id, double distance, double kelvin) {
        lodServer.engine().world("main").putOmniThermalSource(
                new com.verr1.simlib.core.infrared.OmniThermalSource(
                        id, new com.verr1.simlib.core.math.Vec3d(0.0, 2.0, distance),
                        0.5, kelvin, 400.0, 1L));
    }

    private static double rawSignalOf(String json, String targetId) {
        int idIndex = json.indexOf("\"targetId\":\"" + targetId + "\"");
        assertTrue(idIndex >= 0, targetId + " missing in " + json);
        int rawIndex = json.indexOf("\"rawThermalSignal\":", idIndex);
        assertTrue(rawIndex >= 0);
        int end = json.indexOf(',', rawIndex);
        return Double.parseDouble(json.substring(rawIndex + "\"rawThermalSignal\":".length(), end));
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
