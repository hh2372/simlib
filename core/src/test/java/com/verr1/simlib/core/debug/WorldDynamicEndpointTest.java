package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.LodWorldServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pose-only {@code /api/world/dynamic} snapshot carries entity poses and bounds but
 * no face/texture payloads, and every world endpoint exposes {@code entityStaticVersion}
 * so the viewer can cache static entity data.
 */
class WorldDynamicEndpointTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void dynamicSnapshotIsSlimAndExposesStaticVersion() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            // Direct engine access: the server queue is asynchronous, the test needs the
            // entity visible synchronously.
            lodServer.engine().world("main").putPhysicalEntity(new PhysicalCubeEntity(
                    "hot-ship",
                    PhysicalCubeEntity.Type.PHYSICAL_BODY,
                    new BodyBounds(new Vec3d(-4.0, -2.0, -8.0), new Vec3d(4.0, 2.0, 8.0)),
                    BodyTransformSnapshot.fromRotationMatrix(
                            new Vec3d(0.0, 66.0, 800.0), Matrix3d.IDENTITY,
                            Vec3d.ZERO, Vec3d.ZERO),
                    SixFaceSignalTexture.blank(1),
                    List.of(new ExposedGridFace(
                            0, 0, -8, SensorFace.NORTH, 443.0, 0.0f, true))
            ));
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19093, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                String dynamic = get(client, webServer.url() + "api/world/dynamic?world=main");
                assertTrue(dynamic.contains("\"entityStaticVersion\":1"),
                        "the dynamic endpoint must expose the static version, got " + dynamic);
                assertTrue(dynamic.contains("\"id\":\"hot-ship\""));
                assertTrue(dynamic.contains("\"position\":["));
                assertTrue(dynamic.contains("\"bounds\":{"));
                assertFalse(dynamic.contains("rawFaces"),
                        "the dynamic snapshot must not carry face payloads");
                assertFalse(dynamic.contains("\"faces\":{"),
                        "the dynamic snapshot must not carry texture payloads");

                String full = get(client, webServer.url() + "api/world?world=main&maxTerrainCells=0");
                assertTrue(full.contains("\"entityStaticVersion\":1"),
                        "the full snapshot must expose the static version");
                assertTrue(full.contains("rawFaces"),
                        "the full snapshot keeps the static face data for caching");

                String version = get(client, webServer.url()
                        + "api/world/version?world=main&since=0&timeoutMs=0");
                assertTrue(version.contains("\"entityStaticVersion\":1"),
                        "the version endpoint must expose the static version");

                // A pose-only re-put leaves the static version unchanged.
                lodServer.engine().world("main").putPhysicalEntity(new PhysicalCubeEntity(
                        "hot-ship",
                        PhysicalCubeEntity.Type.PHYSICAL_BODY,
                        new BodyBounds(new Vec3d(-4.0, -2.0, -8.0), new Vec3d(4.0, 2.0, 8.0)),
                        BodyTransformSnapshot.fromRotationMatrix(
                                new Vec3d(5.0, 66.0, 805.0), Matrix3d.IDENTITY,
                                Vec3d.ZERO, Vec3d.ZERO),
                        SixFaceSignalTexture.blank(1),
                        List.of(new ExposedGridFace(
                                0, 0, -8, SensorFace.NORTH, 443.0, 0.0f, true))
                ));
                String versionAfter = get(client, webServer.url()
                        + "api/world/version?world=main&since=0&timeoutMs=0");
                assertTrue(versionAfter.contains("\"entityStaticVersion\":1"),
                        "a pose-only re-put must not bump the static version");
            }
        }
    }

    @Test
    void worldSpaceFacesOmitUnexposedBlankFaces() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            lodServer.engine().world("main").putPhysicalEntity(new PhysicalCubeEntity(
                    "mixed-faces",
                    PhysicalCubeEntity.Type.PHYSICAL_BODY,
                    new BodyBounds(new Vec3d(-4.0, -2.0, -8.0), new Vec3d(4.0, 2.0, 8.0)),
                    BodyTransformSnapshot.fromRotationMatrix(
                            new Vec3d(0.0, 66.0, 800.0), Matrix3d.IDENTITY,
                            Vec3d.ZERO, Vec3d.ZERO),
                    SixFaceSignalTexture.blank(1),
                    List.of(
                            new ExposedGridFace(
                                    0, 0, -8, SensorFace.NORTH, 443.0, 0.0f, true),
                            new ExposedGridFace(
                                    0, 0, 8, SensorFace.SOUTH, 293.0, 0.0f, false)
                    )
            ));
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19094, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                String full = get(client, webServer.url()
                        + "api/world?world=main&maxTerrainCells=0&faces=world");
                assertTrue(full.contains("mixed-faces"));

                int rawStart = full.indexOf("\"rawFaces\":[");
                assertTrue(rawStart >= 0, "local raw faces must still carry both records");
                int rawEnd = full.indexOf(']', rawStart);
                assertTrue(rawEnd > rawStart);
                String rawFaces = full.substring(rawStart, rawEnd + 1);
                assertTrue(rawFaces.contains("\"exposed\":false"),
                        "local rawFaces keep the blank face for diagnostics");

                int worldStart = full.indexOf("\"worldRawFaces\":[");
                assertTrue(worldStart >= 0, "faces=world must include worldRawFaces");
                int worldEnd = full.indexOf(']', worldStart);
                assertTrue(worldEnd > worldStart);
                String worldRawFaces = full.substring(worldStart, worldEnd + 1);
                assertTrue(worldRawFaces.contains("\"exposed\":true"));
                assertFalse(worldRawFaces.contains("\"exposed\":false"),
                        "world-space display faces must omit blank texel faces");
                assertFalse(worldRawFaces.contains("\"face\":\"SOUTH\""),
                        "the unexposed SOUTH face must not be restored to world space");
            }
        }
    }

    @Test
    void worldsEndpointListsEveryLiveWorldIdSorted() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            // Touch two dimension-style worlds plus the default one so discovery has
            // something to list; engine access keeps the test synchronous.
            lodServer.engine().world("minecraft_the_nether");
            lodServer.engine().world("main");
            lodServer.engine().world("minecraft_overworld");
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19095, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();
                String worlds = get(client, webServer.url() + "api/worlds");
                assertEquals(
                        "{\"worlds\":[\"main\",\"minecraft_overworld\",\"minecraft_the_nether\"]}",
                        worlds);
            }
        }
    }

    private static String get(HttpClient client, String url) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }
}
