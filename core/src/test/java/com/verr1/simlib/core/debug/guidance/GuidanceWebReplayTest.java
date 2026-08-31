package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.debug.LodDebugWebServer;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidanceWebReplayTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void runsListSingleRunAndReplayPageServed() throws Exception {
        // Fabricate one finished run file in the runs directory.
        MissileRunRecorder recorder = new MissileRunRecorder(
                "replay-test-missile", SeekerKind.RADAR,
                Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0), 0L
        );
        recorder.recordFrame(
                0L, Vec3d.ZERO, new Vec3d(0.0, 0.0, 1.0),
                new MissileSeekerFrame(
                        SeekerKind.RADAR, true, new Vec3d(0.0, 0.0, 1.0),
                        "ship-1", 0.8, "TRACKING"),
                Map.of("ship-1", new Vec3d(0.0, 66.0, 900.0))
        );
        recorder.recordEvent(new MissileEvent(
                100L, MissileEventType.HIT, "ship-1", new Vec3d(0.0, 66.0, 900.0)
        ));
        recorder.finish(new MissileOutcome(
                true, "ship-1", 100L, new Vec3d(0.0, 66.0, 900.0),
                MissileOutcome.MissReason.NONE, 0.0, "ship-1", 100L, 0
        ));
        recorder.writeJson(temporaryDirectory);
        // A matrix report.json in the same directory must not break the runs listing.
        java.nio.file.Files.writeString(
                temporaryDirectory.resolve("report.json"),
                "{\"totalRuns\":1}", java.nio.charset.StandardCharsets.UTF_8);

        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19092, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();
                String dir = temporaryDirectory.toAbsolutePath().toString();

                String runs = get(client, webServer.url() + "api/guidance/runs?dir=" + encode(dir));
                assertTrue(runs.contains("\"ok\":true"));
                assertTrue(runs.contains("replay-test-missile.json"));
                assertTrue(runs.contains("\"hit\":true"));
                assertTrue(runs.contains("\"seekerKind\":\"RADAR\""));
                assertTrue(!runs.contains("report.json"),
                        "report.json must be excluded from the runs listing");
                // The whole payload must parse as valid JSON (no trailing missing values).
                com.verr1.simlib.core.debug.guidance.GuidanceRunReader.parse(runs);

                String run = get(client, webServer.url() + "api/guidance/run?dir="
                        + encode(dir) + "&id=replay-test-missile");
                assertTrue(run.contains("\"hit\":true"));
                assertTrue(run.contains("\"hitVesselId\":\"ship-1\""));
                assertTrue(run.contains("\"frames\":["));

                // Path traversal must be rejected.
                String traversal = get(client, webServer.url()
                        + "api/guidance/run?dir=" + encode(dir) + "&id=" + encode("../../x"));
                assertTrue(traversal.contains("\"ok\":false"));

                // The standalone 2D replay page is gone: the 3D viewer is the only
                // playback platform (replay + live trail overlay).
                HttpResponse<String> legacy = client.send(
                        HttpRequest.newBuilder(
                                URI.create(webServer.url() + "guidance")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(404, legacy.statusCode(),
                        "the 2D /guidance page must be removed");

                // The 3D viewer is the same simulation playback platform: it serves the
                // runs-dir / run-select / frame-slider / play controls and honors ?world=.
                String viewer = get(client, webServer.url());
                assertTrue(viewer.contains("id=\"guidance-frame-slider\""));
                assertTrue(viewer.contains("id=\"guidance-play-btn\""));
                assertTrue(viewer.contains("id=\"guidance-load-runs\""));
                assertTrue(viewer.contains("function drawGuidanceReplay()"));
                assertTrue(viewer.contains("debugViewParams.get('world')"));
                // Live trajectories are overlay polylines fed by the trails endpoint,
                // not ghost-box entities.
                assertTrue(viewer.contains("function drawGuidanceLiveTrails()"));
                assertTrue(viewer.contains("/api/guidance/live/trails"));

                // The world snapshot must stay light: local raw faces by default (the
                // viewer applies the entity pose client-side), world-space faces opt-in.
                // World-space faces triple the payload and froze the viewer at ~2 Hz.
                lodServer.putPhysicalEntity("main", new com.verr1.simlib.core.body.PhysicalCubeEntity(
                        "face-probe", com.verr1.simlib.core.body.PhysicalCubeEntity.Type.PHYSICAL_BODY,
                        new com.verr1.simlib.core.body.BodyBounds(
                                Vec3d.ZERO, new Vec3d(1.0, 1.0, 1.0)),
                        com.verr1.simlib.core.body.BodyTransformSnapshot.identity(
                                new Vec3d(0.0, 64.0, 100.0)),
                        com.verr1.simlib.core.surface.SixFaceSignalTexture.blank(1),
                        java.util.List.of(new com.verr1.simlib.core.surface.ExposedGridFace(
                                0, 0, 0, com.verr1.simlib.core.signal.SensorFace.UP,
                                320.0, 0.0f, true))
                ));
                // The update goes through the LOD worker: poll until the entity appears.
                String worldDefault = null;
                for (int attempt = 0; attempt < 40 && worldDefault == null; attempt++) {
                    String candidate = get(client, webServer.url()
                            + "api/world?world=main&maxTerrainCells=0");
                    if (candidate.contains("face-probe")) {
                        worldDefault = candidate;
                    } else {
                        Thread.sleep(50L);
                    }
                }
                org.junit.jupiter.api.Assertions.assertNotNull(worldDefault,
                        "the face-probe entity must reach the world snapshot");
                assertTrue(worldDefault.contains("rawFaces"),
                        "default snapshot must keep local raw faces");
                assertTrue(!worldDefault.contains("worldRawFaces"),
                        "default snapshot must exclude worldRawFaces");
                String worldFaces = get(client, webServer.url()
                        + "api/world?world=main&maxTerrainCells=0&faces=world");
                assertTrue(worldFaces.contains("worldRawFaces"),
                        "faces=world must include worldRawFaces");
                assertTrue(viewer.contains("SNAPSHOT_MIN_INTERVAL_MS"),
                        "the viewer must throttle per-version snapshot refetches");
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

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
