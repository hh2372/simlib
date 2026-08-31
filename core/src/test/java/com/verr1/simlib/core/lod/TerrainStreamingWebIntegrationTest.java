package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.debug.LodDebugWebServer;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.world.SlmtEncoder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainStreamingWebIntegrationTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void servesManifestCompactTileAndSeparatedViewerScript() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            lodServer.putTerrainCell("main", new LodTerrainCell(
                    0, 0, 0, 0, 0,
                    LodTerrainCell.Type.SOLID,
                    1.0f, 1.0f, 1.0f,
                    0, 4, 1.0f, 0xff));
            // The fixed web-radar debug scan traces the beam range profile over 4.8 km. This
            // cell sits at z 148..152 m on the beam path and spans y 4..8 m, so the horizontal
            // beam from y=6 m passes through it and it must reconstruct into a visible terrain
            // footprint in the clutter raster (the beam's az sub-beams diverge only a few
            // meters at this range, so they still hit the 4 m wide block).
            lodServer.putTerrainCell("main", new LodTerrainCell(
                    0, 9, 0, 1, 1,
                    LodTerrainCell.Type.SOLID,
                    1.0f, 1.0f, 1.0f,
                    4, 8, 1.0f, 0xff));
            waitUntilProcessed(lodServer, 2L);

            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19091, true)) {
                webServer.start();
                assertTrue(webServer.boundPort() > 0);
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                String manifest = getText(client, webServer.url() + "api/terrain/manifest?world=main");
                assertTrue(manifest.contains("\"formatVersion\":1"));
                assertTrue(manifest.contains("\"tileChunks\":8"));
                assertTrue(manifest.contains("\"x\":0,\"z\":0"));

                byte[] tile = getBytes(client, webServer.url() + "api/terrain/tile?world=main&x=0&z=0&lod=0");
                assertTrue(tile.length > SlmtEncoder.HEADER_BYTES);
                assertEquals("SLMT", new String(tile, 0, 4, StandardCharsets.US_ASCII));

                String html = getText(client, webServer.url());
                assertTrue(html.contains("/viewer/terrain-streaming.js"));
                assertTrue(!html.contains("id=\"ir-hires\""));
                assertTrue(html.contains("id=\"block-ship\""));
                assertTrue(html.contains("/api/put/vs-block-ship"));
                assertTrue(!html.contains("IR_HIRES_FRAME_INTERVAL_MS"));
                assertTrue(html.contains("id=\"ir-resolution\""));
                assertTrue(html.contains("Math.min(1048576, irSize * irSize)"));
                assertTrue(html.contains("max=\"1024\""));
                assertTrue(html.contains("Math.max(4, Math.min(1024, parsed))"));
                assertTrue(html.contains("id=\"ir-white-bg\""));
                assertTrue(html.contains("irWhiteBackgroundDebug"));
                assertTrue(html.contains("seekerResolutionNN()"));
                assertTrue(!html.contains("createInfraredFramebuffer"));
                assertTrue(!html.contains("renderInfraredGpu"));
                assertTrue(!html.contains("appendInfraredEntityRawFaces"));
                assertTrue(html.contains("temperatureKelvin"));
                // Blank bounding-box texels must never become black display faces. The
                // texture path now emits only mapped texel rectangles, the local raw-face
                // path merges adjacent coplanar faces into large rectangles instead of
                // painting a whole bounding-box face with a dark average.
                assertTrue(html.contains("raw.exposed === false"));
                assertTrue(html.contains("drawEntityRawFaces2D"));
                assertTrue(html.contains("Opaque cold surfaces remain visible"));
                assertTrue(html.contains("sorted[index] = value"));
                assertTrue(!html.contains("sceneValue = target > 0 ? value : backgroundValue"));
                assertTrue(!html.contains("sceneValue = targetPositive ? value : backgroundValue"));
                assertTrue(html.contains("const targetSurface = !background || Math.abs(contrast) > 1.0e-12"));
                assertTrue(html.contains("Number.isFinite(raw.lwirRadiance) && raw.lwirRadiance <= 0"));
                assertTrue(html.contains("function mergeGridRects("));
                assertTrue(html.contains("function textureFacePolygons("));
                assertTrue(html.contains("absolute > 0 || contrast > 0"));
                // Bounding-box texels are additionally grouped by their authoritative
                // inward depth before rectangle merging, so height steps on top/bottom
                // faces cannot be bridged by one averaged phantom face.
                assertTrue(html.contains("depthBuckets"));
                assertTrue(html.contains("Math.round((depths[index] || 0) * 4096)"));
                // Raw faces carry the server-computed canonical plane, and the client
                // only falls back to local plane math for snapshots from older builds.
                assertTrue(html.contains("Number(raw.plane)"));
                assertTrue(html.contains("function rawFaceRectPolygons("));
                assertTrue(html.contains("function rawFaceRectCorners("));
                assertTrue(!html.contains("function appendEntityFace("));
                assertTrue(html.contains("radarMaxOcclusionRays=256"));
                assertTrue(html.contains("&includeRadar=false"));
                assertTrue(html.contains("RADAR_FRAME_INTERVAL_MS = 50"));
                assertTrue(html.contains("Array.isArray(frame.tracks)"));
                assertTrue(html.contains("Array.isArray(frame.detections)"));
                assertTrue(html.contains("detection.kind !== 'CLUTTER'"));
                assertTrue(html.contains("debugSweepAzimuth"));
                assertTrue(!html.contains("&maxRange=4800&mode=TRACK"));
                assertTrue(html.contains("/api/radar/fire-control"));
                assertTrue(html.contains("updateRadarDisplayForViewMotion()"));
                // The legacy camera-motion scope-shift helper was removed together with the
                // old frontend-owned residue logic; nothing may reference it anymore.
                assertTrue(!html.contains("shiftRadarScope("));
                assertTrue(html.contains("frame.sweepElevationRadians"));
                assertTrue(!html.contains("frameAgeMs / sweepPeriodMs"));
                assertTrue(!html.contains("RADAR_VIEW_RESET_ANGLE_COS"));
                // Every visible radar layer consumes a server-authoritative display field.
                // JavaScript must not reconstruct clutter physics or collapse target cells.
                assertTrue(html.contains("authoritativeClutterCanvas(frame)"));
                assertTrue(html.contains("Array.isArray(frame.instantaneousField)"));
                // Ships are an independent vector layer: one backend target span becomes one
                // green line, drawn outside the clutter/PPI phosphor and never accumulated.
                assertTrue(html.contains("function drawRadarTargetVectorLayer("));
                assertTrue(html.contains("drawRadarTargetVectorLayer(frame, x, y, w, plotH"));
                assertTrue(html.contains("const targetSpans = authoritativeTargetField(frame)"));
                assertTrue(html.contains("for (const target of targetSpans)"));
                assertTrue(html.contains("layer: 'target-vector-line'"));
                assertTrue(html.contains("ctx.moveTo(centerX - halfLength, py)"));
                assertTrue(html.contains("ctx.lineTo(centerX + halfLength, py)"));
                // The old target rectangles and the instantaneous-cell ellipse blobs are gone;
                // nothing may reintroduce a phosphor-style ship marker. Reading the
                // instantaneous field is still allowed (it backs the legacy span fallback),
                // but it must no longer be a drawing path of its own.
                assertTrue(!html.contains("layer: 'target-span'"));
                assertTrue(!html.contains("layer: 'instantaneous-cell'"));
                assertTrue(!html.contains("ctx.ellipse(px, py"));
                assertTrue(!html.contains("ctx.strokeRect(pxMin, pyMin"));
                assertTrue(!html.contains("radarRasterReconstruct"));
                assertTrue(!html.contains("clientClutterCanvas("));
                assertTrue(!html.contains("ctx.moveTo(px - halfWidth, py)"));
                assertTrue(!html.contains("RADAR_PERSISTENT_TAU_MS"));
                assertTrue(!html.contains("betweenFrameDecay"));
                assertTrue(!html.contains("drawRadarFrame.backendSweep"));
                assertTrue(!html.contains("Math.random() * plotH"));
                assertTrue(html.contains("frame.displayGrid"));
                // Frontend layout: debug controls live in categorized tabs instead of one
                // overflowing header bar; every pre-refactor control id keeps working.
                assertTrue(html.contains("data-tab=\"world\""));
                assertTrue(html.contains("data-tab=\"objects\""));
                assertTrue(html.contains("data-tab=\"ir\""));
                assertTrue(html.contains("data-tab=\"radar\""));
                assertTrue(html.contains("data-tab=\"rays\""));
                assertTrue(html.contains("data-tab=\"guidance\""));
                assertTrue(html.contains("data-tab=\"carrier\""));
                assertTrue(html.contains("id=\"tab-world\""));
                assertTrue(html.contains("id=\"tab-radar\""));
                assertTrue(html.contains("id=\"tab-guidance\""));
                assertTrue(html.contains("id=\"tab-carrier\""));
                assertTrue(html.contains("id=\"radar-mode\""));
                assertTrue(html.contains("id=\"guidance-runs-dir\""));
                assertTrue(html.contains("id=\"carrier-apply\""));
                assertTrue(!html.contains("id=\"replay-bar\""));
                assertTrue(!html.contains("id=\"carrier-bar\""));
                // IR and radar pictures are movable/resizable/closable floating windows;
                // the ship list is a DOM table fed by the world snapshot, and the old
                // six-face texture atlas panel is gone for good.
                assertTrue(html.contains("id=\"win-ir\""));
                assertTrue(html.contains("id=\"win-radar\""));
                assertTrue(html.contains("id=\"win-ships\""));
                assertTrue(html.contains("id=\"ship-table-body\""));
                assertTrue(html.contains("class=\"float-win\""));
                assertTrue(html.contains("float-resize"));
                assertTrue(html.contains("function drawSensorWindows("));
                assertTrue(html.contains("drawSensorWindows(entities)"));
                assertTrue(html.contains("function updateShipTable("));
                assertTrue(html.contains("function startWinDrag("));
                assertTrue(html.contains("function startWinResize("));
                assertTrue(!html.contains("drawAtlas"));
                assertTrue(!html.contains("drawFaceGrid"));
                assertTrue(!html.contains("face thermal-signal/depth textures"));
                // The terrain tile layer and the inline entity layer must compute the same
                // scene width; a leftover 260 px side-panel reservation desyncs the two
                // projections and makes ships slide over the terrain when the camera moves.
                assertTrue(!html.contains("canvas.clientWidth - 260"));
                // The canvas write must transpose the column-major cells back to row-major
                // pixels and flip the range axis; without it the clutter paints as a
                // scrambled vertical column instead of the azimuth/range scan.
                assertTrue(html.contains("displayRow * field.columns + column"));
                assertTrue(html.contains("frame.clutterSignature"));
                assertTrue(!html.contains("RADAR_SCOPE_HALF_LIFE_MS"));
                assertTrue(!html.contains("RADAR_MOTION_YAW_HALF_LIFE"));
                assertTrue(!html.contains("echoHistory"));
                assertTrue(!html.contains("frame.clutterRaster"));
                assertTrue(!html.contains("Math.min(0.08, dtMs * 0.00023)"));
                String javascript = getText(client, webServer.url() + "viewer/terrain-streaming.js");
                assertTrue(javascript.contains("/api/terrain/manifest"));
                assertTrue(javascript.contains("drawElements"));
                assertTrue(!javascript.contains("renderInfraredTerrainWebGl"));
                assertTrue(!javascript.contains("uInfrared"));
                // Same projection width as the inline entity layer (see the html check above).
                assertTrue(!javascript.contains("clientWidth - 260"));

                String placedShip = getText(client, webServer.url()
                        + "api/put/vs-block-ship?world=main&id=vs-demo-block-ship"
                        + "&pos=200,96,220&yaw=0&resolution=64");
                assertTrue(placedShip.contains("\"path\":\"vs-style-surface-patch\""));
                assertTrue(placedShip.contains("\"blocks\":"));
                assertTrue(placedShip.contains("\"exposedFaces\":"));
                assertTrue(placedShip.contains("\"missingFaces\":0"));
                assertTrue(placedShip.contains("\"extraFaces\":0"));
                assertTrue(placedShip.contains("\"positionMismatches\":0"));
                assertTrue(placedShip.contains("\"surfacePatches\":377"));
                assertTrue(placedShip.contains("\"patchMissingFaces\":0"));
                assertTrue(placedShip.contains("\"patchExtraFaces\":0"));
                assertTrue(placedShip.contains("\"patchDuplicateFaces\":0"));
                assertTrue(placedShip.contains("\"patchPhantomCells\":0"));
                assertTrue(placedShip.contains("\"patchOutOfRectangleFaces\":0"));
                assertTrue(placedShip.contains("\"patchPositionMismatches\":0"));
                assertTrue(placedShip.contains("\"patchAttributeMismatches\":0"));
                // World-space faces are opt-in (faces=world): the default snapshot stays
                // light and the viewer applies the entity pose client-side.
                String worldWithShip = waitForText(
                        client,
                        webServer.url() + "api/world?world=main&resolution=8&maxTerrainCells=0&faces=world",
                        "\"id\":\"vs-demo-block-ship\""
                );
                assertTrue(worldWithShip.contains("\"rawFaces\":["));
                assertTrue(worldWithShip.contains("\"worldRawFaces\":["));
                assertTrue(worldWithShip.contains("\"lwirRadiance\":["));

                postJson(client, webServer.url() + "api/debug/viewer-frame",
                        "{\"terrain\":{\"renderedSubcells\":8},\"render\":{\"triangles\":12}}");
                String viewerFrames = getText(client, webServer.url() + "api/debug/recent/viewer-frames");
                assertTrue(viewerFrames.contains("\"kind\":\"viewerFrame\""));
                assertTrue(viewerFrames.contains("\"renderedSubcells\":8"));

                String webEvents = getText(client, webServer.url() + "api/debug/recent/web-events");
                assertTrue(webEvents.contains("\"path\":\"/api/terrain/manifest\""));

                String seeker32 = getText(client, webServer.url()
                        + "api/sensor/frame?world=main&origin=0,96,-36&forward=0,0,1&up=0,1,0"
                        + "&fovDegrees=70&maxRange=4800&n=32&maxTargets=4&maxSamplesPerTarget=4"
                        + "&includeRadar=false");
                assertTrue(seeker32.contains("\"width\":32"));
                assertTrue(seeker32.contains("\"height\":32"));
                assertTrue(seeker32.contains("\"occlusionRaysUsed\":1024"));
                assertTrue(seeker32.contains("\"radar\":null"));

                String radarFrame = getText(client, webServer.url()
                        + "api/radar/frame?world=main&origin=0,96,-36"
                        + "&forward=0.615457,0,0.788171&up=0,1,0"
                        + "&fovDegrees=20&maxRange=4800&maxTargets=4&radarMaxOcclusionRays=256"
                        + "&sweepAzimuth=0&sweepElevation=0");
                assertTrue(radarFrame.contains("\"echoes\":["));
                assertTrue(radarFrame.contains("\"extentCells\":["), radarFrame);
                assertTrue(radarFrame.contains("\"instantaneousField\":[{"), radarFrame);
                assertTrue(radarFrame.contains("\"targetField\":[{"), radarFrame);
                int instantaneousStart = radarFrame.indexOf("\"instantaneousField\":[");
                int instantaneousEnd = radarFrame.indexOf("],\"targetField\":[", instantaneousStart);
                String instantaneous = radarFrame.substring(instantaneousStart, instantaneousEnd);
                assertTrue(countOccurrences(
                                instantaneous, "\"sourceId\":\"vs-demo-block-ship\""
                        ) >= 2,
                        "extended ship must remain multiple authoritative display cells: "
                                + instantaneous
                );
                int targetStart = radarFrame.indexOf("\"targetField\":[");
                int targetEnd = radarFrame.indexOf("],\"tracks\":[", targetStart);
                String targetField = radarFrame.substring(targetStart, targetEnd);
                assertTrue(targetField.contains("\"azimuthMinRadians\":"));
                assertTrue(targetField.contains("\"azimuthMaxRadians\":"));
                assertTrue(targetField.contains("\"rangeMinMeters\":"));
                assertTrue(targetField.contains("\"rangeMaxMeters\":"));
                assertTrue(countOccurrences(
                        targetField, "\"sourceId\":\"vs-demo-block-ship\""
                ) >= 1);
                // Held ship element: once detected, the whole-hull span must survive frames in
                // which the beam is pointed away, instead of flashing for one frame per scan.
                String awayFrame = getText(client, webServer.url()
                        + "api/radar/frame?world=main&origin=0,96,-36"
                        + "&forward=0.615457,0,0.788171&up=0,1,0"
                        + "&fovDegrees=20&maxRange=4800&maxTargets=4&radarMaxOcclusionRays=256"
                        + "&sweepAzimuth=-0.7&sweepElevation=0");
                int awayTargetStart = awayFrame.indexOf("\"targetField\":[");
                int awayTargetEnd = awayFrame.indexOf("],\"tracks\":[", awayTargetStart);
                String awayTargetField = awayFrame.substring(awayTargetStart, awayTargetEnd);
                assertTrue(awayTargetField.contains("\"sourceId\":\"vs-demo-block-ship\""),
                        "the ship element must be held while the beam looks elsewhere: "
                                + awayTargetField);
                // The persistent field is environment residue only: no target may be painted
                // into it, otherwise the ship would fade slowly instead of tracking detection.
                int persistentStart = radarFrame.indexOf("\"persistentField\":[");
                int persistentEnd = radarFrame.indexOf("],\"quality\":", persistentStart);
                String persistent = radarFrame.substring(persistentStart, persistentEnd);
                assertTrue(!persistent.contains("vs-demo-block-ship"), persistent);
                assertTrue(radarFrame.contains("\"tracks\":["));
                assertTrue(html.contains("signedAzimuthRadians"));
                assertTrue(radarFrame.contains("\"sectorAzimuth\":"));
                assertTrue(radarFrame.contains("\"clutterReset\":"));
                assertTrue(radarFrame.contains("\"clutterSignature\":{"));
                assertTrue(radarFrame.contains("\"clutterField\":{"));
                assertTrue(radarFrame.contains("\"displayGrid\":{"));
                assertTrue(radarFrame.contains("\"azimuthCellWidthRadians\":"));
                assertTrue(radarFrame.contains("\"elevationCellWidthRadians\":"));
                assertTrue(radarFrame.contains("\"rangeCellWidthMeters\":"));
                assertTrue(radarFrame.contains(
                        "\"encoding\":\"u8-base64-column-major-near-to-far\""
                ));
                assertTrue(radarFrame.contains("\"receiverNoisePower\":"));
                assertTrue(radarFrame.contains("\"rangeResolutionMeters\":"));
                assertTrue(radarFrame.contains("\"timestampNanos\":"));
                assertTrue(!radarFrame.contains("\"clutterRaster\":{"));

                String fixedFarRadarFrame = getText(client, webServer.url()
                        + "api/radar/frame?world=main&origin=2,6,0&forward=0,0,1&up=0,1,0"
                        + "&fovDegrees=70&maxRange=4800&maxTargets=4"
                        + "&radarMaxOcclusionRays=256&sweepAzimuth=0");
                assertTrue(fixedFarRadarFrame.contains("\"sectorAzimuth\":0"));
                RadarRaster fixedRaster = radarRasterFromAuthority(fixedFarRadarFrame);
                assertEquals(96, fixedRaster.columns());
                assertEquals(64, fixedRaster.rows());
                // The exact authoritative raster only paints terrain returns: the horizontal
                // beam at az 0 from y=6 m passes through the terrain block at z~150 m, while
                // the off-axis block ship stays out of the ground map.
                int beamRow = (int) Math.floor(150.0 / 4_800.0 * fixedRaster.rows());
                int illuminatedColumns = 0;
                for (int column = 0; column < fixedRaster.columns(); column++) {
                    if (fixedRaster.cells()[column * fixedRaster.rows() + beamRow] > 0) {
                        illuminatedColumns++;
                    }
                }
                assertTrue(
                        illuminatedColumns >= 5,
                        "the terrain footprint should paint a narrow beam column band, columns="
                                + illuminatedColumns
                );

                String fireControl = getText(client, webServer.url()
                        + "api/radar/fire-control?world=main&targetId=missing-target"
                        + "&origin=0,96,-36&forward=0,0,1&up=0,1,0");
                assertTrue(fireControl.contains("\"mode\":\"LOST\""));
                assertTrue(fireControl.contains("\"track\":null"));
                assertTrue(fireControl.contains("\"targetDirection\":null"));
                assertTrue(fireControl.contains("\"instantaneousField\":["));
                assertTrue(fireControl.contains("\"targetField\":["));
                assertTrue(fireControl.contains("\"clutterField\":{"));
                assertTrue(fireControl.contains("\"displayGrid\":{"));

                String activeSeeker = getText(client, webServer.url()
                        + "api/radar/seeker?world=main&origin=0,96,-36&forward=0,0,1&up=0,1,0");
                assertTrue(activeSeeker.contains("\"mode\":\""));
                assertTrue(activeSeeker.contains("\"targetDirection\":"));
                assertTrue(activeSeeker.contains("\"instantaneousField\":["));
                assertTrue(activeSeeker.contains("\"targetField\":["));
                assertTrue(activeSeeker.contains("\"clutterField\":{"));
                assertTrue(activeSeeker.contains("\"displayGrid\":{"));

                StringBuilder denseRayBody = new StringBuilder(160_000);
                denseRayBody.append("{\"world\":\"main\",\"opaqueThreshold\":0.5,\"rays\":[");
                for (int i = 0; i < 1_200; i++) {
                    if (i > 0) denseRayBody.append(',');
                    denseRayBody.append("{\"ox\":-2,\"oy\":1,\"oz\":1,\"tx\":6,\"ty\":1,\"tz\":1}");
                }
                denseRayBody.append("]}");
                String denseRayResponse = postJson(
                        client,
                        webServer.url() + "api/debug/rays/batch",
                        denseRayBody.toString()
                );
                assertTrue(denseRayResponse.contains("\"i\":1199"));
                assertTrue(denseRayResponse.contains("\"blocked\":true"));
            }
        }
    }

    /**
     * A moving radar must keep its clutter raster. The cache identity used to quantize the
     * radar origin into 25 m buckets, so crossing a bucket edge discarded the whole raster:
     * the terrain appeared for a few frames and then vanished instantly, while a stationary
     * radar faded smoothly. Position changes may now only act through the normal per-cell
     * decay and re-illumination, exactly like standing still.
     */
    @Test
    void movingRadarKeepsClutterRasterInsteadOfResettingIt() throws Exception {
        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            for (int chunkZ = 8; chunkZ <= 11; chunkZ++) {
                lodServer.putTerrainCell("main", new LodTerrainCell(
                        0, chunkZ, 0, 1, 1,
                        LodTerrainCell.Type.SOLID,
                        1.0f, 1.0f, 1.0f,
                        4, 8, 1.0f, 0xff));
            }
            waitUntilProcessed(lodServer, 4L);

            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19092, true)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build();

                int resetsWhileMoving = 0;
                int framesWithClutter = 0;
                // Steps of 40 m cross several of the old 25 m cache buckets.
                for (int step = 0; step < 6; step++) {
                    String frame = getText(client, webServer.url()
                            + "api/radar/frame?world=main&origin=" + (step * 40) + ",6,0"
                            + "&forward=0,0,1&up=0,1,0&fovDegrees=70&maxRange=4800"
                            + "&maxTargets=4&radarMaxOcclusionRays=256&sweepAzimuth=0");
                    if (step > 0 && frame.contains("\"clutterReset\":true")) {
                        resetsWhileMoving++;
                    }
                    RadarRaster raster = radarRasterFromAuthority(frame);
                    int nonZero = 0;
                    for (int cell : raster.cells()) {
                        if (cell > 0) {
                            nonZero++;
                        }
                    }
                    if (nonZero > 0) {
                        framesWithClutter++;
                    }
                }

                assertEquals(0, resetsWhileMoving,
                        "platform motion alone must not reset the clutter raster");
                assertTrue(framesWithClutter >= 5,
                        "the moving radar must keep painting terrain clutter, frames="
                                + framesWithClutter);
            }
        }
    }

    private static String getText(HttpClient client, String url) throws Exception {
        HttpResponse<String> response = client.send(
                // The write header is required on state-changing endpoints (CSRF guard);
                // sending it on reads too is harmless.
                HttpRequest.newBuilder(URI.create(url))
                        .header("X-Simlib-Write", "1")
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    private static byte[] getBytes(HttpClient client, String url) throws Exception {
        HttpResponse<byte[]> response = client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("X-Simlib-Write", "1")
                        .GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    private static String postJson(HttpClient client, String url, String body) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .header("X-Simlib-Write", "1")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    /** Decodes the exact u8 raster consumed by the browser; no physical math is repeated. */
    private static RadarRaster radarRasterFromAuthority(String json) {
        int fieldStart = json.indexOf("\"clutterField\":{");
        assertTrue(fieldStart >= 0, json);
        int fieldEnd = json.indexOf('}', fieldStart);
        assertTrue(fieldEnd > fieldStart, json);
        String field = json.substring(fieldStart, fieldEnd + 1);
        int columns = (int) jsonDouble(field, "\"columns\":", 0);
        int rows = (int) jsonDouble(field, "\"rows\":", 0);
        String encoding = jsonString(field, "\"encoding\":", 0);
        assertEquals("u8-base64-column-major-near-to-far", encoding);
        byte[] bytes = Base64.getDecoder().decode(jsonString(field, "\"dataBase64\":", 0));
        assertEquals(columns * rows, bytes.length);
        int[] cells = new int[bytes.length];
        for (int index = 0; index < bytes.length; index++) {
            cells[index] = Byte.toUnsignedInt(bytes[index]);
        }
        return new RadarRaster(columns, rows, cells);
    }

    private static double jsonDouble(String json, String key, int fromIndex) {
        int start = json.indexOf(key, fromIndex);
        assertTrue(start >= 0, "missing " + key);
        start += key.length();
        int end = start;
        while (end < json.length() && "+-0123456789.eE".indexOf(json.charAt(end)) >= 0) {
            end++;
        }
        return Double.parseDouble(json.substring(start, end));
    }

    private static String jsonString(String json, String key, int fromIndex) {
        int start = json.indexOf(key, fromIndex);
        assertTrue(start >= 0, "missing " + key);
        start = json.indexOf('"', start + key.length());
        assertTrue(start >= 0, "missing value for " + key);
        int end = json.indexOf('"', start + 1);
        assertTrue(end > start, "unterminated value for " + key);
        return json.substring(start + 1, end);
    }

    private static int countOccurrences(String value, String needle) {
        int count = 0;
        int cursor = 0;
        while ((cursor = value.indexOf(needle, cursor)) >= 0) {
            count++;
            cursor += needle.length();
        }
        return count;
    }

    private record RadarRaster(int columns, int rows, int[] cells) {
    }

    private static void waitUntilProcessed(
            LodWorldServer server,
            long expectedUpdates
    ) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (server.stats().processedUpdates() < expectedUpdates
                && System.nanoTime() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue(
                server.stats().processedUpdates() >= expectedUpdates,
                "terrain updates were not processed"
        );
    }

    private static String waitForText(HttpClient client, String url, String expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        String body = "";
        while (System.nanoTime() < deadline) {
            body = getText(client, url);
            if (body.contains(expected)) {
                return body;
            }
            Thread.sleep(20L);
        }
        return body;
    }
}
