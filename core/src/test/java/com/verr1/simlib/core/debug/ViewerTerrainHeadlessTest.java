package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorldServer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Boots the real web server with a memory-only game-like world, then drives the REAL
 * viewer page (inline scripts + terrain-streaming.js) inside Node with DOM/WebGL stubs.
 * The WebGL stub records drawElements calls, so the test proves the whole browser-side
 * pipeline (manifest -> tile fetch -> upload -> draw) end-to-end, not just the backend.
 */
class ViewerTerrainHeadlessTest {

    @TempDir
    Path temporaryDirectory;

    @Test void viewerStreamsAndDrawsTerrainTilesHeadlessly() throws Exception { runViewer(false); }
    @Test void viewerStreamsVoxelTilesHeadlessly() throws Exception { runViewer(true); }

    private void runViewer(boolean voxels) throws Exception {
        Process driver = null;
        try {
            Process which = new ProcessBuilder("node", "--version")
                    .redirectErrorStream(true).start();
            String version = new String(which.getInputStream().readAllBytes()).trim();
            boolean finished = which.waitFor(10, TimeUnit.SECONDS);
            Assumptions.assumeTrue(finished && version.startsWith("v"),
                    "node not available on this machine");
        } catch (IOException noNode) {
            Assumptions.assumeTrue(false, "node not available: " + noNode);
        }

        try (LodWorldServer lodServer = LodWorldServer.createForTerrainRoot(temporaryDirectory)) {
            lodServer.start();
            // Game-like world: 16x16 memory-only chunks around origin (4 tiles).
            List<LodTerrainChunk> chunks = new ArrayList<>();
            for (int cx = -8; cx < 8; cx++) {
                for (int cz = -8; cz < 8; cz++) {
                    chunks.add(chunk(cx, cz));
                }
            }
            // A second visit sees both the empty placeholder and the real dimension.
            lodServer.engine().world("main");
            // Distant descriptors make refining only after full coverage observable.
            for (int i = 0; i < 24; i++) chunks.add(chunk(512 + i * 8, 0));
            if (voxels) {
                var store=lodServer.engine().openTerrain("minecraft_overworld",null);
                var layer=new byte[4096];
                java.util.Arrays.fill(layer,0,256,(byte)1);
                var section=new com.verr1.simlib.core.world.LodTerrainSnapshot.Section(4,layer);
                for (var chunk:chunks) lodServer.engine().putTerrainChunkSnapshot(
                        new com.verr1.simlib.core.world.LodTerrainSnapshot.Chunk("minecraft_overworld",
                                chunk.chunkX(),chunk.chunkZ(),64,80,List.of(section)));
                store.flushWrites();
            } else lodServer.engine().world("minecraft_overworld").loadTerrainChunks(chunks);
            // In-game the world carries player markers; the viewer must spawn the camera at
            // the player (not world origin) so the 3D view looks at the loaded terrain.
            lodServer.engine().world("minecraft_overworld").putPlayerMarker(
                    new com.verr1.simlib.core.world.LodPlayerMarker(
                            "p1", "tester",
                            new com.verr1.simlib.core.math.Vec3d(40.0, 70.0, 40.0), 71.8));
            try (LodDebugWebServer webServer = LodDebugWebServer.create(lodServer, 19093, false)) {
                webServer.start();
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2)).build();
                // One raw-face entity in front of the camera spawn (player marker +24m,
                // facing +z) so the headless run also exercises the persistent-VBO
                // entity pipeline (drawArrays in the WebGL stub), not just terrain tiles.
                getWrite(client, webServer.url()
                        + "api/put/vs-block-ship?world=minecraft_overworld&pos=40,84,220");
                String page = get(client, webServer.url());
                String streamingJs = get(client, webServer.url() + "viewer/terrain-streaming.js");
                assertTrue(page.contains("terrain-streaming.js"));

                Path work = Files.createDirectories(temporaryDirectory.resolve("headless"));
                Files.writeString(work.resolve("page.html"), page, StandardCharsets.UTF_8);
                Files.writeString(work.resolve("terrain-streaming.js"), streamingJs, StandardCharsets.UTF_8);
                Files.writeString(work.resolve("driver.mjs"), driverScript(), StandardCharsets.UTF_8);

                ProcessBuilder builder = new ProcessBuilder(
                        "node", "driver.mjs", webServer.url().replace("http://", "").replace("/", ""))
                        .directory(work.toFile())
                        .redirectErrorStream(true);
                driver = builder.start();
                String output = new String(driver.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                boolean done = driver.waitFor(60, TimeUnit.SECONDS);
                System.out.println("DRIVER OUTPUT:\n" + output);

                assertTrue(done, "driver timed out");
                assertTrue(output.contains("MANIFEST_OK tiles>0: true"),
                        "manifest must expose tiles, output:\n" + output);
                assertTrue(output.contains("STARTUP_OK: true"), "world choice and near-first streaming:\n" + output);
                assertTrue(output.contains("DRAWS>0: true"),
                        "WebGL stub must record drawElements calls, output:\n" + output);
                assertTrue(output.contains("ENTITY_DRAWS>0: true"),
                        "WebGL stub must record entity drawArrays calls (persistent VBO path), output:\n" + output);
                // Stale coarse-layer regression: when a tile refines from the
                // coarse mega bucket into a fine resident, the bucket's merged GPU buffers
                // must be rebuilt without it. The old code called rebuildFarBucket without
                // setting bucket.dirty, which silently no-op'd and left the coarse copy on
                // the GPU forever (a stale 32m-voxel world drawn on top of the fine one).
                assertTrue(output.contains("STALE_BUFFERED_BUCKETS=0: true"),
                        "empty mega buckets must not retain GPU buffers, output:\n" + output);
                assertTrue(output.contains("MIXED_TILES=0: true"),
                        "a tile must never be drawn both as resident and inside a bucket, output:\n" + output);
            }
        } finally {
            if (driver != null && driver.isAlive()) {
                driver.destroyForcibly();
            }
        }
    }

    private static String driverScript() {
        return """
                // Headless driver: minimal DOM/Canvas/WebGL stubs + real fetch against the
                // LodDebugWebServer. Runs the real viewer scripts and reports the terrain
                // streaming state after a few seconds of frames.
                import { readFileSync } from 'node:fs';

                const [host, port] = process.argv[2].split(':');
                const base = 'http://' + host + ':' + port + '/';
                const nativeFetch = globalThis.fetch;
                const tiles = [];
                const simlibNativeFetch = (input, init) => {
                  const url = new URL(input, base);
                  if (url.pathname === '/api/terrain/tile') tiles.push(url.searchParams);
                  return nativeFetch(input, init);
                };

                const glCalls = { bufferData: 0, drawElements: 0, drawnIndices: 0, programs: 0 };
                function makeGlContext() {
                  const gl = {
                    isContextLost: () => false,
                    getExtension: () => ({}),
                    createShader: () => ({}),
                    shaderSource: () => {},
                    compileShader: () => {},
                    getShaderParameter: () => true,
                    createProgram: () => ({}),
                    attachShader: () => {},
                    linkProgram: () => {},
                    getProgramParameter: () => true,
                    useProgram: () => {},
                    getAttribLocation: () => 0,
                    getUniformLocation: () => ({}),
                    createBuffer: () => ({}),
                    bindBuffer: () => {},
                    bufferData: (target, data) => { glCalls.bufferData++; },
                    deleteBuffer: () => {},
                    enableVertexAttribArray: () => {},
                    vertexAttribPointer: () => {},
                    viewport: () => {},
                    disable: () => {},
                    enable: () => {},
                    depthFunc: () => {},
                    clearColor: () => {},
                    clear: () => {},
                    uniform2f: () => {},
                    uniform3f: () => {},
                    uniform1f: () => {},
                    uniformMatrix3fv: () => {},
                    polygonOffset: () => {},
                    drawArrays: (mode, first, count) => { glCalls.drawArrays = (glCalls.drawArrays || 0) + 1; glCalls.drawnVertices = (glCalls.drawnVertices || 0) + count; },
                    drawElements: (mode, count) => { glCalls.drawElements++; glCalls.drawnIndices += count; },
                    VERTEX_SHADER: 1, FRAGMENT_SHADER: 2,
                    COMPILE_STATUS: 1, LINK_STATUS: 1,
                    ARRAY_BUFFER: 1, ELEMENT_ARRAY_BUFFER: 2, STATIC_DRAW: 1, DYNAMIC_DRAW: 2,
                    TRIANGLES: 1, LINES: 2, FLOAT: 1, UNSIGNED_BYTE: 1, UNSIGNED_INT: 1, SHORT: 2,
                    DEPTH_TEST: 1, LEQUAL: 1, CULL_FACE: 1, POLYGON_OFFSET_FILL: 1,
                    COLOR_BUFFER_BIT: 1, DEPTH_BUFFER_BIT: 1,
                  };
                  return gl;
                }

                const drawnElements = new Map();
                function makeElement(id) {
                  if (drawnElements.has(id)) return drawnElements.get(id);
                  const listeners = new Map();
                  const el = {
                    id: id,
                    value: id === 'world' ? 'main' : '',
                    textContent: '',
                    innerHTML: '',
                    style: {},
                    checked: false,
                    dataset: {},
                    className: '',
                    clientWidth: 1280,
                    clientHeight: 720,
                    width: 1280,
                    height: 720,
                    appendChild: () => {},
                    addEventListener: (type, fn) => {
                      if (!listeners.has(type)) listeners.set(type, []);
                      listeners.get(type).push(fn);
                    },
                    removeEventListener: () => {},
                    dispatchEvent: (event) => {
                      for (const fn of listeners.get(event.type) || []) fn(event);
                    },
                    getContext: (kind) => {
                      if (kind === '2d') return make2dContext();
                      return makeGlContext();
                    },
                    getBoundingClientRect: () => ({ x: 0, y: 0, width: 1280, height: 720, left: 0, top: 0, right: 1280, bottom: 720 }),
                    focus: () => {},
                    setAttribute: () => {},
                    classList: { add: () => {}, remove: () => {}, toggle: () => {} },
                    querySelectorAll: () => [],
                    querySelector: () => makeElement('qs'),
                    firstChild: null,
                    parentElement: null,
                    children: [],
                    nextSibling: null,
                    previousSibling: null,
                    closest: () => null,
                    contains: () => false,
                    setPointerCapture: () => {},
                    releasePointerCapture: () => {},
                    requestPointerLock: () => {},
                    title: '',
                  };
                  drawnElements.set(id, el);
                  return el;
                }
                function make2dContext() {
                  const noop = () => {};
                  return new Proxy({}, { get: (target, prop) => {
                    if (prop === 'canvas') return makeElement('overlay');
                    if (prop === 'measureText') return () => ({ width: 10 });
                    if (prop === 'createLinearGradient' || prop === 'createRadialGradient') return () => ({ addColorStop: noop });
                    if (prop === 'getImageData') return (x, y, w, h) => ({ data: new Uint8ClampedArray(w * h * 4), width: w, height: h });
                    if (prop === 'createImageData') return (w, h) => ({ data: new Uint8ClampedArray(w * h * 4), width: w, height: h });
                    return typeof prop === 'string' ? noop : undefined;
                  }, set: () => true });
                }

                globalThis.document = {
                  getElementById: (id) => makeElement(id),
                  querySelectorAll: () => [],
                  querySelector: () => null,
                  createElement: (tag) => makeElement('dyn-' + tag + Math.random()),
                  addEventListener: () => {},
                  removeEventListener: () => {},
                  body: makeElement('body'),
                  documentElement: makeElement('html'),
                  hidden: false,
                  activeElement: null,
                };
                globalThis.window = {
                  addEventListener: () => {},
                  removeEventListener: () => {},
                  devicePixelRatio: 1,
                  location: { search: '', href: base },
                  setInterval: () => 0,
                  clearInterval: () => {},
                  setTimeout: (fn) => 0,
                  clearTimeout: () => {},
                  fetch: (input, init) => {
                    const url = typeof input === 'string' ? input : (input && input.url) || '';
                    return simlibNativeFetch(new URL(url, base).toString(), init);
                  },
                };
                globalThis.window.fetch = globalThis.window.fetch.bind(globalThis.window);
                globalThis.addEventListener = () => {};
                globalThis.devicePixelRatio = 1;
                globalThis.location = { search: '', href: base };
                globalThis.performance = globalThis.performance || { now: () => Date.now() };
                globalThis.requestAnimationFrame = (fn) => setTimeout(fn, 16);
                globalThis.requestIdleCallback = (fn) => setTimeout(fn, 0);
                globalThis.fetch = (input, init) => {
                  const url = typeof input === 'string' ? input : input.url;
                  return simlibNativeFetch(new URL(url, base).toString(), init);
                };
                globalThis.AbortController = globalThis.AbortController;
                globalThis.TextDecoder = globalThis.TextDecoder;
                globalThis.console = console;

                // ---- run the real viewer inline scripts ----
                const page = readFileSync('page.html', 'utf8');
                const scripts = [...page.matchAll(/<script>([\\s\\S]*?)<\\/script>/g)].map(m => m[1]);
                console.log('inline scripts:', scripts.length);
                // Browsers share the global lexical environment across <script> tags, so
                // `let lastTerrainVersion` in the inline script is visible to
                // terrain-streaming.js. Node evals do NOT share lexical bindings, so both
                // scripts must run inside ONE eval to reproduce the browser semantics.
                const streaming = readFileSync('terrain-streaming.js', 'utf8')
                  .replace(
                    "window.addEventListener('beforeunload', resetStream);",
                    "window.addEventListener('beforeunload', resetStream);"
                      + "globalThis.__streamDump = function () {"
                      + "  let staleBuffered = 0;"
                      + "  for (const b of stream.farBuckets.values()) {"
                      + "    if (b.tiles.size === 0 && b.vertexBuffer) staleBuffered++;"
                      + "  }"
                      + "  let mixed = 0;"
                      + "  for (const key of stream.resident.keys()) {"
                      + "    const parts = key.split(',');"
                      + "    const b = stream.farBuckets.get(farBucketKey(Number(parts[0]), Number(parts[1])));"
                      + "    if (b && b.tiles.has(key)) mixed++;"
                      + "  }"
                      + "  return { resident: stream.resident.size, pending: stream.pendingUploads.length,"
                      + "    staleBuffered: staleBuffered, mixed: mixed,"
                      + "    buckets: Array.from(stream.farBuckets.values()).map(function (b) {"
                      + "      return { k: b.key, tiles: b.tiles.size, buf: !!b.vertexBuffer, dirty: b.dirty,"
                      + "        cx: b.centerX, cy: b.centerY, cz: b.centerZ, r: b.radius, idx: b.indexCountTotal }; }),"
                      + "    full: stream.manifest && !stream.manifest.partial && stream.descriptors.size === 28,"
                      + "    firstDraw: stream.firstDraw, manifest: !!stream.manifest, queue: stream.queue.length,"
                      + "    inFlight: stream.inFlight.size, active: stream.activeFetches };"
                      + "};");
                const combined = scripts.join('\\n;\\n') + '\\n;\\n' + streaming;
                try {
                  (0, eval)(combined);
                } catch (err) {
                  console.log('VIEWER_SCRIPT_ERROR:', err && (err.stack || err.message));
                }

                // Leave selection to the real /api/worlds response.

                // Drive frames until the stream settles (queue drained, nothing in flight)
                // so the stale/mixed bucket assertions run after refinement has finished.
                const deadline = Date.now() + 30000;
                let dump = null;
                while (Date.now() < deadline) {
                  await new Promise((resolve) => setTimeout(resolve, 500));
                  try {
                    dump = globalThis.__streamDump && globalThis.__streamDump();
                    if (dump && dump.full && dump.queue === 0 && dump.inFlight === 0 && dump.pending === 0
                        && dump.resident >= 4) break;
                  } catch (ignored) {}
                }

                const status = makeElement('status').textContent;
                const firstFine = tiles.findIndex(q => q.get('lod') === '0');
                console.log('STARTUP_OK:', !!dump && !!dump.full && Number.isFinite(dump.firstDraw)
                  && makeElement('world').value === 'minecraft_overworld'
                  && firstFine > 0 && firstFine < 28 && tiles[0].get('x') === '0' && tiles[0].get('z') === '0');
                console.log('STATUS:', status);
                console.log('GL_CALLS:', JSON.stringify(glCalls));
                console.log('MANIFEST_OK tiles>0:', /terrain=[1-9]/.test(status) || /terrain=0\\/(?!0)/.test(status));
                console.log('DRAWS>0:', glCalls.drawElements > 0 && glCalls.drawnIndices > 0);
                console.log('ENTITY_DRAWS>0:', (glCalls.drawArrays || 0) > 0 && (glCalls.drawnVertices || 0) > 0);
                try {
                  console.log('STREAM_DUMP:', JSON.stringify(dump, null, 1));
                  console.log('STALE_BUFFERED_BUCKETS=0:', dump != null && dump.staleBuffered === 0);
                  console.log('MIXED_TILES=0:', dump != null && dump.mixed === 0);
                } catch (dumpErr) { console.log('DUMP_ERR:', dumpErr && dumpErr.message); }
                process.exit(0);
                """;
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
                        .timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("GET " + url + " -> " + response.statusCode());
        }
        return response.body();
    }

    /** Write endpoints are routed as GET but require the X-Simlib-Write header. */
    private static String getWrite(HttpClient client, String url) throws Exception {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(5))
                        .header("X-Simlib-Write", "1")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("GET(write) " + url + " -> " + response.statusCode());
        }
        return response.body();
    }
}
