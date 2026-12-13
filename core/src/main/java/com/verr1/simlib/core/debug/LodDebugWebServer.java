package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.SimlibThreadBudget;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.body.PhysicalEntitySurfacePatchInput;
import com.verr1.simlib.core.infrared.InfraredSeeker;
import com.verr1.simlib.core.infrared.InfraredThermalModel;
import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrRadianceMatrixMetrics;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.infrared.SeekerBudget;
import com.verr1.simlib.core.infrared.SeekerContact;
import com.verr1.simlib.core.infrared.SeekerMode;
import com.verr1.simlib.core.infrared.SeekerQuery;
import com.verr1.simlib.core.infrared.SeekerSearchResult;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.OcclusionMath;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.propagation.OcclusionRayResult;
import com.verr1.simlib.core.propagation.PropagationFilter;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;
import com.verr1.simlib.core.radar.RadarDetection;
import com.verr1.simlib.core.radar.RadarDetectionKind;
import com.verr1.simlib.core.radar.RadarDisplayProjection;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.radar.RadarJammerSource;
import com.verr1.simlib.core.radar.RadarLaunchRequest;
import com.verr1.simlib.core.radar.RadarLaunchResult;
import com.verr1.simlib.core.radar.RadarRwrAlert;
import com.verr1.simlib.core.radar.RadarRwrReceiver;
import com.verr1.simlib.core.radar.RadarRwrReceiverMarker;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarTargetMemory;
import com.verr1.simlib.core.radar.RadarWeaponGuidanceUpdate;
import com.verr1.simlib.core.radar.RadarWeaponState;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.RadarWorldTrack;
import com.verr1.simlib.core.radar.RadarTargetState;
import com.verr1.simlib.core.radar.RadarOperatingMode;
import com.verr1.simlib.core.radar.RadarPulseMode;
import com.verr1.simlib.core.radar.RadarPowerModel;
import com.verr1.simlib.core.radar.RadarPpiField;
import com.verr1.simlib.core.radar.RadarSignalRasterizer;
import com.verr1.simlib.core.radar.RadarTrack;
import com.verr1.simlib.core.radar.RadarTrackHandoff;
import com.verr1.simlib.core.radar.RadarTrackManager;
import com.verr1.simlib.core.radar.ActiveRadarSeekerRequest;
import com.verr1.simlib.core.radar.ActiveRadarSeekerResult;
import com.verr1.simlib.core.radar.FireControlRadarRequest;
import com.verr1.simlib.core.radar.FireControlRadarResult;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.GameplayRadarRole;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarReferenceFrame;
import com.verr1.simlib.core.radar.RadarScanPattern;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarTargetAttributes;
import com.verr1.simlib.core.radar.RadarTargetSpan;
import com.verr1.simlib.core.radar.RadarTargetSpanRetention;
import com.verr1.simlib.core.radar.RadarTargetType;
import com.verr1.simlib.core.radar.TargetFaction;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.sensor.SensorFrameTiming;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.sensor.SensorMeasurementQuality;
import com.verr1.simlib.core.sensor.SignalType;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SurfaceFacePatchBuilder;
import com.verr1.simlib.core.surface.SurfacePatchAudit;
import com.verr1.simlib.core.surface.SurfaceTextureMapper;
import com.verr1.simlib.core.world.GlowingCollisionBox;
import com.verr1.simlib.core.world.LodBlock;
import com.verr1.simlib.core.world.LodBlockPos;
import com.verr1.simlib.core.world.LodPlayerMarker;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.LodTerrainSnapshot;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.world.MeshCacheManager;
import com.verr1.simlib.core.world.RenderedLodWorldSnapshot;
import com.verr1.simlib.core.world.SlmbEncoder;
import com.verr1.simlib.core.world.TerrainTileService;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class LodDebugWebServer implements AutoCloseable {
    private static final int DEFAULT_PORT = 19091;
    private static final int PORT_SCAN_COUNT = 20;
    private static final int DEFAULT_RESOLUTION = 8;
    private static final int MAX_RESOLUTION = 32;
    private static final int DEFAULT_MAX_ENTITIES = 128;
    private static final int MAX_TERRAIN_CELLS = 262144;
    private static final int DEFAULT_MAX_TERRAIN_CELLS = 0;
    private static final int DEFAULT_TERRAIN_INDEX_CHUNKS = 2048;
    private static final int MAX_TERRAIN_INDEX_CHUNKS = 65536;
    private static final int DEFAULT_TERRAIN_CHUNK_BATCH = 64;
    private static final int MAX_TERRAIN_CHUNK_BATCH = 128;
    private static final int REQUEST_QUEUE_SIZE = 256;
    private static final int SOCKET_BACKLOG = 128;
    private static final int RECENT_IR_FRAME_LIMIT = 2048;
    private static final int RECENT_RADAR_FRAME_LIMIT = 512;
    private static final int RECENT_VIEWER_FRAME_LIMIT = 4096;
    private static final int RECENT_WEB_EVENT_LIMIT = 2048;
    private static final int MAX_TEXT_REQUEST_BODY_CHARS = 1_048_576;
    private static final int MAX_WEB_EVENT_BODY_CHARS = 8_388_608;
    private static final SensorMaterialRegistry WEB_SENSOR_MATERIALS = new SensorMaterialRegistry();

    private final LodWorldServer lodServer;
    private final MeshCacheManager meshCache = new MeshCacheManager(4096);
    private final TerrainTileService terrainTiles;
    private final int preferredPort;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong recentIrFrameSequence = new AtomicLong();
    private final AtomicLong recentRadarFrameSequence = new AtomicLong();
    private final AtomicLong recentViewerFrameSequence = new AtomicLong();
    private final AtomicLong recentWebEventSequence = new AtomicLong();
    private final Object recentIrFrameLock = new Object();
    private final Object recentRadarFrameLock = new Object();
    private final Object recentViewerFrameLock = new Object();
    private final Object recentWebEventLock = new Object();
    private final ArrayDeque<String> recentIrFrameEvents = new ArrayDeque<>();
    private final ArrayDeque<String> recentRadarFrameEvents = new ArrayDeque<>();
    private final ArrayDeque<String> recentViewerFrameEvents = new ArrayDeque<>();
    private final ArrayDeque<String> recentWebEvents = new ArrayDeque<>();
    // Pool size comes from the whole-mod thread budget and follows it at runtime.
    private final ThreadPoolExecutor requestExecutor;

    private volatile ServerSocket serverSocket;
    private volatile ServerSocket serverSocketV6;
    private volatile Thread acceptThread;
    private volatile Thread acceptThreadV6;
    private volatile int boundPort = -1;
    private volatile boolean rayDebugMode;

    private LodDebugWebServer(LodWorldServer lodServer, int preferredPort, boolean rayDebugMode) {
        this.lodServer = Objects.requireNonNull(lodServer, "lodServer");
        this.terrainTiles = new TerrainTileService(lodServer);
        this.preferredPort = preferredPort;
        this.rayDebugMode = rayDebugMode;
        int webThreads = Math.max(1, SimlibThreadBudget.webRequestThreads());
        this.requestExecutor = new ThreadPoolExecutor(
                webThreads,
                webThreads,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(REQUEST_QUEUE_SIZE),
                runnable -> {
                    Thread thread = new Thread(runnable, "simlib-lod-web-request");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
        this.requestExecutor.allowCoreThreadTimeOut(true);
        SimlibThreadBudget.addChangeListener(this::applyThreadBudget);
    }

    private void applyThreadBudget() {
        int threads = Math.max(1, SimlibThreadBudget.webRequestThreads());
        if (threads >= requestExecutor.getMaximumPoolSize()) {
            requestExecutor.setMaximumPoolSize(threads);
            requestExecutor.setCorePoolSize(threads);
        } else {
            requestExecutor.setCorePoolSize(threads);
            requestExecutor.setMaximumPoolSize(threads);
        }
    }

    public static LodDebugWebServer createDefault(LodWorldServer lodServer) {
        return new LodDebugWebServer(lodServer, DEFAULT_PORT, false);
    }

    public static LodDebugWebServer create(LodWorldServer lodServer, int preferredPort, boolean rayDebugMode) {
        if (preferredPort < 1 || preferredPort > 65535) {
            throw new IllegalArgumentException("preferredPort must be in [1, 65535]");
        }
        return new LodDebugWebServer(lodServer, preferredPort, rayDebugMode);
    }

    public static LodDebugWebServer createWithRayDebug(LodWorldServer lodServer) {
        return new LodDebugWebServer(lodServer, DEFAULT_PORT, true);
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            serverSocket = bindSocket();
            Thread nextAcceptThread = new Thread(() -> acceptLoop(serverSocket), "simlib-lod-debug-web");
            nextAcceptThread.setDaemon(true);
            acceptThread = nextAcceptThread;
            nextAcceptThread.start();
            // Browsers resolve "localhost" to ::1 first on Windows and wait ~200 ms for
            // the IPv6 attempt to fail before falling back to 127.0.0.1 — every fetch
            // paid that stall. Bind the IPv6 loopback too so localhost is fast either way.
            serverSocketV6 = bindSocketV6(boundPort);
            if (serverSocketV6 != null) {
                Thread v6Thread = new Thread(() -> acceptLoop(serverSocketV6), "simlib-lod-debug-web-v6");
                v6Thread.setDaemon(true);
                acceptThreadV6 = v6Thread;
                v6Thread.start();
            }
            SimlibThreadBudget.webServerActive(true);
        } catch (IOException error) {
            running.set(false);
            boundPort = -1;
        }
    }

    public void stop() {
        meshCache.clear();
        terrainTiles.clear();
        if (!running.compareAndSet(true, false)) {
            return;
        }
        ServerSocket socket = serverSocket;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        ServerSocket socketV6 = serverSocketV6;
        if (socketV6 != null) {
            try {
                socketV6.close();
            } catch (IOException ignored) {
            }
        }
        boundPort = -1;
        SimlibThreadBudget.webServerActive(false);
    }

    public boolean isRunning() {
        return running.get();
    }

    public int boundPort() {
        return boundPort;
    }

    public String url() {
        return boundPort > 0 ? "http://127.0.0.1:" + boundPort + "/" : "not-running";
    }

    public String formatDebugLine() {
        return "simlib lod viewer: running=%s url=%s".formatted(running.get(), url());
    }

    public String drainRecentIrFrameEventsJson() {
        synchronized (recentIrFrameLock) {
            return drainJsonArray(recentIrFrameEvents);
        }
    }

    public String drainRecentRadarFrameEventsJson() {
        synchronized (recentRadarFrameLock) {
            return drainJsonArray(recentRadarFrameEvents);
        }
    }

    public String drainRecentViewerFrameEventsJson() {
        synchronized (recentViewerFrameLock) {
            return drainJsonArray(recentViewerFrameEvents);
        }
    }

    public String drainRecentWebEventsJson() {
        synchronized (recentWebEventLock) {
            return drainJsonArray(recentWebEvents);
        }
    }

    public String recordingWorldJson(String worldId, int resolution, int maxEntities) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("world", worldId);
        query.put("resolution", Integer.toString(resolution));
        query.put("maxEntities", Integer.toString(maxEntities));
        query.put("maxTerrainCells", "0");
        return worldJson(query);
    }

    public String recordingStatsJson() {
        return statsJson();
    }

    private ServerSocket bindSocket() throws IOException {
        IOException lastError = null;
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        for (int offset = 0; offset < PORT_SCAN_COUNT; offset++) {
            int port = preferredPort + offset;
            try {
                ServerSocket socket = new ServerSocket(port, SOCKET_BACKLOG, loopback);
                boundPort = port;
                return socket;
            } catch (IOException error) {
                lastError = error;
            }
        }
        throw lastError != null ? lastError : new IOException("No port available");
    }

    /** Binds the IPv6 loopback on the same port; returns null when IPv6 is unavailable. */
    private ServerSocket bindSocketV6(int port) {
        try {
            InetAddress loopbackV6 = InetAddress.getByName("::1");
            return new ServerSocket(port, SOCKET_BACKLOG, loopbackV6);
        } catch (IOException error) {
            return null;
        }
    }

    private void acceptLoop(ServerSocket socket) {
        while (running.get()) {
            try {
                Socket client = socket.accept();
                requestExecutor.execute(() -> handleClient(client));
            } catch (IOException error) {
                if (running.get()) {
                    stop();
                }
            }
        }
    }

    private void handleClient(Socket client) {
        try (Socket socket = client) {
            // Nagle + the client's delayed ACK (200 ms on Windows) stalls every response
            // when headers and body are written as two segments: the body waits for the
            // header's ACK. Disabling Nagle makes localhost round-trips ~1 ms instead of
            // ~200 ms, which is what the 40 Hz version-poll loop actually needs.
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(5000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isBlank()) {
                return;
            }
            int contentLength = 0;
            Map<String, String> headers = new HashMap<>();
            while (true) {
                String header = reader.readLine();
                if (header == null || header.isBlank()) {
                    break;
                }
                int colon = header.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            header.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            header.substring(colon + 1).trim()
                    );
                }
                if (header.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                    try {
                        contentLength = Integer.parseInt(header.substring("content-length:".length()).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            String body = "";
            if (contentLength > 0 && contentLength <= MAX_TEXT_REQUEST_BODY_CHARS) {
                char[] bodyChars = new char[contentLength];
                int offset = 0;
                while (offset < contentLength) {
                    int read = reader.read(bodyChars, offset, contentLength - offset);
                    if (read < 0) {
                        break;
                    }
                    offset += read;
                }
                if (offset > 0) {
                    body = new String(bodyChars, 0, offset);
                }
            }

            Request request = Request.parse(requestLine, headers, body);
            Response response;
            try {
                response = route(request);
            } catch (RuntimeException error) {
                error.printStackTrace(System.err);
                response = Response.json(500, "Internal Server Error",
                        "{\"error\":\"" + json(error.getClass().getSimpleName()) + "\","
                                + "\"message\":\"" + json(error.getMessage() == null ? "" : error.getMessage()) + "\"}");
            }
            recordWebEvent(request, contentLength, response);
            writeResponse(socket.getOutputStream(), request, response);
        } catch (IOException error) {
            if (running.get()) {
                error.printStackTrace(System.err);
            }
        }
    }

    /** Custom header required on state-changing endpoints; see {@link #isWriteEndpoint}. */
    private static final String WRITE_HEADER = "x-simlib-write";
    private static final String WRITE_HEADER_VALUE = "1";

    private Response route(Request request) {
        if (!isLoopbackBrowserRequest(request)) {
            return Response.json(403, "Forbidden", "{\"error\":\"cross-origin request rejected\"}");
        }
        if (isWriteEndpoint(request) && !WRITE_HEADER_VALUE.equals(request.headers().get(WRITE_HEADER))) {
            return Response.json(403, "Forbidden",
                    "{\"error\":\"write endpoints require the " + WRITE_HEADER + " header\"}");
        }
        if ("GET".equals(request.method())) {
            return switch (request.path()) {
                case "/", "/index.html" -> Response.html(200, "OK", rayDebugMode ? viewerHtmlWithRayDebug() : viewerHtml());
                case "/api/stats" -> Response.json(200, "OK", statsJson());
                case "/api/world" -> Response.json(200, "OK", worldJson(request.query()));
                case "/api/worlds" -> Response.json(200, "OK", worldsJson());
                case "/api/world/version" -> Response.json(200, "OK", worldVersionJson(request.query()));
                case "/api/world/dynamic" -> Response.json(200, "OK", worldDynamicJson(request.query()));
                case "/api/debug/recent/ir-frames" -> Response.json(200, "OK", drainRecentIrFrameEventsJson());
                case "/api/debug/recent/radar-frames" -> Response.json(200, "OK", drainRecentRadarFrameEventsJson());
                case "/api/debug/recent/viewer-frames" -> Response.json(200, "OK", drainRecentViewerFrameEventsJson());
                case "/api/debug/recent/web-events" -> Response.json(200, "OK", drainRecentWebEventsJson());
                case "/api/sensor/frame" -> Response.json(200, "OK", sensorFrameJson(request.query()));
                case "/api/radar/frame" -> Response.json(200, "OK", radarFrameJson(request.query()));
                case "/api/radar/fire-control" -> Response.json(200, "OK", radarFireControlJson(request.query()));
                case "/api/radar/seeker" -> Response.json(200, "OK", radarSeekerJson(request.query()));
                case "/api/seeker/search" -> Response.json(200, "OK", seekerSearchJson(request.query()));
                case "/api/terrain/index" -> Response.json(200, "OK", terrainIndexJson(request.query()));
                case "/api/terrain/chunks" -> Response.json(200, "OK", terrainChunksJson(request.query()));
                case "/api/snapshot/terrain" -> Response.json(200, "OK", snapshotTerrainJson(request.query()));
                case "/api/terrain/chunks.bin" -> Response.binary(200, "OK", "application/octet-stream", terrainChunksBinary(request.query(), false));
                case "/api/terrain/shell.bin" -> Response.binary(200, "OK", "application/octet-stream", terrainChunksBinary(request.query(), true));
                case "/api/terrain/visual.bin" -> Response.binary(200, "OK", "application/octet-stream", terrainVisualBinary(request.query()));
                case "/api/terrain/mesh" -> Response.binary(200, "OK", "application/octet-stream", terrainMeshBinary(request.query()));
                case "/api/terrain/diagnostics" -> Response.json(200,"OK",terrainTiles.diagnostics(stringQuery(request.query(), "world", "main")));
                case "/api/terrain/manifest" -> Response.json(200, "OK", terrainManifestJson(request.query()));
                case "/api/terrain/tile" -> Response.binary(200, "OK", "application/octet-stream", terrainTileBinary(request.query()));
                case "/api/terrain/compact" -> Response.json(200, "OK", terrainCompactJson(request.query()));
                case "/viewer/terrain-streaming.js" -> viewerJavascript();
                case "/api/put/block" -> Response.json(200, "OK", putBlock(request.query()));
                case "/api/put/box" -> Response.json(200, "OK", putBox(request.query()));
                case "/api/put/physical-box" -> Response.json(200, "OK", putPhysicalBox(request.query()));
                case "/api/put/vs-block-ship" -> Response.json(200, "OK", putVsBlockShip(request.query()));
                case "/api/put/radar-target-attributes" -> Response.json(200, "OK", putRadarTargetAttributes(request.query()));
                case "/api/put/radar-jammer" -> Response.json(200, "OK", putRadarJammer(request.query()));
                case "/api/remove/radar-jammer" -> Response.json(200, "OK", removeRadarJammer(request.query()));
                case "/api/radar/world-tracks" -> Response.json(200, "OK", radarWorldTracksJson(request.query()));
                case "/api/radar/rwr" -> Response.json(200, "OK", radarRwrJson(request.query()));
                case "/api/put/rwr-receiver" -> Response.json(200, "OK", putRwrReceiver(request.query()));
                case "/api/remove/rwr-receiver" -> Response.json(200, "OK", removeRwrReceiver(request.query()));
                case "/api/radar/rwr-receivers" -> Response.json(200, "OK", rwrReceiversJson(request.query()));
                case "/api/radar/rwr-alerts" -> Response.json(200, "OK", rwrAlertsJson(request.query()));
                case "/api/radar/weapons" -> Response.json(200, "OK", radarWeaponsJson(request.query()));
                case "/api/radar/datalink" -> Response.json(200, "OK", radarDataLinkJson(request.query()));
                case "/api/radar/weapon/launch" -> Response.json(200, "OK", radarWeaponLaunchJson(request.query()));
                case "/api/radar/weapon/guide" -> Response.json(200, "OK", radarWeaponGuideJson(request.query()));
                case "/api/radar/weapon/finish" -> Response.json(200, "OK", radarWeaponFinishJson(request.query()));
                case "/api/guidance/runs" -> Response.json(200, "OK", guidanceRunsJson(request.query()));
                case "/api/guidance/run" -> Response.json(200, "OK", guidanceRunJson(request.query()));
                case "/api/guidance/live/launch" -> Response.json(200, "OK", guidanceLiveLaunch(request.query()));
                case "/api/guidance/live/launch-camera" -> Response.json(200, "OK", guidanceLiveLaunchCamera(request.query()));
                case "/api/guidance/live/carrier" -> Response.json(200, "OK", guidanceLiveCarrier(request.query()));
                case "/api/guidance/live/fire-control" -> Response.json(200, "OK", guidanceLiveFireControl(request.query()));
                case "/api/guidance/live/flights" -> Response.json(200, "OK", guidanceLiveFlights());
                case "/api/guidance/live/vessels" -> Response.json(200, "OK", guidanceLiveVessels());
                case "/api/guidance/live/trails" -> Response.json(200, "OK", guidanceLiveTrails());
                case "/api/guidance/entity-trails" -> Response.json(200, "OK", guidedEntityTrailsJson(request.query()));
                case "/api/guidance/mode" -> Response.json(200, "OK", guidanceModeJson(request.query()));
                case "/api/put/physical-pose" -> Response.json(200, "OK", putPhysicalPose(request.query()));
                case "/api/put/player" -> Response.json(200, "OK", putPlayer(request.query()));
                case "/api/clear" -> Response.json(200, "OK", clearWorld(request.query()));
                case "/api/clear/world" -> Response.json(200, "OK", clearWholeWorld(request.query()));
                case "/api/debug/rays" -> rayDebugMode ? handleRayDebug(request.query()) : Response.json(404, "Not Found", "{\"error\":\"ray debug not enabled\"}");
                default -> Response.text(404, "Not Found", "Unknown endpoint.");
            };
        }
        if ("POST".equals(request.method())) {
            return switch (request.path()) {
                case "/api/ir/radiance-metrics" -> radianceMetricsJson(request.body());
                case "/api/debug/viewer-frame" -> viewerFrameDebugJson(request.body());
                case "/api/debug/rays/batch" -> rayDebugMode ? handleRayDebugBatch(request.body()) : Response.json(404, "Not Found", "{\"error\":\"ray debug not enabled\"}");
                default -> Response.text(404, "Not Found", "Unknown endpoint.");
            };
        }
        return Response.text(405, "Method Not Allowed", "Only GET and POST are supported.");
    }

    /**
     * The server binds loopback only, but a malicious local web page can still make the
     * victim's browser send simple cross-origin requests to 127.0.0.1. Browsers tag those
     * with the attacking page's Origin (or at least a Referer), so any request whose
     * Origin/Referer is present and not loopback is rejected. Header-less clients (curl,
     * tests, same-origin navigation) are unaffected.
     */
    private static boolean isLoopbackBrowserRequest(Request request) {
        String origin = request.headers().get("origin");
        if (origin != null && !isLoopbackUrl(origin)) {
            return false;
        }
        String referer = request.headers().get("referer");
        return referer == null || isLoopbackUrl(referer);
    }

    private static boolean isLoopbackUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        String authority = lower.substring(lower.indexOf("://") + 3);
        int slash = authority.indexOf('/');
        if (slash >= 0) {
            authority = authority.substring(0, slash);
        }
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        String host;
        if (authority.startsWith("[")) {
            int end = authority.indexOf(']');
            host = end < 0 ? authority : authority.substring(1, end);
        } else {
            int colon = authority.indexOf(':');
            host = colon < 0 ? authority : authority.substring(0, colon);
        }
        return host.equals("localhost") || host.endsWith(".localhost")
                || host.equals("::1") || host.startsWith("127.");
    }

    /**
     * State-changing endpoints additionally require the {@code X-Simlib-Write} header.
     * Simple cross-origin requests (img/script/form tags) cannot carry custom headers,
     * and a cross-origin fetch with one triggers a CORS preflight this server never
     * answers, so forged writes are blocked even when the attacker suppresses Referer.
     */
    private static boolean isWriteEndpoint(Request request) {
        if ("POST".equals(request.method())) {
            return true;
        }
        String path = request.path();
        return path.startsWith("/api/put/")
                || path.startsWith("/api/remove/")
                || path.equals("/api/clear")
                || path.equals("/api/clear/world")
                || path.equals("/api/terrain/compact")
                || path.equals("/api/guidance/mode")
                || path.startsWith("/api/radar/weapon/")
                || path.equals("/api/guidance/live/launch")
                || path.equals("/api/guidance/live/launch-camera")
                || path.equals("/api/guidance/live/carrier")
                || path.equals("/api/guidance/live/fire-control");
    }

    private String statsJson() {
        LodWorldServer.Stats stats = lodServer.stats();
        LodWorldEngine.Stats engine = stats.engineStats();
        return "{"
                + "\"viewerUrl\":\"" + json(url()) + "\","
                + "\"running\":" + stats.running() + ","
                + "\"workerAlive\":" + stats.workerAlive() + ","
                + "\"queuedUpdates\":" + stats.queuedUpdates() + ","
                + "\"priorityQueuedUpdates\":" + stats.priorityQueuedUpdates() + ","
                + "\"acceptedUpdates\":" + stats.acceptedUpdates() + ","
                + "\"processedUpdates\":" + stats.processedUpdates() + ","
                + "\"droppedUpdates\":" + stats.droppedUpdates() + ","
                + "\"failedUpdates\":" + stats.failedUpdates() + ","
                + "\"ticks\":" + stats.ticks() + ","
                + "\"worlds\":" + engine.worlds() + ","
                + "\"lodBlocks\":" + engine.lodBlocks() + ","
                + "\"terrainChunks\":" + engine.terrainChunks() + ","
                + "\"terrainCells\":" + engine.terrainCells() + ","
                + "\"glowingBoxes\":" + engine.glowingBoxes() + ","
                + "\"physicalEntities\":" + engine.physicalEntities() + ","
                + "\"volumetricThermalSources\":" + engine.volumetricThermalSources() + ","
                + "\"players\":" + engine.playerMarkers() + ","
                + "\"version\":" + engine.version()
                + "}";
    }

    private String worldJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        int resolution = intQuery(query, "resolution", DEFAULT_RESOLUTION, 1, MAX_RESOLUTION);
        int maxEntities = intQuery(query, "maxEntities", DEFAULT_MAX_ENTITIES, 1, 4096);
        int maxTerrainCells = intQuery(query, "maxTerrainCells", DEFAULT_MAX_TERRAIN_CELLS, 0, MAX_TERRAIN_CELLS);
        // Default snapshots carry local raw faces only (the viewer applies the entity pose
        // client-side); world-space faces are opt-in — they triple the payload (~7 MB for
        // the guidance vessels) and the per-version refetch storm made the viewer refresh
        // at ~2 Hz.
        boolean worldFaces = "world".equalsIgnoreCase(query.getOrDefault("faces", ""));
        double terrainX = doubleQuery(query, "terrainX", Double.NaN, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainZ = doubleQuery(query, "terrainZ", Double.NaN, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainRadius = doubleQuery(query, "terrainRadius", 160.0, 0.0, Double.MAX_VALUE);
        double viewerX = doubleQuery(query, "viewerX", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double viewerZ = doubleQuery(query, "viewerZ", -36.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainTopY = lodServer.terrainTopY(worldId, viewerX, viewerZ, 32.0);
        boolean includeTerrain = maxTerrainCells > 0;
        RenderedLodWorldSnapshot snapshot = lodServer.renderSnapshot(worldId, resolution, false);
        LodTerrainSnapshot.Page terrainPage = includeTerrain
                ? lodServer.terrainCellsPage(worldId, terrainX, terrainZ, terrainRadius, maxTerrainCells)
                : new LodTerrainSnapshot.Page(List.of(), false);
        StringBuilder builder = new StringBuilder(4096);
        StringBuilder terrainBuilder = new StringBuilder(2048);
        List<PhysicalCubeEntity> entities = snapshot.entities();
        List<LodTerrainCell> terrainCells = terrainPage.cells();
        List<LodPlayerMarker> players = snapshot.players();
        int count = Math.min(maxEntities, entities.size());
        int terrainCount = 0;
        boolean terrainTruncated = terrainPage.truncated();
        for (LodTerrainCell terrainCell : terrainCells) {
            if (terrainCount > 0) {
                terrainBuilder.append(',');
            }
            appendTerrainCell(terrainBuilder, terrainCell);
            terrainCount++;
        }
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(snapshot.worldId())).append("\",");
        builder.append("\"suggestedCameraY\":");
        if (Double.isFinite(terrainTopY)) {
            builder.append(jsonNumber(terrainTopY + 24.0));
        } else {
            builder.append("null");
        }
        builder.append(',');
        builder.append("\"version\":").append(snapshot.version()).append(',');
        builder.append("\"terrainVersion\":").append(terrainTiles.contentVersion(worldId)).append(',');
        builder.append("\"entityStaticVersion\":")
                .append(lodServer.entityStaticVersion(worldId)).append(',');
        builder.append("\"resolution\":").append(resolution).append(',');
        builder.append("\"lodBlockCount\":").append(snapshot.lodBlockCount()).append(',');
        builder.append("\"terrainCellCount\":").append(snapshot.terrainCellCount()).append(',');
        builder.append("\"terrainReturnedCount\":").append(terrainCount).append(',');
        builder.append("\"glowingBoxCount\":").append(snapshot.glowingBoxCount()).append(',');
        builder.append("\"physicalEntityCount\":").append(snapshot.physicalEntityCount()).append(',');
        builder.append("\"volumetricThermalSourceCount\":")
                .append(snapshot.volumetricThermalSourceCount()).append(',');
        builder.append("\"playerCount\":").append(snapshot.playerCount()).append(',');
        builder.append("\"truncated\":").append(count < entities.size()).append(',');
        builder.append("\"terrainTruncated\":").append(terrainTruncated).append(',');
        builder.append("\"terrainCells\":[").append(terrainBuilder).append("],\"entities\":[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendEntity(builder, entities.get(i), worldFaces);
        }
        builder.append("],\"players\":[");
        for (int i = 0; i < players.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendPlayer(builder, players.get(i));
        }
        builder.append("]}");
        return builder.toString();
    }

    private String worldVersionJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        long sinceVersion = longQuery(query, "since", 0L, 0L, Long.MAX_VALUE);
        long timeoutMillis = longQuery(query, "timeoutMs", 25000L, 0L, 60000L);
        long version = lodServer.awaitWorldVersion(worldId, sinceVersion, timeoutMillis);
        long terrainVersion = terrainTiles.contentVersion(worldId);
        return "{"
                + "\"worldId\":\"" + json(worldId) + "\","
                + "\"version\":" + version + ","
                + "\"terrainVersion\":" + terrainVersion + ","
                + "\"entityStaticVersion\":" + lodServer.entityStaticVersion(worldId) + ","
                + "\"changed\":" + (version > sinceVersion)
                + "}";
    }

    /**
     * Lightweight pose-only snapshot: entity id + pose + bounds, no faces/textures.
     * The viewer caches the heavy static entity data from a full {@code /api/world}
     * snapshot and merges these poses onto it every version tick, so steady-state
     * updates are a few KB instead of re-parsing ~1.7 MB of static face data.
     */
    private String worldDynamicJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        RenderedLodWorldSnapshot snapshot = lodServer.renderSnapshot(worldId, 1, false);
        StringBuilder builder = new StringBuilder(2048);
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(snapshot.worldId())).append("\",");
        builder.append("\"version\":").append(snapshot.version()).append(',');
        builder.append("\"terrainVersion\":").append(terrainTiles.contentVersion(worldId)).append(',');
        builder.append("\"entityStaticVersion\":")
                .append(lodServer.entityStaticVersion(worldId)).append(',');
        builder.append("\"entities\":[");
        List<PhysicalCubeEntity> entities = snapshot.entities();
        for (int i = 0; i < entities.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            PhysicalCubeEntity entity = entities.get(i);
            Vec3d position = entity.transform().position();
            Vec3d velocity = entity.transform().linearVelocity();
            Vec3d angularVelocity = entity.transform().angularVelocity();
            Matrix3d rotation = entity.transform().rotationMatrix();
            builder.append('{');
            builder.append("\"id\":\"").append(json(entity.entityId())).append("\",");
            builder.append("\"position\":[").append(position.x()).append(',')
                    .append(position.y()).append(',').append(position.z()).append("],");
            builder.append("\"velocity\":[").append(velocity.x()).append(',')
                    .append(velocity.y()).append(',').append(velocity.z()).append("],");
            builder.append("\"angularVelocity\":[").append(angularVelocity.x()).append(',')
                    .append(angularVelocity.y()).append(',').append(angularVelocity.z()).append("],");
            builder.append("\"rotationMatrix\":[")
                    .append(rotation.m00()).append(',').append(rotation.m01()).append(',')
                    .append(rotation.m02()).append(',')
                    .append(rotation.m10()).append(',').append(rotation.m11()).append(',')
                    .append(rotation.m12()).append(',')
                    .append(rotation.m20()).append(',').append(rotation.m21()).append(',')
                    .append(rotation.m22()).append("],");
            appendBounds(builder, entity.bounds());
            builder.append('}');
        }
        builder.append("],\"players\":[");
        List<LodPlayerMarker> players = snapshot.players();
        for (int i = 0; i < players.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendPlayer(builder, players.get(i));
        }
        builder.append("]}");
        return builder.toString();
    }

    private void recordIrFrameEvent(
            long epochMillis,
            Map<String, String> rawQuery,
            IrSeekerFrameQuery query,
            String responseJson
    ) {
        StringBuilder builder = new StringBuilder(1024 + responseJson.length());
        builder.append('{');
        builder.append("\"sequence\":").append(recentIrFrameSequence.incrementAndGet()).append(',');
        builder.append("\"epochMillis\":").append(epochMillis).append(',');
        builder.append("\"kind\":\"irFrame\",");
        builder.append("\"rawQuery\":{");
        int rawIndex = 0;
        for (Map.Entry<String, String> entry : rawQuery.entrySet()) {
            if (rawIndex++ > 0) {
                builder.append(',');
            }
            builder.append('"').append(json(entry.getKey())).append("\":\"").append(json(entry.getValue())).append('"');
        }
        builder.append("},\"query\":{");
        builder.append("\"seekerId\":\"").append(json(query.seekerId())).append("\",");
        builder.append("\"origin\":");
        appendVectorJson(builder, query.origin());
        builder.append(",\"forward\":");
        appendVectorJson(builder, query.forward());
        builder.append(",\"up\":");
        appendVectorJson(builder, query.up());
        builder.append(",\"halfAngleRadians\":").append(jsonNumber(query.halfAngleRadians()));
        builder.append(",\"fovDegrees\":").append(jsonNumber(Math.toDegrees(query.halfAngleRadians() * 2.0)));
        builder.append(",\"maxRange\":").append(jsonNumber(query.maxRange()));
        builder.append(",\"width\":").append(query.width());
        builder.append(",\"height\":").append(query.height());
        builder.append(",\"maxTargets\":").append(query.maxTargets());
        builder.append(",\"maxSamplesPerTarget\":").append(query.maxSamplesPerTarget());
        builder.append(",\"maxOcclusionRays\":").append(query.maxOcclusionRays());
        builder.append(",\"sourceEntityId\":");
        if (query.sourceEntityId() == null) {
            builder.append("null");
        } else {
            builder.append('"').append(json(query.sourceEntityId())).append('"');
        }
        builder.append(",\"opaqueThreshold\":").append(jsonNumber(query.opaqueThreshold()));
        builder.append("},\"response\":").append(responseJson).append('}');
        synchronized (recentIrFrameLock) {
            recentIrFrameEvents.addLast(builder.toString());
            while (recentIrFrameEvents.size() > RECENT_IR_FRAME_LIMIT) {
                recentIrFrameEvents.removeFirst();
            }
        }
    }

    private void recordRadarFrameEvent(
            long epochMillis,
            Map<String, String> rawQuery,
            String responseJson
    ) {
        StringBuilder builder = new StringBuilder(256 + responseJson.length());
        builder.append('{');
        builder.append("\"sequence\":").append(recentRadarFrameSequence.incrementAndGet()).append(',');
        builder.append("\"epochMillis\":").append(epochMillis).append(',');
        builder.append("\"kind\":\"radarFrame\",");
        builder.append("\"rawQuery\":{");
        int rawIndex = 0;
        for (Map.Entry<String, String> entry : rawQuery.entrySet()) {
            if (rawIndex++ > 0) {
                builder.append(',');
            }
            builder.append('"').append(json(entry.getKey())).append("\":\"").append(json(entry.getValue())).append('"');
        }
        builder.append("},\"response\":").append(responseJson).append('}');
        synchronized (recentRadarFrameLock) {
            recentRadarFrameEvents.addLast(builder.toString());
            while (recentRadarFrameEvents.size() > RECENT_RADAR_FRAME_LIMIT) {
                recentRadarFrameEvents.removeFirst();
            }
        }
    }

    private String irFrameJson(
            String worldId,
            IrSeekerFrameResult result,
            IrRadianceMatrixMetrics metrics,
            long startedNanos,
            RuntimeException error
    ) {
        StringBuilder builder = new StringBuilder(512 + result.radiance().length * 10);
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"ok\":").append(error == null).append(',');
        builder.append("\"durationMs\":").append(jsonNumber((System.nanoTime() - startedNanos) / 1_000_000.0)).append(',');
        if (error != null) {
            builder.append("\"error\":\"").append(json(error.getClass().getSimpleName())).append("\",");
            builder.append("\"message\":\"").append(json(error.getMessage() == null ? "" : error.getMessage())).append("\",");
        }
        builder.append("\"width\":").append(result.width()).append(',');
        builder.append("\"height\":").append(result.height()).append(',');
        builder.append("\"totalRadiance\":").append(jsonNumber(result.totalRadiance())).append(',');
        builder.append("\"peakRadiance\":").append(jsonNumber(result.peakRadiance())).append(',');
        appendRadianceMetrics(builder, metrics);
        builder.append(',');
        builder.append("\"targetsConsidered\":").append(result.targetsConsidered()).append(',');
        builder.append("\"samplesProjected\":").append(result.samplesProjected()).append(',');
        builder.append("\"occlusionRaysUsed\":").append(result.occlusionRaysUsed()).append(',');
        builder.append("\"targetCandidates\":").append(result.diagnostics().targetCandidates()).append(',');
        builder.append("\"targetRejectedSource\":").append(result.diagnostics().targetRejectedSource()).append(',');
        builder.append("\"targetRejectedView\":").append(result.diagnostics().targetRejectedView()).append(',');
        builder.append("\"targetAccepted\":").append(result.diagnostics().targetAccepted()).append(',');
        builder.append("\"physicalTargets\":").append(result.diagnostics().physicalTargets()).append(',');
        builder.append("\"physicalPositiveTexels\":").append(result.diagnostics().physicalPositiveTexels()).append(',');
        builder.append("\"physicalSampleBuckets\":").append(result.diagnostics().physicalSampleBuckets()).append(',');
        builder.append("\"physicalRejectedFacing\":").append(result.diagnostics().physicalRejectedFacing()).append(',');
        builder.append("\"physicalRejectedProjection\":").append(result.diagnostics().physicalRejectedProjection()).append(',');
        builder.append("\"physicalRejectedOcclusion\":").append(result.diagnostics().physicalRejectedOcclusion()).append(',');
        builder.append("\"targetMaintenanceRays\":").append(result.diagnostics().targetMaintenanceRays()).append(',');
        builder.append("\"targetMaintenanceHits\":").append(result.diagnostics().targetMaintenanceHits()).append(',');
        builder.append("\"band\":\"").append(result.band()).append("\",");
        builder.append("\"detectorNoise\":").append(jsonNumber(result.detectorNoise())).append(',');
        builder.append("\"worldVersion\":").append(result.worldVersion()).append(',');
        builder.append("\"terrainVersion\":").append(result.terrainVersion()).append(',');
        builder.append("\"dynamicVersion\":").append(result.dynamicVersion()).append(',');
        builder.append("\"radiance\":[");
        for (int i = 0; i < result.radiance().length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(jsonNumber(result.radiance()[i]));
        }
        builder.append("],\"background\":[");
        for (int i = 0; i < result.background().length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(jsonNumber(result.background()[i]));
        }
        builder.append("],\"quality\":");
        appendMeasurementQuality(builder, result.quality());
        builder.append('}');
        return builder.toString();
    }

    private Response radianceMetricsJson(String body) {
        int width = (int) extractJsonNumber(body, "width", 0);
        int height = (int) extractJsonNumber(body, "height", 0);
        if (width <= 0 || height <= 0 || width > 4096 || height > 4096) {
            return Response.json(400, "Bad Request", "{\"error\":\"width and height must be positive and <= 4096\"}");
        }
        long area = (long) width * height;
        if (area > (long) InfraredSeeker.MAX_OCCLUSION_RAYS) {
            return Response.json(400, "Bad Request", "{\"error\":\"radiance matrix is too large\"}");
        }
        float[] radiance = extractJsonFloatArray(body, "radiance");
        if (radiance.length != area) {
            return Response.json(400, "Bad Request", "{\"error\":\"radiance length must equal width * height\"}");
        }

        try {
            double halfAngle = extractJsonNumber(body, "halfAngleRadians", -1.0);
            double fovDegrees = extractJsonNumber(body, "fovDegrees", -1.0);
            IrRadianceMatrixMetrics metrics = halfAngle > 0.0
                    ? IrRadianceMatrixMetrics.analyzeWithHalfAngleRadians(width, height, radiance, halfAngle)
                    : fovDegrees > 0.0
                            ? IrRadianceMatrixMetrics.analyzeWithFovDegrees(width, height, radiance, fovDegrees)
                            : IrRadianceMatrixMetrics.analyze(width, height, radiance);
            StringBuilder builder = new StringBuilder(384);
            builder.append('{');
            appendRadianceMetrics(builder, metrics);
            builder.append('}');
            return Response.json(200, "OK", builder.toString());
        } catch (IllegalArgumentException error) {
            return Response.json(400, "Bad Request", "{\"error\":\"" + json(error.getMessage()) + "\"}");
        }
    }

    private Response viewerFrameDebugJson(String body) {
        String payload = body == null || body.isBlank() ? "{}" : body.trim();
        boolean objectLike = payload.startsWith("{") && payload.endsWith("}");
        boolean arrayLike = payload.startsWith("[") && payload.endsWith("]");
        StringBuilder builder = new StringBuilder(256 + payload.length());
        builder.append('{');
        builder.append("\"sequence\":").append(recentViewerFrameSequence.incrementAndGet()).append(',');
        builder.append("\"epochMillis\":").append(System.currentTimeMillis()).append(',');
        builder.append("\"kind\":\"viewerFrame\",");
        builder.append("\"payload\":");
        if (objectLike || arrayLike) {
            builder.append(payload);
        } else {
            builder.append('"').append(json(payload)).append('"');
        }
        builder.append('}');
        synchronized (recentViewerFrameLock) {
            recentViewerFrameEvents.addLast(builder.toString());
            while (recentViewerFrameEvents.size() > RECENT_VIEWER_FRAME_LIMIT) {
                recentViewerFrameEvents.removeFirst();
            }
        }
        return Response.json(200, "OK", "{\"accepted\":true}");
    }

    private void recordWebEvent(Request request, int requestContentLength, Response response) {
        StringBuilder builder = new StringBuilder(512);
        builder.append('{');
        builder.append("\"sequence\":").append(recentWebEventSequence.incrementAndGet()).append(',');
        builder.append("\"epochMillis\":").append(System.currentTimeMillis()).append(',');
        builder.append("\"kind\":\"webResponse\",");
        builder.append("\"method\":\"").append(json(request.method())).append("\",");
        builder.append("\"path\":\"").append(json(request.path())).append("\",");
        builder.append("\"query\":{");
        int queryIndex = 0;
        for (Map.Entry<String, String> entry : request.query().entrySet()) {
            if (queryIndex++ > 0) {
                builder.append(',');
            }
            builder.append('"').append(json(entry.getKey())).append("\":\"").append(json(entry.getValue())).append('"');
        }
        builder.append("},");
        builder.append("\"requestContentLength\":").append(requestContentLength).append(',');
        builder.append("\"status\":").append(response.statusCode()).append(',');
        builder.append("\"contentType\":\"").append(json(response.contentType())).append("\",");
        builder.append("\"responseBytes\":").append(response.body().length).append(',');
        builder.append("\"textLike\":").append(response.textLike());
        if (response.textLike() && shouldCaptureWebBody(request, response)) {
            String body = new String(response.body(), StandardCharsets.UTF_8);
            boolean truncated = body.length() > MAX_WEB_EVENT_BODY_CHARS;
            if (truncated) {
                body = body.substring(0, MAX_WEB_EVENT_BODY_CHARS);
            }
            builder.append(",\"bodyTruncated\":").append(truncated).append(',');
            builder.append("\"body\":\"").append(json(body)).append('"');
        }
        builder.append('}');
        synchronized (recentWebEventLock) {
            recentWebEvents.addLast(builder.toString());
            while (recentWebEvents.size() > RECENT_WEB_EVENT_LIMIT) {
                recentWebEvents.removeFirst();
            }
        }
    }

    private static boolean shouldCaptureWebBody(Request request, Response response) {
        if (!response.textLike()) {
            return false;
        }
        String path = request.path();
        return "/api/world".equals(path)
                || "/api/world/version".equals(path)
                || "/api/stats".equals(path)
                || "/api/debug/viewer-frame".equals(path)
                || "/".equals(path)
                || "/index.html".equals(path);
    }

    private static void appendRadianceMetrics(
            StringBuilder builder, IrRadianceMatrixMetrics metrics
    ) {
        builder.append("\"metricsVersion\":1,");
        builder.append("\"metricWidth\":").append(metrics.width()).append(',');
        builder.append("\"metricHeight\":").append(metrics.height()).append(',');
        builder.append("\"totalWeight\":").append(jsonNumber(metrics.totalWeight())).append(',');
        builder.append("\"metricPeakRadiance\":").append(jsonNumber(metrics.peakRadiance())).append(',');
        builder.append("\"hasCentroid\":").append(metrics.hasCentroid()).append(',');
        builder.append("\"centroidU\":").append(jsonNumber(metrics.centroidU())).append(',');
        builder.append("\"centroidV\":").append(jsonNumber(metrics.centroidV())).append(',');
        builder.append("\"centroidPixelX\":").append(jsonNumber(metrics.centroidPixelX())).append(',');
        builder.append("\"centroidPixelY\":").append(jsonNumber(metrics.centroidPixelY())).append(',');
        builder.append("\"centerPixelX\":").append(jsonNumber(metrics.centerPixelX())).append(',');
        builder.append("\"centerPixelY\":").append(jsonNumber(metrics.centerPixelY())).append(',');
        builder.append("\"centroidCenterDistancePixels\":").append(jsonNumber(metrics.centroidCenterDistancePixels())).append(',');
        builder.append("\"centroidNormalizedOffsetX\":").append(jsonNumber(metrics.centroidNormalizedOffsetX())).append(',');
        builder.append("\"centroidNormalizedOffsetY\":").append(jsonNumber(metrics.centroidNormalizedOffsetY())).append(',');
        builder.append("\"centroidOffAxisAngleRadians\":").append(jsonNumber(metrics.centroidOffAxisAngleRadians())).append(',');
        builder.append("\"centroidOffAxisAngleDegrees\":").append(jsonNumber(metrics.centroidOffAxisAngleDegrees()));
    }

    private String terrainIndexJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        double terrainX = doubleQuery(query, "terrainX", Double.NaN, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainZ = doubleQuery(query, "terrainZ", Double.NaN, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainRadius = doubleQuery(query, "terrainRadius", 192.0, 0.0, Double.MAX_VALUE);
        int maxChunks = intQuery(query, "maxChunks", DEFAULT_TERRAIN_INDEX_CHUNKS, 0, MAX_TERRAIN_INDEX_CHUNKS);
        LodTerrainSnapshot.ChunkInfoPage page = lodServer.terrainChunkInfoPageIncludingStored(worldId, terrainX, terrainZ, terrainRadius, maxChunks);
        StringBuilder builder = new StringBuilder(1024 + page.chunks().size() * 96);
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"terrainVersion\":").append(lodServer.terrainVersion(worldId)).append(',');
        builder.append("\"truncated\":").append(page.truncated()).append(',');
        builder.append("\"chunks\":[");
        for (int i = 0; i < page.chunks().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendTerrainChunkInfo(builder, page.chunks().get(i));
        }
        builder.append("]}");
        return builder.toString();
    }

    /**
     * POST-style terrain memory compaction (GET form like the other write endpoints):
     * evicts the world's in-memory terrain chunk working set while keeping the query
     * height field, persisting any in-memory-only chunks first. See
     * {@link LodWorldServer#compactTerrainMemory}.
     */
    private String terrainCompactJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        LodWorld.TerrainCompactResult result = lodServer.compactTerrainMemory(worldId);
        if (result == null) {
            return "{"
                    + "\"worldId\":\"" + json(worldId) + "\","
                    + "\"accepted\":false"
                    + "}";
        }
        return "{"
                + "\"worldId\":\"" + json(worldId) + "\","
                + "\"accepted\":true,"
                + "\"evictedChunks\":" + result.evictedChunks() + ","
                + "\"persistedChunks\":" + result.persistedChunks() + ","
                + "\"terrainVersion\":" + lodServer.terrainVersion(worldId)
                + "}";
    }

    private String terrainChunksJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String chunks = stringQuery(query, "chunks", "");
        int maxChunks = intQuery(query, "maxChunks", DEFAULT_TERRAIN_CHUNK_BATCH, 1, MAX_TERRAIN_CHUNK_BATCH);
        boolean compact = !"0".equals(stringQuery(query, "compact", "1"));
        StringBuilder chunkBuilder = new StringBuilder(8192);
        StringBuilder missingBuilder = new StringBuilder(128);
        int returned = 0;
        int missing = 0;
        for (String token : chunks.split(";")) {
            if (returned >= maxChunks) {
                break;
            }
            if (token.isBlank()) {
                continue;
            }
            String[] parts = token.split(",", 2);
            if (parts.length != 2) {
                continue;
            }
            int chunkX;
            int chunkZ;
            try {
                chunkX = Integer.parseInt(parts[0]);
                chunkZ = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            LodTerrainChunk chunk = lodServer.terrainChunk(worldId, chunkX, chunkZ, true).orElse(null);
            if (chunk == null) {
                if (missing > 0) {
                    missingBuilder.append(',');
                }
                missingBuilder.append('[').append(chunkX).append(',').append(chunkZ).append(']');
                missing++;
                continue;
            }
            if (returned > 0) {
                chunkBuilder.append(',');
            }
            appendTerrainChunk(chunkBuilder, chunk, compact);
            returned++;
        }
        return "{"
                + "\"worldId\":\"" + json(worldId) + "\","
                + "\"compact\":" + compact + ","
                + "\"terrainVersion\":" + lodServer.terrainVersion(worldId) + ","
                + "\"returnedCount\":" + returned + ","
                + "\"missingCount\":" + missing + ","
                + "\"chunks\":[" + chunkBuilder + "],"
                + "\"missing\":[" + missingBuilder + "]"
                + "}";
    }

    private void appendTerrainChunksSnapshot(StringBuilder sb, String worldId) {
        // IncludingStored: the export keeps working for compacted worlds whose chunks live
        // on disk only (memory-only terrainChunkInfoPage would come back empty).
        LodTerrainSnapshot.ChunkInfoPage page = lodServer.terrainChunkInfoPageIncludingStored(
                worldId, 0, 0, Double.POSITIVE_INFINITY, 100_000);
        sb.append("\"worldId\":\"").append(json(worldId)).append("\",");
        sb.append("\"terrainVersion\":").append(lodServer.terrainVersion(worldId)).append(',');
        sb.append("\"truncated\":").append(page.truncated()).append(',');
        sb.append("\"count\":").append(page.chunks().size()).append(',');
        sb.append("\"chunks\":[");
        for (int i = 0; i < page.chunks().size(); i++) {
            if (i > 0) sb.append(',');
            appendTerrainChunkInfo(sb, page.chunks().get(i));
        }
        sb.append(']');
    }

    private String snapshotTerrainJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        StringBuilder builder = new StringBuilder(4096);
        builder.append('{');
        appendTerrainChunksSnapshot(builder, worldId);
        builder.append('}');
        return builder.toString();
    }

    private byte[] terrainChunksBinary(Map<String, String> query, boolean shellOnly) {
        String worldId = stringQuery(query, "world", "main");
        String chunks = stringQuery(query, "chunks", "");
        int maxChunks = intQuery(query, "maxChunks", DEFAULT_TERRAIN_CHUNK_BATCH, 1, MAX_TERRAIN_CHUNK_BATCH);
        List<LodTerrainChunk> returnedChunks = new ArrayList<>(Math.min(maxChunks, MAX_TERRAIN_CHUNK_BATCH));
        for (String token : chunks.split(";")) {
            if (returnedChunks.size() >= maxChunks) {
                break;
            }
            if (token.isBlank()) {
                continue;
            }
            String[] parts = token.split(",", 2);
            if (parts.length != 2) {
                continue;
            }
            int chunkX;
            int chunkZ;
            try {
                chunkX = Integer.parseInt(parts[0]);
                chunkZ = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            LodTerrainChunk chunk = lodServer.terrainChunk(worldId, chunkX, chunkZ, !shellOnly).orElse(null);
            if (chunk != null) {
                returnedChunks.add(chunk);
            }
        }

        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(estimateTerrainBinarySize(returnedChunks));
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeByte('S');
            output.writeByte('L');
            output.writeByte('T');
            output.writeByte('B');
            output.writeShort(2);
            output.writeShort(0);
            output.writeLong(lodServer.terrainVersion(worldId));
            output.writeInt(returnedChunks.size());
            for (LodTerrainChunk chunk : returnedChunks) {
                output.writeInt(chunk.chunkX());
                output.writeInt(chunk.chunkZ());
                output.writeLong(chunk.version());
                output.writeInt(chunk.cells().size());
                for (LodTerrainCell cell : chunk.cells()) {
                    writeTerrainCellBinary(output, cell);
                }
            }
            output.flush();
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalStateException("Failed to encode terrain chunks", error);
        }
    }

    private byte[] terrainVisualBinary(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        double terrainX = doubleQuery(query, "terrainX", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainZ = doubleQuery(query, "terrainZ", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double terrainRadius = doubleQuery(query, "terrainRadius", Double.MAX_VALUE, 0.0, Double.MAX_VALUE);
        int maxChunks = intQuery(query, "maxChunks", MAX_TERRAIN_INDEX_CHUNKS, 1, MAX_TERRAIN_INDEX_CHUNKS);
        int maxBoxes = intQuery(query, "maxBoxes", 100000, 1, 100000);
        double maxBlockDist = doubleQuery(query, "maxBlockDist", -1.0, -1.0, Double.MAX_VALUE);
        boolean precise = "true".equals(query.get("precise"));
        boolean occlusionOnly = "true".equals(query.get("occlusionOnly"));
        double opaqueThreshold = doubleQuery(query, "opaqueThreshold", OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD, 0.01, 1.0);
        LodTerrainSnapshot.ChunkInfoPage page = lodServer.terrainChunkInfoPageIncludingStored(worldId, terrainX, terrainZ, terrainRadius, maxChunks);
        List<VisualBox> merged;
        if (precise) {
            // Precise mode: emit individual 2x2x2 subcell boxes (no LOD merge)
            List<VisualBox> subcellBoxes = new ArrayList<>();
            outer:
            for (LodTerrainSnapshot.ChunkInfo info : page.chunks()) {
                LodTerrainChunk chunk = lodServer.terrainChunk(worldId, info.chunkX(), info.chunkZ(), true).orElse(null);
                if (chunk == null) continue;
                for (LodTerrainCell cell : chunk.cells()) {
                    if (!cell.isRenderable()) continue;
                    if (occlusionOnly && !cellContributesTerrainOcclusion(cell, opaqueThreshold)) continue;
                    int gridX = chunk.chunkX() * 4 + cell.localCellX();
                    int gridZ = chunk.chunkZ() * 4 + cell.localCellZ();
                    double cellCenterX = gridX * 4.0 + 2.0;
                    double cellCenterZ = gridZ * 4.0 + 2.0;
                    if (maxBlockDist >= 0) {
                        double blockDist = Math.sqrt(cellCenterX * cellCenterX + cellCenterZ * cellCenterZ);
                        if (blockDist > maxBlockDist) continue;
                    }
                    double cellMinX = cell.minX();
                    double cellMinY = cell.minY();
                    double cellMinZ = cell.minZ();
                    int mask = cell.subcellMask();
                    for (int sx = 0; sx < 2; sx++) {
                        for (int sy = 0; sy < 2; sy++) {
                            for (int sz = 0; sz < 2; sz++) {
                                int bit = sx | (sy << 1) | (sz << 2);
                                if ((mask & (1 << bit)) == 0) continue;
                                if (subcellBoxes.size() >= maxBoxes) break outer;
                                subcellBoxes.add(new VisualBox(
                                        cellMinX + sx * 2.0, cellMinY + sy * 2.0, cellMinZ + sz * 2.0,
                                        cellMinX + sx * 2.0 + 2.0, cellMinY + sy * 2.0 + 2.0, cellMinZ + sz * 2.0 + 2.0,
                                        cell.type()
                                ));
                            }
                        }
                    }
                }
            }
            merged = subcellBoxes;
        } else {
            Map<VisualBoxKey, VisualBoxAccumulator> boxes = new LinkedHashMap<>();
            for (LodTerrainSnapshot.ChunkInfo info : page.chunks()) {
                LodTerrainChunk chunk = lodServer.terrainChunk(worldId, info.chunkX(), info.chunkZ(), true).orElse(null);
                if (chunk == null) {
                    continue;
                }
                for (LodTerrainCell cell : chunk.cells()) {
                    if (!cell.isRenderable()) {
                        continue;
                    }
                    if (occlusionOnly && !cellContributesTerrainOcclusion(cell, opaqueThreshold)) {
                        continue;
                    }
                    int gridX = chunk.chunkX() * 4 + cell.localCellX();
                    int gridZ = chunk.chunkZ() * 4 + cell.localCellZ();
                    double cellCenterX = gridX * 4.0 + 2.0;
                    double cellCenterZ = gridZ * 4.0 + 2.0;
                    // Block-distance filter: skip cells whose center is beyond maxBlockDist from origin
                    if (maxBlockDist >= 0) {
                        double blockDist = Math.sqrt(cellCenterX * cellCenterX + cellCenterZ * cellCenterZ);
                        if (blockDist > maxBlockDist) {
                            continue;
                        }
                    }
                    int step = visualStepCells(gridX, gridZ, terrainX, terrainZ);
                    VisualBoxKey key = new VisualBoxKey(
                            step,
                            Math.floorDiv(gridX, step),
                            cell.cellY(),
                            Math.floorDiv(gridZ, step),
                            cell.type()
                    );
                    boxes.computeIfAbsent(key, VisualBoxAccumulator::new).add();
                }
            }
            merged = mergeVisualBoxes(boxes.values(), maxBoxes);
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.max(32, 20 + merged.size() * 25));
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeByte('S');
            output.writeByte('L');
            output.writeByte('V');
            output.writeByte('B');
            output.writeShort(1);
            output.writeShort(0);
            output.writeLong(lodServer.terrainVersion(worldId));
            output.writeInt(merged.size());
            for (VisualBox box : merged) {
                output.writeFloat((float) box.minX());
                output.writeFloat((float) box.minY());
                output.writeFloat((float) box.minZ());
                output.writeFloat((float) box.maxX());
                output.writeFloat((float) box.maxY());
                output.writeFloat((float) box.maxZ());
                output.writeByte(box.type().ordinal());
            }
            output.flush();
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalStateException("Failed to encode visual terrain", error);
        }
    }


    private byte[] terrainMeshBinary(Map<String, String> query) {
        try {
        String worldId = stringQuery(query, "world", "main");
        double centerX = doubleQuery(query, "cx", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double centerZ = doubleQuery(query, "cz", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double radius = doubleQuery(query, "radius", 256.0, 1.0, 4096.0);
        int lodParam = intQuery(query, "lod", 1, 0, 2);
        // Map API lod to internal lodStep:
        //   lod=0 (2m subcells) → lodStep=1
        //   lod=1 (16m blocks)  → lodStep=8
        //   lod=2 (64m blocks)  → lodStep=32
        int lod = switch (lodParam) {
            case 0 -> 1;
            case 1 -> 8;
            case 2 -> 32;
            default -> 1;
        };

        // Get chunk info page for the requested area
        int chunkRadius = (int) Math.ceil(radius / 16.0);
        LodTerrainSnapshot.ChunkInfoPage page = lodServer.terrainChunkInfoPageIncludingStored(
                worldId, centerX, centerZ, chunkRadius * 16.0, 4096);
        if (page.chunks().isEmpty()) {
            return SlmbEncoder.encode(new float[0], lodServer.terrainVersion(worldId));
        }

        long currentTerrainVersion = lodServer.terrainVersion(worldId);

        // Collect all requested chunks into a map for neighborhood lookup
        Map<String, LodTerrainChunk> chunkMap = new java.util.LinkedHashMap<>();
        for (LodTerrainSnapshot.ChunkInfo info : page.chunks()) {
            LodTerrainChunk chunk = lodServer.terrainChunk(worldId, info.chunkX(), info.chunkZ(), true).orElse(null);
            if (chunk != null) {
                chunkMap.put(LodTerrainChunk.key(worldId, info.chunkX(), info.chunkZ()), chunk);
            }
        }

        // Build mesh for all chunks in the page, using cache when possible.
        // Sum up total vertex count first, then merge
        java.util.List<float[]> chunkMeshes = new java.util.ArrayList<>();
        int totalFloats = 0;

        for (LodTerrainSnapshot.ChunkInfo info : page.chunks()) {
            int cx = info.chunkX();
            int cz = info.chunkZ();

            // Check cache
            float[] cached = meshCache.getIfCurrent(worldId, cx, cz, lod, currentTerrainVersion);
            if (cached != null) {
                chunkMeshes.add(cached);
                totalFloats += cached.length;
                continue;
            }

            // Build from neighborhood
            LodTerrainChunk center = chunkMap.get(LodTerrainChunk.key(worldId, cx, cz));
            if (center == null) {
                continue;
            }

            float[] mesh = meshCache.getOrBuild(
                    worldId, cx, cz, currentTerrainVersion, center, chunkMap, lod);
            chunkMeshes.add(mesh);
            totalFloats += mesh.length;
        }

        // Flatten into single array
        float[] allVertices = new float[totalFloats];
        int offset = 0;
        for (float[] mesh : chunkMeshes) {
            System.arraycopy(mesh, 0, allVertices, offset, mesh.length);
            offset += mesh.length;
        }

        return SlmbEncoder.encode(allVertices, currentTerrainVersion);
        } catch (RuntimeException error) {
            error.printStackTrace(System.err);
            return SlmbEncoder.encode(new float[0], 0L);
        }
    }

    private String sensorFrameJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        Vec3d origin = vectorQuery(query, "origin", Vec3d.ZERO);
        Vec3d forward = vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0));
        Vec3d up = vectorQuery(query, "up", new Vec3d(0.0, 1.0, 0.0));
        double observerTerrainTopY = lodServer.terrainTopY(worldId, origin.x(), origin.z(), 0.0);
        boolean observerTerrainKnown = Double.isFinite(observerTerrainTopY);
        boolean observerBelowLocalTerrainTop = observerTerrainKnown && origin.y() < observerTerrainTopY;
        double halfAngle = Math.toRadians(doubleQuery(query, "fovDegrees", 70.0, 1.0, 120.0) * 0.5);
        double maxRange = doubleQuery(query, "maxRange", 4800.0, 1.0, 200000.0);
        int maxTargets = intQuery(query, "maxTargets", 16, 1, 1024);
        int seekerResolution = intQuery(
                query, "n",
                intQuery(
                        query, "width", InfraredSeeker.DEFAULT_RESOLUTION,
                        InfraredSeeker.MIN_RESOLUTION, InfraredSeeker.MAX_RESOLUTION
                ),
                InfraredSeeker.MIN_RESOLUTION, InfraredSeeker.MAX_RESOLUTION
        );
        int maxOcclusionRays = intQuery(
                query, "maxOcclusionRays",
                InfraredSeeker.fullSamplingRayBudget(seekerResolution),
                0, InfraredSeeker.MAX_OCCLUSION_RAYS
        );
        String sourceEntityId = stringQuery(query, "sourceEntityId", null);
        double opaqueThreshold = doubleQuery(
                query, "opaqueThreshold", OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD, 0.0, 1.0
        );
        InfraredSeeker seeker = new InfraredSeeker(
                "debug-ir", seekerResolution, IrSensorProfile.gameplayBalancedLwir()
        );
        IrSeekerFrameQuery infraredQuery = seeker.query(
                origin,
                forward,
                up,
                halfAngle,
                maxRange,
                maxTargets,
                intQuery(query, "maxSamplesPerTarget", 16, 1, 4096),
                sourceEntityId,
                opaqueThreshold,
                longQuery(query, "scanSequence", 0L, 0L, Long.MAX_VALUE)
        );
        if (maxOcclusionRays != infraredQuery.maxOcclusionRays()) {
            infraredQuery = new IrSeekerFrameQuery(
                    infraredQuery.seekerId(),
                    infraredQuery.origin(),
                    infraredQuery.forward(),
                    infraredQuery.up(),
                    infraredQuery.halfAngleRadians(),
                    infraredQuery.maxRange(),
                    infraredQuery.width(),
                    infraredQuery.height(),
                    infraredQuery.maxTargets(),
                    infraredQuery.maxSamplesPerTarget(),
                    maxOcclusionRays,
                    infraredQuery.sourceEntityId(),
                    infraredQuery.opaqueThreshold(),
                    infraredQuery.sensorProfile(),
                    infraredQuery.noiseEpoch()
            );
        }
        boolean includeRadar = booleanQuery(query, "includeRadar", true);
        double sweepAzimuth = includeRadar ? effectiveSweepAzimuth(query) : Double.NaN;
        RadarQuery radarQuery = includeRadar ? radarQuery(query, sweepAzimuth) : null;
        long startedNanos = System.nanoTime();
        SensorFrameBatchResult frame = lodServer.querySensorFrame(
                worldId, includeRadar ? List.of(radarQuery) : List.of(), List.of(infraredQuery)
        );
        RadarQueryResult radar = includeRadar ? frame.radarResults().get(0) : null;
        IrSeekerFrameResult infrared = frame.infraredResults().get(0);
        StringBuilder builder = new StringBuilder(1024 + infrared.radiance().length * 10);
        builder.append('{');
        builder.append("\"ok\":true,");
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"observerTerrainKnown\":").append(observerTerrainKnown).append(',');
        builder.append("\"observerTerrainTopY\":").append(jsonNumber(observerTerrainTopY)).append(',');
        builder.append("\"observerBelowLocalTerrainTop\":").append(observerBelowLocalTerrainTop).append(',');
        builder.append("\"durationMs\":")
                .append(jsonNumber((System.nanoTime() - startedNanos) / 1_000_000.0)).append(',');
        builder.append("\"timing\":");
        appendSensorTiming(builder, frame.timing());
        builder.append(",\"radar\":");
        if (includeRadar) {
            builder.append(radarResultJson(
                    worldId, radarQuery, radar, startedNanos,
                    vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0)),
                    sweepAzimuth
            ));
        } else {
            builder.append("null");
        }
        builder.append(",\"infrared\":")
                .append(irFrameJson(
                        worldId, infrared, infrared.contrastMetrics(halfAngle), startedNanos, null
                ));
        builder.append('}');
        recordIrFrameEvent(System.currentTimeMillis(), query, infraredQuery, builder.toString());
        return builder.toString();
    }

    private String radarFrameJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        long startedNanos = System.nanoTime();
        double sweepOverride = doubleQuery(
                query, "sweepAzimuth", Double.NaN, -Math.PI, Math.PI
        );
        double elevationOverride = doubleQuery(
                query, "sweepElevation", Double.NaN, -Math.PI * 0.5, Math.PI * 0.5
        );
        if (Double.isFinite(sweepOverride)) {
            double sweepElevation = Double.isFinite(elevationOverride) ? elevationOverride : 0.0;
            RadarQuery radarQuery = radarQuery(query, sweepOverride, sweepElevation);
            RadarQueryResult result = lodServer.queryRadar(worldId, radarQuery);
            String json = radarResultJson(
                    worldId, radarQuery, result, startedNanos,
                    vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0)),
                    sweepOverride, sweepElevation, null
            );
            recordRadarFrameEvent(System.currentTimeMillis(), query, json);
            return json;
        }
        RadarPlatformState platform = radarPlatformState(query, "debug-radar", startedNanos);
        SearchRadarFrame searchFrame = lodServer.updateSearchRadar(
                worldId,
                new SearchRadarRequest(platform, viewerProfile(VIEWER_SEARCH_PROFILE, query))
        );
        double sweepAzimuth = searchFrame.scanAzimuthRadians();
        double sweepElevation = searchFrame.scanElevationRadians();
        RadarQuery radarQuery = radarQuery(query, sweepAzimuth, sweepElevation);
        String json = radarResultJson(
                worldId, radarQuery, searchFrame.queryResult(), startedNanos,
                vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0)),
                sweepAzimuth, sweepElevation,
                searchFrame.tracks(),
                searchFrame.persistentField(),
                searchFrame.updated(),
                searchFrame.targetSpans()
        );
        recordRadarFrameEvent(System.currentTimeMillis(), query, json);
        return json;
    }

    /**
     * Viewer-only radar tuning. These are debug-web parameters (4800 m range, demo beam
     * widths, elevation raster -5..15 deg) and therefore live in the web layer, not in the
     * core profile set (navalSearch / navalFireControl / activeMissileSeeker).
     */
    private static final GameplayRadarProfile VIEWER_SEARCH_PROFILE = viewerSearchProfile();
    private static final GameplayRadarProfile VIEWER_FIRE_CONTROL_PROFILE = viewerFireControlProfile();
    private static final GameplayRadarProfile VIEWER_ACTIVE_SEEKER_PROFILE = viewerActiveSeekerProfile();

    private static GameplayRadarProfile viewerSearchProfile() {
        return new GameplayRadarProfile(
                "viewer-search", GameplayRadarRole.SEARCH,
                Math.toRadians(45.0), Math.toRadians(8.0), Math.toRadians(6.0), Math.toRadians(60.0),
                1.0, 4_800.0,
                4_000_000_000L, 50_000_000L, 5_000_000_000L,
                4.0, 2.0, 0.55, 32,
                100_000_000.0, 1.0, 1.0, 0.03, 1.0e-12,
                256, 3, RadarSensorProfile.gameplayBalanced(),
                Math.toRadians(3.0), Math.toRadians(4.0),
                Math.toRadians(-5.0), Math.toRadians(15.0)
        );
    }

    private static GameplayRadarProfile viewerFireControlProfile() {
        return new GameplayRadarProfile(
                "viewer-fire-control", GameplayRadarRole.FIRE_CONTROL,
                0.0, Math.toRadians(5.0), Math.toRadians(3.0), Math.toRadians(60.0),
                1.0, 4_800.0,
                1_000_000_000L, 50_000_000L, 1_500_000_000L,
                4.0, 2.0, 0.8, 4,
                150_000_000.0, 2.0, 2.0, 0.03, 1.0e-12,
                256, 3, RadarSensorProfile.gameplayBalanced(),
                Math.toRadians(3.0), Math.toRadians(3.0), 0.0, 0.0
        );
    }

    private static GameplayRadarProfile viewerActiveSeekerProfile() {
        return new GameplayRadarProfile(
                "viewer-active-seeker", GameplayRadarRole.ACTIVE_SEEKER,
                0.0, Math.toRadians(18.0), Math.toRadians(4.0), Math.toRadians(50.0),
                1.0, 4_800.0,
                1_000_000_000L, 50_000_000L, 750_000_000L,
                4.0, 2.0, 0.65, 12,
                100_000_000.0, 1.5, 1.5, 0.03, 1.0e-12,
                192, 2, RadarSensorProfile.gameplayBalanced(),
                Math.toRadians(4.0), Math.toRadians(4.0), 0.0, 0.0
        );
    }

    private static GameplayRadarProfile viewerProfile(
            GameplayRadarProfile base,
            Map<String, String> query
    ) {
        RadarOperatingMode mode = requestedOperatingMode(query);
        RadarScanPattern pattern = requestedScanPattern(query);
        double sectorAzimuthDegrees = doubleQuery(
                query, "sectorAzimuthDegrees", Double.NaN, 0.0, 90.0
        );
        GameplayRadarProfile profile = base.withOperatingMode(mode).withScanPattern(pattern)
                .withProcessingProfile(
                        requestedSensorProfile(query, base.processingProfile())
                );
        if (Double.isFinite(sectorAzimuthDegrees)) {
            profile = profile.withSectorAzimuthHalfAngle(
                    Math.toRadians(sectorAzimuthDegrees)
            );
        }
        return profile;
    }

    private RadarPlatformState radarPlatformState(
            Map<String, String> query,
            String radarId,
            long timestampNanos
    ) {
        return new RadarPlatformState(
                radarId,
                stringQuery(query, "sourceEntityId", null),
                vectorQuery(query, "origin", Vec3d.ZERO),
                vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0)),
                vectorQuery(query, "up", new Vec3d(0.0, 1.0, 0.0)),
                vectorQuery(query, "platformVelocity", Vec3d.ZERO),
                timestampNanos,
                // Quantize the noise epoch to the scan period so the receiver noise factor is
                // stable within one sweep instead of jittering every HTTP poll, which made
                // threshold-crossing targets flicker frame to frame.
                longQuery(
                        query, "scanSequence",
                        timestampNanos / VIEWER_SEARCH_PROFILE.scanPeriodNanos(),
                        0L, Long.MAX_VALUE
                )
        );
    }

    private String radarFireControlJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        long now = System.nanoTime();
        RadarPlatformState platform = radarPlatformState(query, "debug-fire-control", now);
        FireControlRadarResult result = lodServer.updateFireControlRadar(
                worldId,
                new FireControlRadarRequest(
                        platform,
                        viewerProfile(VIEWER_FIRE_CONTROL_PROFILE, query),
                        stringQuery(query, "targetId", null)
                )
        );
        RadarQueryResult sensorResult = result.queryResult();
        if (sensorResult == null) {
            sensorResult = new RadarQueryResult(
                    result.radarId(), java.util.List.of(), 0, 0, 0, 0, 0, 0, 0, 0
            );
        }
        Vec3d forward = vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0));
        RadarQuery radarQuery = radarQuery(query, 0.0, 0.0);
        ClutterRasterCache raster = clutterRaster(worldId, radarQuery, sensorResult, forward, 0.0);
        java.util.List<RadarTrack> tracks = result.track() == null
                ? java.util.List.of() : java.util.List.of(result.track());
        StringBuilder builder = new StringBuilder(768);
        builder.append('{');
        builder.append("\"ok\":true,");
        builder.append("\"mode\":\"").append(result.mode()).append("\",");
        builder.append("\"targetId\":");
        appendNullableString(builder, result.targetId());
        builder.append(",\"status\":\"").append(json(result.status())).append("\",");
        builder.append("\"track\":");
        appendRadarTrackJson(builder, result.track());
        builder.append(",\"targetDirection\":");
        if (result.targetDirection() == null) {
            builder.append("null");
        } else {
            appendVectorJson(builder, result.targetDirection());
        }
        builder.append(",\"handoff\":");
        appendRadarHandoffJson(builder, result.handoff());
        builder.append(',');
        appendCommonSensorPayload(
                builder, worldId, radarQuery, sensorResult, now, forward,
                0.0, 0.0, tracks, result.persistentField(), result.updated(), raster
        );
        builder.append('}');
        return builder.toString();
    }

    private String radarSeekerJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        long now = System.nanoTime();
        RadarPlatformState platform = radarPlatformState(query, "debug-active-seeker", now);
        ActiveRadarSeekerResult result = lodServer.updateActiveRadarSeeker(
                worldId,
                new ActiveRadarSeekerRequest(
                        platform,
                        viewerProfile(VIEWER_ACTIVE_SEEKER_PROFILE, query),
                        stringQuery(query, "preferredTargetId", null)
                )
        );
        RadarQueryResult sensorResult = result.queryResult();
        if (sensorResult == null) {
            sensorResult = new RadarQueryResult(
                    result.seekerId(), java.util.List.of(), 0, 0, 0, 0, 0, 0, 0, 0
            );
        }
        Vec3d forward = vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0));
        RadarQuery radarQuery = radarQuery(query, 0.0, 0.0);
        ClutterRasterCache raster = clutterRaster(worldId, radarQuery, sensorResult, forward, 0.0);
        java.util.List<RadarTrack> tracks = result.track() == null
                ? java.util.List.of() : java.util.List.of(result.track());
        StringBuilder builder = new StringBuilder(1024);
        builder.append('{');
        builder.append("\"ok\":true,");
        builder.append("\"mode\":\"").append(result.mode()).append("\",");
        builder.append("\"lockedTargetId\":");
        appendNullableString(builder, result.lockedTargetId());
        builder.append(",\"status\":\"").append(json(result.status())).append("\",");
        builder.append("\"track\":");
        appendRadarTrackJson(builder, result.track());
        builder.append(",\"targetDirection\":");
        if (result.targetDirection() == null) {
            builder.append("null");
        } else {
            appendVectorJson(builder, result.targetDirection());
        }
        builder.append(",\"handoff\":");
        appendRadarHandoffJson(builder, result.handoff());
        builder.append(',');
        appendCommonSensorPayload(
                builder, worldId, radarQuery, sensorResult, now, forward,
                0.0, 0.0, tracks, result.persistentField(), result.updated(), raster
        );
        builder.append('}');
        return builder.toString();
    }

    private static void appendNullableString(StringBuilder builder, String value) {
        if (value == null) {
            builder.append("null");
        } else {
            builder.append('"').append(json(value)).append('"');
        }
    }

    private static void appendRadarTrackJson(StringBuilder builder, RadarTrack track) {
        if (track == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"targetId\":\"").append(json(track.targetId())).append("\",");
        builder.append("\"kind\":\"").append(track.kind()).append("\",");
        builder.append("\"measuredRange\":").append(jsonNumber(track.measuredRange())).append(',');
        builder.append("\"radialVelocity\":").append(jsonNumber(track.radialVelocity())).append(',');
        builder.append("\"signedAzimuthRadians\":").append(jsonNumber(track.signedAzimuthRadians())).append(',');
        builder.append("\"signedElevationRadians\":").append(jsonNumber(track.signedElevationRadians())).append(',');
        builder.append("\"snr\":").append(jsonNumber(track.snr())).append(',');
        builder.append("\"confidence\":").append(jsonNumber(track.confidence())).append(',');
        builder.append("\"ageNanos\":").append(track.ageNanos()).append(',');
        builder.append("\"coasting\":").append(track.coasting()).append(',');
        appendRadarAttributesJson(builder, track.attributes());
        builder.append('}');
    }

    private RadarQuery radarQuery(Map<String, String> query, double sweepAzimuth) {
        return radarQuery(query, sweepAzimuth, 0.0);
    }

    /** Operating mode requested by the client, defaulting to SRC. */
    private static RadarOperatingMode requestedOperatingMode(Map<String, String> query) {
        return parseEnum(
                RadarOperatingMode.class,
                stringQuery(query, "mode", "SRC"),
                RadarOperatingMode.SRC
        );
    }

    /** Scan pattern requested by the client, defaulting to RASTER. */
    private static RadarScanPattern requestedScanPattern(Map<String, String> query) {
        return parseEnum(
                RadarScanPattern.class,
                stringQuery(query, "pattern", "RASTER"),
                RadarScanPattern.RASTER
        );
    }

    /** Pulse mode requested by the client, defaulting to the processing profile's mode. */
    private static RadarSensorProfile requestedSensorProfile(
            Map<String, String> query,
            RadarSensorProfile base
    ) {
        RadarSensorProfile profile = base;
        String pulseText = stringQuery(query, "pulseMode", null);
        if (pulseText != null && !pulseText.isBlank()) {
            profile = profile.withPulseMode(
                    parseEnum(RadarPulseMode.class, pulseText, base.pulseMode())
            );
        }
        String cfarText = stringQuery(query, "cfar", null);
        if (cfarText != null && !cfarText.isBlank()) {
            boolean enabled = Boolean.parseBoolean(cfarText);
            profile = profile.withCfar(
                    enabled,
                    intQuery(query, "cfarReferenceCells", profile.cfarReferenceCells(), 0, 64),
                    intQuery(query, "cfarGuardCells", profile.cfarGuardCells(), 0, 16),
                    doubleQuery(query, "cfarScaleFactor", profile.cfarScaleFactor(), 1.0, 32.0)
            );
        }
        return profile;
    }

    private RadarQuery radarQuery(Map<String, String> query, double sweepAzimuth, double sweepElevation) {
        Vec3d origin = vectorQuery(query, "origin", Vec3d.ZERO);
        Vec3d forward = vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0));
        Vec3d up = vectorQuery(query, "up", new Vec3d(0.0, 1.0, 0.0));
        double halfAngle = Math.toRadians(doubleQuery(query, "fovDegrees", 70.0, 1.0, 120.0) * 0.5);
        if (Double.isFinite(sweepAzimuth)) {
            Vec3d unitForward = rasterNormalize(forward, new Vec3d(0.0, 0.0, 1.0));
            Vec3d unitUp = rasterNormalize(up, new Vec3d(0.0, 1.0, 0.0));
            Vec3d right = rasterNormalize(new Vec3d(
                    unitForward.y() * unitUp.z() - unitForward.z() * unitUp.y(),
                    unitForward.z() * unitUp.x() - unitForward.x() * unitUp.z(),
                    unitForward.x() * unitUp.y() - unitForward.y() * unitUp.x()
            ), new Vec3d(1.0, 0.0, 0.0));
            double cos = Math.cos(sweepAzimuth);
            double sin = Math.sin(sweepAzimuth);
            Vec3d azimuthPointing = rasterNormalize(new Vec3d(
                    unitForward.x() * cos + right.x() * sin,
                    unitForward.y() * cos + right.y() * sin,
                    unitForward.z() * cos + right.z() * sin
            ), unitForward);
            // Elevation: rotate around the right axis with the same sign convention as
            // SearchRadarController (positive elevation tilts up), so the actual query beam
            // matches the sweep elevation reported to the viewer.
            forward = azimuthPointing;
            double el = Double.isFinite(sweepElevation) ? sweepElevation : 0.0;
            if (el != 0.0) {
                double elCos = Math.cos(-el);
                double elSin = Math.sin(-el);
                double axisDot = right.x() * azimuthPointing.x()
                        + right.y() * azimuthPointing.y()
                        + right.z() * azimuthPointing.z();
                double axisCrossX = right.y() * azimuthPointing.z() - right.z() * azimuthPointing.y();
                double axisCrossY = right.z() * azimuthPointing.x() - right.x() * azimuthPointing.z();
                double axisCrossZ = right.x() * azimuthPointing.y() - right.y() * azimuthPointing.x();
                forward = rasterNormalize(new Vec3d(
                        azimuthPointing.x() * elCos + axisCrossX * elSin
                                + right.x() * axisDot * (1.0 - elCos),
                        azimuthPointing.y() * elCos + axisCrossY * elSin
                                + right.y() * axisDot * (1.0 - elCos),
                        azimuthPointing.z() * elCos + axisCrossZ * elSin
                                + right.z() * axisDot * (1.0 - elCos)
                ), azimuthPointing);
            }
            halfAngle = Math.min(halfAngle, Math.toRadians(6.0));
        }
        double maxRange = doubleQuery(query, "maxRange", 4800.0, 1.0, 200000.0);
        String waveformText = stringQuery(query, "waveform", "FMCW");
        RadarWaveform waveform;
        try {
            waveform = RadarWaveform.valueOf(waveformText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            waveform = RadarWaveform.FMCW;
        }
        return new RadarQuery(
                "debug-radar",
                origin,
                forward,
                up,
                vectorQuery(query, "platformVelocity", Vec3d.ZERO),
                halfAngle,
                maxRange,
                doubleQuery(query, "transmitPower", 100_000_000.0, 0.0, Double.MAX_VALUE),
                doubleQuery(query, "transmitGain", 1.0, 0.0, Double.MAX_VALUE),
                doubleQuery(query, "receiveGain", 1.0, 0.0, Double.MAX_VALUE),
                doubleQuery(query, "wavelength", 0.03, 1.0e-9, Double.MAX_VALUE),
                doubleQuery(query, "receiverNoisePower", 1.0e-12, 1.0e-30, Double.MAX_VALUE),
                doubleQuery(query, "minimumSnr", 0.0, 0.0, Double.MAX_VALUE),
                waveform,
                intQuery(query, "radarMaxTargets", intQuery(query, "maxTargets", 16, 1, 1024), 1, 1024),
                intQuery(query, "radarMaxOcclusionRays", intQuery(query, "maxOcclusionRays", 256, 0, 65536), 0, 65536),
                intQuery(query, "adaptiveMaxDepth", 3, 0, 8),
                stringQuery(query, "sourceEntityId", null),
                doubleQuery(query, "opaqueThreshold", OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD, 0.0, 1.0),
                requestedSensorProfile(query, RadarSensorProfile.gameplayBalanced()),
                longQuery(query, "scanSequence", 0L, 0L, Long.MAX_VALUE),
                // Match the viewer search profile's elliptical beam so the clutter raster's
                // angular support and the beam range profile agree with the actual scan beam.
                Math.toRadians(3.0), Math.toRadians(4.0),
                RadarReferenceFrame.of(origin, forward, up),
                // Mode and pattern must match the controller profile the frame was actually
                // produced with, otherwise the authoritative display fields would always
                // report SRC/RASTER regardless of the requested mode.
                requestedOperatingMode(query),
                requestedScanPattern(query)
        );
    }

    private String seekerSearchJson(Map<String, String> query) {
        long startedNanos = System.nanoTime();
        String worldId = stringQuery(query, "world", "main");
        Vec3d origin = vectorQuery(query, "origin", Vec3d.ZERO);
        Vec3d forward = vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0));
        Vec3d up = vectorQuery(query, "up", new Vec3d(0.0, 1.0, 0.0));
        double halfAngle = Math.toRadians(doubleQuery(query, "fovDegrees", 70.0, 1.0, 120.0) * 0.5);
        SeekerMode mode;
        try {
            mode = SeekerMode.valueOf(stringQuery(query, "mode", "SEARCH").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            mode = SeekerMode.SEARCH;
        }
        SeekerQuery seekerQuery = new SeekerQuery(
                "debug-seeker",
                origin,
                forward,
                up,
                halfAngle,
                doubleQuery(query, "maxRange", 4800.0, 1.0, 200000.0),
                mode,
                SeekerBudget.defaults(mode),
                stringQuery(query, "lockTarget", null),
                stringQuery(query, "sourceEntityId", null),
                doubleQuery(query, "opaqueThreshold", OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD, 0.0, 1.0),
                doubleQuery(query, "noiseFloorSignal", 0.0, 0.0, Double.MAX_VALUE),
                doubleQuery(query, "minimumSnr", 0.0, 0.0, Double.MAX_VALUE)
        );
        SeekerSearchResult result = lodServer.searchSeeker(worldId, seekerQuery);
        StringBuilder builder = new StringBuilder(256 + result.contacts().size() * 192);
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"ok\":true,");
        builder.append("\"durationMs\":")
                .append(jsonNumber((System.nanoTime() - startedNanos) / 1_000_000.0)).append(',');
        builder.append("\"mode\":\"").append(mode).append("\",");
        builder.append("\"candidateCount\":").append(result.candidateCount()).append(',');
        builder.append("\"terrainComplete\":").append(result.terrainComplete()).append(',');
        builder.append("\"refinedCount\":").append(result.refinedCount()).append(',');
        builder.append("\"occlusionRaysUsed\":").append(result.occlusionRaysUsed()).append(',');
        builder.append("\"contacts\":[");
        for (int i = 0; i < result.contacts().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            SeekerContact contact = result.contacts().get(i);
            builder.append('{');
            builder.append("\"targetId\":\"").append(json(contact.targetId())).append("\",");
            builder.append("\"signalType\":\"").append(contact.signalType()).append("\",");
            builder.append("\"distance\":").append(jsonNumber(contact.distance())).append(',');
            builder.append("\"angleErrorRadians\":").append(jsonNumber(contact.angleErrorRadians())).append(',');
            // NaN angles (legacy contacts without a line of sight) serialize as null, never as
            // 0.0 — a zero would read as "dead ahead" downstream.
            builder.append("\"signedAzimuthRadians\":").append(jsonNumberOrNull(contact.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumberOrNull(contact.signedElevationRadians())).append(',');
            if (contact.lineOfSight() != null) {
                builder.append("\"lineOfSight\":[")
                        .append(jsonNumber(contact.lineOfSight().x())).append(',')
                        .append(jsonNumber(contact.lineOfSight().y())).append(',')
                        .append(jsonNumber(contact.lineOfSight().z())).append("]");
            } else {
                builder.append("\"lineOfSight\":null");
            }
            builder.append(',');
            builder.append("\"receivedThermalSignal\":").append(jsonNumber(contact.receivedThermalSignal())).append(',');
            builder.append("\"rawThermalSignal\":").append(jsonNumber(contact.rawThermalSignal())).append(',');
            builder.append("\"score\":").append(jsonNumber(contact.score())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(contact.confidence())).append(',');
            builder.append("\"ageTicks\":").append(contact.ageTicks());
            builder.append('}');
        }
        builder.append("]}");
        return builder.toString();
    }

    private static final int CLUTTER_RASTER_COLS = 96;
    private static final int CLUTTER_RASTER_ROWS = 64;
    private static final int CLUTTER_SUB_BEAMS = 4;
    private static final double CLUTTER_SAMPLE_AZIMUTH_STEP = Math.toRadians(4.0);
    private static final double CLUTTER_RASTER_HALF_ANGLE = Math.toRadians(45.0);
    private static final double CLUTTER_DECAY_HALF_LIFE_SECONDS = 8.0;
    private static final double CLUTTER_CYCLE_RETENTION = 0.4;
    private static final double CLUTTER_WRAP_JUMP_RADIANS = 0.6;
    private static final double RADAR_SWEEP_PERIOD_MS = 4000.0;
    private static final double RADAR_SWEEP_HALF_ANGLE = Math.PI / 4.0;
    private static final long RADAR_TRACK_COAST_NANOS = 5_000_000_000L;
    private final long radarSweepStartNanos = System.nanoTime();
    private final RadarTrackManager radarTrackManager = new RadarTrackManager();
    /** Per-radar hold state of the independent ship display elements (3 s by default). */
    private final Map<String, RadarTargetSpanRetention> targetSpanRetentions =
            new ConcurrentHashMap<>();
    private volatile ClutterRasterCache clutterRasterCache;

    private record ClutterRasterCache(
            String key,
            int cols,
            int rows,
            double maxRange,
            int[] cells,
            long lastDecayNanos,
            double lastAzimuth,
            double lastDelta,
            boolean reset,
            long terrainVersion
    ) {
    }

    /**
     * Ground-map terrain return driven by the beam range profile: only the cells the current
     * beam actually illuminates are peak-held this frame, every other cell decays with the
     * clutter half-life, so the terrain appears behind the sweep line and fades after it.
     */
    private synchronized ClutterRasterCache clutterRaster(
            String worldId,
            RadarQuery query,
            RadarQueryResult result,
            Vec3d viewForward,
            double sectorAzimuth
    ) {
        // The cache identity must not contain the radar position. Quantizing the origin into
        // 25 m buckets threw the whole raster away every time the platform crossed a bucket
        // edge, so a moving radar showed clutter for a few frames and then lost it instantly,
        // while a stationary radar kept a smooth decay. Position changes now only invalidate
        // through the normal per-cell decay and re-illumination, exactly like standing still.
        String key = worldId + '|' + Math.round(query.maxRange());
        ClutterRasterCache cached = clutterRasterCache;
        boolean reset = cached == null || !cached.key().equals(key)
                || cached.terrainVersion() != result.terrainVersion();
        if (cached != null && !cached.key().equals(key)) {
            cached = null;
        }
        int[] cells = cached != null
                ? cached.cells().clone()
                : new int[CLUTTER_RASTER_COLS * CLUTTER_RASTER_ROWS];
        long nowNanos = System.nanoTime();
        double previousAzimuth = cached != null ? cached.lastAzimuth() : Double.NaN;
        double previousDelta = cached != null ? cached.lastDelta() : 0.0;
        double azimuthDelta = Double.isFinite(sectorAzimuth) && Double.isFinite(previousAzimuth)
                ? sectorAzimuth - previousAzimuth
                : 0.0;
        boolean sweepWrapped = Math.abs(azimuthDelta) > CLUTTER_WRAP_JUMP_RADIANS;
        double elapsedSeconds = cached == null
                ? 0.0
                : Math.max(0.0, (nowNanos - cached.lastDecayNanos()) * 1.0e-9);
        double decayFactor = Math.pow(0.5, elapsedSeconds / CLUTTER_DECAY_HALF_LIFE_SECONDS);
        for (int index = 0; index < cells.length; index++) {
            if (cells[index] <= 0) {
                continue;
            }
            if (sweepWrapped) {
                cells[index] = (int) (cells[index] * CLUTTER_CYCLE_RETENTION);
                continue;
            }
            if (elapsedSeconds <= 0.0) {
                continue;
            }
            int decayed = (int) (cells[index] * decayFactor);
            cells[index] = Math.max(0, decayed);
        }
        // The beam range profile is the physical transmit -> clutter return -> receive chain:
        // rays fired along the current beam footprint come back with the first surface hit's
        // received power, so the ground map fills only where the beam has actually swept.
        double noisePower = query.receiverNoisePower()
                * query.sensorProfile().receiverNoiseMultiplier();
        double azimuthSupport = Math.max(
                CLUTTER_SAMPLE_AZIMUTH_STEP,
                2.0 * query.beamAzHalfWidthRadians() / CLUTTER_SUB_BEAMS
        );
        double rangeSupport = Math.max(
                query.maxRange() / CLUTTER_RASTER_ROWS,
                query.sensorProfile().rangeResolutionMeters()
        );
        java.util.List<RadarSignalRasterizer.Sample> signalSamples =
                new java.util.ArrayList<>(result.beamRangeProfile().size());
        for (RadarQueryResult.BeamRangeSample sample : result.beamRangeProfile()) {
            // Ships and other physical entities are targets, not terrain clutter: they must
            // stay out of the ground map, otherwise a vessel the beam swept would be pinned
            // to the raster forever (peak-held again every scan period).
            if (sample.occluderType() != OccluderType.TERRAIN) {
                continue;
            }
            double azimuth = Double.isFinite(sectorAzimuth)
                    ? sectorAzimuth + sample.azimuthRadians()
                    : sample.azimuthRadians();
            if (azimuth < -CLUTTER_RASTER_HALF_ANGLE - azimuthSupport
                    || azimuth > CLUTTER_RASTER_HALF_ANGLE + azimuthSupport) {
                continue;
            }
            double snr = sample.receivedPower() / Math.max(1.0e-30, noisePower);
            signalSamples.add(new RadarSignalRasterizer.Sample(
                    azimuth, sample.rangeMeters(), snr, azimuthSupport, rangeSupport
            ));
        }
        RadarSignalRasterizer.Raster reconstructed = RadarSignalRasterizer.reconstruct(
                CLUTTER_RASTER_COLS,
                CLUTTER_RASTER_ROWS,
                CLUTTER_RASTER_HALF_ANGLE,
                query.maxRange(),
                signalSamples
        );
        int[] reconstructedCells = reconstructed.intensities();
        for (int column = 0; column < CLUTTER_RASTER_COLS; column++) {
            for (int row = 0; row < CLUTTER_RASTER_ROWS; row++) {
                int index = column * CLUTTER_RASTER_ROWS + row;
                if (reconstructed.coverageAt(column, row) > 1.0e-9) {
                    cells[index] = Math.max(cells[index], reconstructedCells[index]);
                }
            }
        }
        ClutterRasterCache next = new ClutterRasterCache(
                key, CLUTTER_RASTER_COLS, CLUTTER_RASTER_ROWS, query.maxRange(), cells, nowNanos,
                Double.isFinite(sectorAzimuth) ? sectorAzimuth : previousAzimuth,
                azimuthDelta != 0.0 ? azimuthDelta : previousDelta,
                reset,
                result.terrainVersion()
        );
        clutterRasterCache = next;
        return new ClutterRasterCache(
                next.key(), next.cols(), next.rows(), next.maxRange(), cells.clone(),
                next.lastDecayNanos(), next.lastAzimuth(), next.lastDelta(), reset,
                next.terrainVersion()
        );
    }

    private double serverSweepAzimuth() {
        double elapsedMs = (System.nanoTime() - radarSweepStartNanos) / 1_000_000.0;
        double phase = (elapsedMs % RADAR_SWEEP_PERIOD_MS) / RADAR_SWEEP_PERIOD_MS;
        return (phase * 2.0 - 1.0) * RADAR_SWEEP_HALF_ANGLE;
    }

    private double effectiveSweepAzimuth(Map<String, String> query) {
        double overrideAzimuth = doubleQuery(query, "sweepAzimuth", Double.NaN, -Math.PI, Math.PI);
        return Double.isFinite(overrideAzimuth) ? overrideAzimuth : serverSweepAzimuth();
    }

    private static Vec3d rasterNormalize(Vec3d value, Vec3d fallback) {
        double length = Math.sqrt(
                value.x() * value.x() + value.y() * value.y() + value.z() * value.z()
        );
        return length <= 1.0e-9
                ? fallback
                : new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }

    private String radarResultJson(
            String worldId,
            RadarQuery query,
            RadarQueryResult result,
            long startedNanos,
            Vec3d viewForward,
            double sectorAzimuth
    ) {
        return radarResultJson(
                worldId, query, result, startedNanos, viewForward,
                sectorAzimuth, 0.0, null, List.of(), true
        );
    }

    private String radarResultJson(
            String worldId,
            RadarQuery query,
            RadarQueryResult result,
            long startedNanos,
            Vec3d viewForward,
            double sectorAzimuth,
            double sectorElevation,
            java.util.List<RadarTrack> suppliedTracks
    ) {
        return radarResultJson(
                worldId, query, result, startedNanos, viewForward,
                sectorAzimuth, sectorElevation, suppliedTracks, List.of(), true
        );
    }

    private String radarResultJson(
            String worldId,
            RadarQuery query,
            RadarQueryResult result,
            long startedNanos,
            Vec3d viewForward,
            double sectorAzimuth,
            double sectorElevation,
            java.util.List<RadarTrack> suppliedTracks,
            List<SearchRadarFrame.PersistentCellView> persistentField,
            boolean frameUpdated
    ) {
        return radarResultJson(
                worldId, query, result, startedNanos, viewForward,
                sectorAzimuth, sectorElevation, suppliedTracks, persistentField,
                frameUpdated, null
        );
    }

    /**
     * @param suppliedSpans display spans already projected by the search controller; when
     *                      null the web layer projects the result itself
     */
    private String radarResultJson(
            String worldId,
            RadarQuery query,
            RadarQueryResult result,
            long startedNanos,
            Vec3d viewForward,
            double sectorAzimuth,
            double sectorElevation,
            java.util.List<RadarTrack> suppliedTracks,
            List<SearchRadarFrame.PersistentCellView> persistentField,
            boolean frameUpdated,
            List<RadarTargetSpan> suppliedSpans
    ) {
        ClutterRasterCache raster = clutterRaster(
                worldId, query, result, viewForward, sectorAzimuth
        );
        java.util.List<RadarTrack> tracks = suppliedTracks != null
                ? java.util.List.copyOf(suppliedTracks)
                : radarTrackManager.update(
                        worldId + ':' + result.radarId(), System.nanoTime(), sectorAzimuth,
                        result, RADAR_TRACK_COAST_NANOS,
                        0.0, 0.0, webTrackGate(query)
                );
        StringBuilder builder = new StringBuilder(512 + result.echoes().size() * 320);
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"ok\":true,");
        builder.append("\"durationMs\":")
                .append(jsonNumber((System.nanoTime() - startedNanos) / 1_000_000.0)).append(',');
        builder.append("\"radarId\":\"").append(json(result.radarId())).append("\",");
        builder.append("\"operatingMode\":\"").append(query.operatingMode()).append("\",");
        builder.append("\"scanPattern\":\"").append(query.scanPattern()).append("\",");
        builder.append("\"pulseMode\":\"").append(query.sensorProfile().pulseMode()).append("\",");
        builder.append("\"candidateCount\":").append(result.candidateCount()).append(',');
        builder.append("\"targetsEvaluated\":").append(result.targetsEvaluated()).append(',');
        builder.append("\"occlusionRaysUsed\":").append(result.occlusionRaysUsed()).append(',');
        builder.append("\"visibilityCacheHits\":").append(result.visibilityCacheHits()).append(',');
        builder.append("\"worldVersion\":").append(result.worldVersion()).append(',');
        builder.append("\"terrainVersion\":").append(result.terrainVersion()).append(',');
        builder.append("\"dynamicVersion\":").append(result.dynamicVersion()).append(',');
        builder.append("\"radarVersion\":").append(result.radarVersion()).append(',');
        builder.append("\"sweepAzimuthRadians\":").append(jsonNumber(sectorAzimuth)).append(',');
        builder.append("\"sweepElevationRadians\":").append(jsonNumber(sectorElevation)).append(',');
        builder.append("\"beamAzimuthHalfWidthRadians\":").append(jsonNumber(query.beamAzHalfWidthRadians())).append(',');
        builder.append("\"beamElevationHalfWidthRadians\":").append(jsonNumber(query.beamElHalfWidthRadians())).append(',');
        appendRadarDisplayGrid(builder, query);
        builder.append(',');
        builder.append("\"echoes\":[");
        for (int i = 0; i < result.echoes().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarEcho echo = result.echoes().get(i);
            builder.append('{');
            builder.append("\"targetId\":\"").append(json(echo.targetId())).append("\",");
            builder.append("\"geometricRange\":").append(jsonNumber(echo.geometricRange())).append(',');
            builder.append("\"measuredRange\":").append(jsonNumber(echo.measuredRange())).append(',');
            builder.append("\"angleErrorRadians\":").append(jsonNumber(echo.angleErrorRadians())).append(',');
            builder.append("\"radialVelocity\":").append(jsonNumber(echo.radialVelocity())).append(',');
            builder.append("\"dopplerHz\":").append(jsonNumber(echo.dopplerHz())).append(',');
            builder.append("\"effectiveCrossSection\":").append(jsonNumber(echo.effectiveCrossSection())).append(',');
            builder.append("\"visibleFraction\":").append(jsonNumber(echo.visibleFraction())).append(',');
            builder.append("\"receivedPower\":").append(jsonNumber(echo.receivedPower())).append(',');
            builder.append("\"directPower\":").append(jsonNumber(echo.directPower())).append(',');
            builder.append("\"reflectedPower\":").append(jsonNumber(echo.reflectedPower())).append(',');
            builder.append("\"reflectedRange\":").append(jsonNumber(echo.reflectedRange())).append(',');
            builder.append("\"reflectionOrder\":").append(echo.reflectionOrder()).append(',');
            builder.append("\"snr\":").append(jsonNumber(echo.snr())).append(',');
            builder.append("\"roundTripSeconds\":").append(jsonNumber(echo.roundTripSeconds())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(echo.confidence())).append(',');
            builder.append("\"occlusionRaysUsed\":").append(echo.occlusionRaysUsed()).append(',');
            builder.append("\"decoy\":").append(echo.decoy()).append(',');
            builder.append("\"masked\":").append(echo.clutterMasked()).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumber(echo.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumber(echo.signedElevationRadians())).append(',');
            appendRadarExtentCells(builder, echo);
            builder.append(',');
            appendRadarAttributesJson(builder, echo.attributes());
            builder.append(",\"jammingPower\":").append(jsonNumber(echo.jammingPower())).append(',');
            builder.append("\"jammed\":").append(echo.jammed()).append(',');
            builder.append("\"rangeGatePullMeters\":")
                    .append(jsonNumber(echo.rangeGatePullMeters())).append(',');
            builder.append("\"velocityGatePullMetersPerSecond\":")
                    .append(jsonNumber(echo.velocityGatePullMetersPerSecond()));
            builder.append('}');
        }
        builder.append("],\"detections\":[");
        for (int i = 0; i < result.detections().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarDetection detection = result.detections().get(i);
            builder.append('{');
            builder.append("\"detectionId\":\"").append(json(detection.detectionId())).append("\",");
            builder.append("\"sourceId\":");
            if (detection.sourceId() == null) {
                builder.append("null,");
            } else {
                builder.append('"').append(json(detection.sourceId())).append("\",");
            }
            builder.append("\"kind\":\"").append(detection.kind()).append("\",");
            builder.append("\"rangeBin\":").append(detection.rangeBin()).append(',');
            builder.append("\"dopplerBin\":").append(detection.dopplerBin()).append(',');
            builder.append("\"measuredRange\":").append(jsonNumber(detection.measuredRange())).append(',');
            builder.append("\"radialVelocity\":").append(jsonNumber(detection.radialVelocity())).append(',');
            builder.append("\"receivedPower\":").append(jsonNumber(detection.receivedPower())).append(',');
            builder.append("\"snr\":").append(jsonNumber(detection.snr())).append(',');
            builder.append("\"angleErrorRadians\":").append(jsonNumber(detection.angleErrorRadians())).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumber(detection.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumber(detection.signedElevationRadians())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(detection.confidence())).append(',');
            appendRadarAttributesJson(builder, detection.attributes());
            builder.append(",\"jammingPower\":").append(jsonNumber(detection.jammingPower())).append(',');
            builder.append("\"jammed\":").append(detection.jammed()).append(',');
            builder.append("\"rangeGatePullMeters\":")
                    .append(jsonNumber(detection.rangeGatePullMeters())).append(',');
            builder.append("\"velocityGatePullMetersPerSecond\":")
                    .append(jsonNumber(detection.velocityGatePullMetersPerSecond()));
            builder.append('}');
        }
        builder.append("],\"instantaneousField\":[");
        double displayAzimuthOffset = suppliedTracks != null ? 0.0 : sectorAzimuth;
        double displayElevationOffset = suppliedTracks != null ? 0.0 : sectorElevation;
        appendRadarInstantaneousField(
                builder, query, result, displayAzimuthOffset, displayElevationOffset
        );
        builder.append("],\"targetField\":[");
        appendRadarTargetField(builder, suppliedSpans != null
                ? radarDisplayTargets(result.radarId(), suppliedSpans)
                : radarDisplayTargets(
                        query, result, displayAzimuthOffset, displayElevationOffset
                ));
        builder.append("],\"tracks\":[");
        for (int i = 0; i < tracks.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarTrack track = tracks.get(i);
            builder.append('{');
            builder.append("\"targetId\":\"").append(json(track.targetId())).append("\",");
            builder.append("\"kind\":\"").append(track.kind()).append("\",");
            builder.append("\"measuredRange\":").append(jsonNumber(track.measuredRange())).append(',');
            builder.append("\"radialVelocity\":").append(jsonNumber(track.radialVelocity())).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumber(track.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumber(track.signedElevationRadians())).append(',');
            builder.append("\"snr\":").append(jsonNumber(track.snr())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(track.confidence())).append(',');
            builder.append("\"ageNanos\":").append(track.ageNanos()).append(',');
            builder.append("\"coasting\":").append(track.coasting()).append(',');
            appendRadarAttributesJson(builder, track.attributes());
            builder.append('}');
        }
        builder.append("],\"rangeProfile\":[");
        java.util.List<RadarQueryResult.BeamRangeSample> rangeProfile = result.beamRangeProfile();
        for (int i = 0; i < rangeProfile.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarQueryResult.BeamRangeSample sample = rangeProfile.get(i);
            builder.append('{');
            builder.append("\"azimuthRadians\":").append(jsonNumber(sample.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":").append(jsonNumber(sample.elevationRadians())).append(',');
            builder.append("\"rangeMeters\":").append(jsonNumber(sample.rangeMeters())).append(',');
            builder.append("\"rangeBin\":").append(sample.rangeBin()).append(',');
            builder.append("\"receivedPower\":").append(jsonNumber(sample.receivedPower())).append(',');
            builder.append("\"occluderType\":\"").append(sample.occluderType()).append("\",");
            builder.append("\"occluderId\":");
            appendNullableString(builder, sample.occluderId());
            builder.append('}');
        }
        builder.append("],\"persistentField\":[");
        for (int i = 0; i < persistentField.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            SearchRadarFrame.PersistentCellView cell = persistentField.get(i);
            builder.append('{');
            builder.append("\"azimuthRadians\":").append(jsonNumber(cell.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":").append(jsonNumber(cell.elevationRadians())).append(',');
            builder.append("\"rangeMeters\":").append(jsonNumber(cell.rangeMeters())).append(',');
            builder.append("\"power\":").append(jsonNumber(cell.power())).append(',');
            builder.append("\"ageMs\":").append(jsonNumber(cell.ageMs()));
            builder.append('}');
        }
        builder.append("],\"quality\":");
        appendMeasurementQuality(builder, result.quality());
        builder.append(",\"updated\":").append(frameUpdated);
        builder.append(",\"sectorAzimuth\":").append(
                Double.isFinite(sectorAzimuth) ? jsonNumber(sectorAzimuth) : "null");
        builder.append(",\"receiverNoisePower\":").append(jsonNumber(effectiveNoisePower(query))).append(',');
        builder.append("\"rangeResolutionMeters\":").append(jsonNumber(rangeResolutionMeters(query))).append(',');
        builder.append("\"timestampNanos\":").append(startedNanos).append(',');
        appendClutterAuthority(builder, raster);
        builder.append('}');
        return builder.toString();
    }

    private static RadarTrackManager.TrackGate webTrackGate(RadarQuery query) {
        double rangeResolution = rangeResolutionMeters(query);
        return new RadarTrackManager.TrackGate(
                RadarPpiField.cellAzimuthWidthRadians(query.beamAzHalfWidthRadians()),
                RadarPpiField.cellElevationWidthRadians(query.beamElHalfWidthRadians()),
                Double.isFinite(rangeResolution) && rangeResolution > 0.0
                        ? rangeResolution
                        : Double.POSITIVE_INFINITY
        );
    }

    /**
     * Sensor payload shared by every radar API (search, fire-control, active seeker): echoes,
     * detections, authoritative instantaneous/PPI fields, raw range profile, quality, scan
     * state, receiver values and the exact encoded clutter field plus verification signature.
     * Callers append their own leading fields and the outer braces.
     */
    private void appendCommonSensorPayload(
            StringBuilder builder,
            String worldId,
            RadarQuery query,
            RadarQueryResult result,
            long startedNanos,
            Vec3d viewForward,
            double sectorAzimuth,
            double sectorElevation,
            java.util.List<RadarTrack> tracks,
            List<SearchRadarFrame.PersistentCellView> persistentField,
            boolean frameUpdated,
            ClutterRasterCache raster
    ) {
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"durationMs\":")
                .append(jsonNumber((System.nanoTime() - startedNanos) / 1_000_000.0)).append(',');
        builder.append("\"radarId\":\"").append(json(result.radarId())).append("\",");
        builder.append("\"operatingMode\":\"").append(query.operatingMode()).append("\",");
        builder.append("\"scanPattern\":\"").append(query.scanPattern()).append("\",");
        builder.append("\"pulseMode\":\"").append(query.sensorProfile().pulseMode()).append("\",");
        builder.append("\"candidateCount\":").append(result.candidateCount()).append(',');
        builder.append("\"targetsEvaluated\":").append(result.targetsEvaluated()).append(',');
        builder.append("\"occlusionRaysUsed\":").append(result.occlusionRaysUsed()).append(',');
        builder.append("\"visibilityCacheHits\":").append(result.visibilityCacheHits()).append(',');
        builder.append("\"worldVersion\":").append(result.worldVersion()).append(',');
        builder.append("\"terrainVersion\":").append(result.terrainVersion()).append(',');
        builder.append("\"dynamicVersion\":").append(result.dynamicVersion()).append(',');
        builder.append("\"radarVersion\":").append(result.radarVersion()).append(',');
        builder.append("\"sweepAzimuthRadians\":").append(jsonNumber(sectorAzimuth)).append(',');
        builder.append("\"sweepElevationRadians\":").append(jsonNumber(sectorElevation)).append(',');
        builder.append("\"beamAzimuthHalfWidthRadians\":").append(jsonNumber(query.beamAzHalfWidthRadians())).append(',');
        builder.append("\"beamElevationHalfWidthRadians\":").append(jsonNumber(query.beamElHalfWidthRadians())).append(',');
        appendRadarDisplayGrid(builder, query);
        builder.append(',');
        builder.append("\"echoes\":[");
        for (int i = 0; i < result.echoes().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarEcho echo = result.echoes().get(i);
            builder.append('{');
            builder.append("\"targetId\":\"").append(json(echo.targetId())).append("\",");
            builder.append("\"geometricRange\":").append(jsonNumber(echo.geometricRange())).append(',');
            builder.append("\"measuredRange\":").append(jsonNumber(echo.measuredRange())).append(',');
            builder.append("\"angleErrorRadians\":").append(jsonNumber(echo.angleErrorRadians())).append(',');
            builder.append("\"radialVelocity\":").append(jsonNumber(echo.radialVelocity())).append(',');
            builder.append("\"dopplerHz\":").append(jsonNumber(echo.dopplerHz())).append(',');
            builder.append("\"effectiveCrossSection\":").append(jsonNumber(echo.effectiveCrossSection())).append(',');
            builder.append("\"visibleFraction\":").append(jsonNumber(echo.visibleFraction())).append(',');
            builder.append("\"receivedPower\":").append(jsonNumber(echo.receivedPower())).append(',');
            builder.append("\"directPower\":").append(jsonNumber(echo.directPower())).append(',');
            builder.append("\"reflectedPower\":").append(jsonNumber(echo.reflectedPower())).append(',');
            builder.append("\"reflectedRange\":").append(jsonNumber(echo.reflectedRange())).append(',');
            builder.append("\"reflectionOrder\":").append(echo.reflectionOrder()).append(',');
            builder.append("\"snr\":").append(jsonNumber(echo.snr())).append(',');
            builder.append("\"roundTripSeconds\":").append(jsonNumber(echo.roundTripSeconds())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(echo.confidence())).append(',');
            builder.append("\"occlusionRaysUsed\":").append(echo.occlusionRaysUsed()).append(',');
            builder.append("\"decoy\":").append(echo.decoy()).append(',');
            builder.append("\"masked\":").append(echo.clutterMasked()).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumber(echo.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumber(echo.signedElevationRadians())).append(',');
            appendRadarExtentCells(builder, echo);
            builder.append(',');
            appendRadarAttributesJson(builder, echo.attributes());
            builder.append(",\"jammingPower\":").append(jsonNumber(echo.jammingPower())).append(',');
            builder.append("\"jammed\":").append(echo.jammed()).append(',');
            builder.append("\"rangeGatePullMeters\":")
                    .append(jsonNumber(echo.rangeGatePullMeters())).append(',');
            builder.append("\"velocityGatePullMetersPerSecond\":")
                    .append(jsonNumber(echo.velocityGatePullMetersPerSecond()));
            builder.append('}');
        }
        builder.append("],\"detections\":[");
        for (int i = 0; i < result.detections().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarDetection detection = result.detections().get(i);
            builder.append('{');
            builder.append("\"detectionId\":\"").append(json(detection.detectionId())).append("\",");
            builder.append("\"sourceId\":");
            if (detection.sourceId() == null) {
                builder.append("null,");
            } else {
                builder.append('"').append(json(detection.sourceId())).append("\",");
            }
            builder.append("\"kind\":\"").append(detection.kind()).append("\",");
            builder.append("\"rangeBin\":").append(detection.rangeBin()).append(',');
            builder.append("\"dopplerBin\":").append(detection.dopplerBin()).append(',');
            builder.append("\"measuredRange\":").append(jsonNumber(detection.measuredRange())).append(',');
            builder.append("\"radialVelocity\":").append(jsonNumber(detection.radialVelocity())).append(',');
            builder.append("\"receivedPower\":").append(jsonNumber(detection.receivedPower())).append(',');
            builder.append("\"snr\":").append(jsonNumber(detection.snr())).append(',');
            builder.append("\"angleErrorRadians\":").append(jsonNumber(detection.angleErrorRadians())).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumber(detection.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumber(detection.signedElevationRadians())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(detection.confidence())).append(',');
            appendRadarAttributesJson(builder, detection.attributes());
            builder.append(",\"jammingPower\":").append(jsonNumber(detection.jammingPower())).append(',');
            builder.append("\"jammed\":").append(detection.jammed()).append(',');
            builder.append("\"rangeGatePullMeters\":")
                    .append(jsonNumber(detection.rangeGatePullMeters())).append(',');
            builder.append("\"velocityGatePullMetersPerSecond\":")
                    .append(jsonNumber(detection.velocityGatePullMetersPerSecond()));
            builder.append('}');
        }
        builder.append("],\"instantaneousField\":[");
        appendRadarInstantaneousField(builder, query, result, sectorAzimuth, sectorElevation);
        builder.append("],\"targetField\":[");
        appendRadarTargetField(builder, radarDisplayTargets(
                query, result, sectorAzimuth, sectorElevation
        ));
        builder.append("],\"tracks\":[");
        for (int i = 0; i < tracks.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarTrack track = tracks.get(i);
            builder.append('{');
            builder.append("\"targetId\":\"").append(json(track.targetId())).append("\",");
            builder.append("\"kind\":\"").append(track.kind()).append("\",");
            builder.append("\"measuredRange\":").append(jsonNumber(track.measuredRange())).append(',');
            builder.append("\"radialVelocity\":").append(jsonNumber(track.radialVelocity())).append(',');
            builder.append("\"signedAzimuthRadians\":").append(jsonNumber(track.signedAzimuthRadians())).append(',');
            builder.append("\"signedElevationRadians\":").append(jsonNumber(track.signedElevationRadians())).append(',');
            builder.append("\"snr\":").append(jsonNumber(track.snr())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(track.confidence())).append(',');
            builder.append("\"ageNanos\":").append(track.ageNanos()).append(',');
            builder.append("\"coasting\":").append(track.coasting()).append(',');
            appendRadarAttributesJson(builder, track.attributes());
            builder.append('}');
        }
        builder.append("],\"rangeProfile\":[");
        java.util.List<RadarQueryResult.BeamRangeSample> rangeProfile = result.beamRangeProfile();
        for (int i = 0; i < rangeProfile.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarQueryResult.BeamRangeSample sample = rangeProfile.get(i);
            builder.append('{');
            builder.append("\"azimuthRadians\":").append(jsonNumber(sample.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":").append(jsonNumber(sample.elevationRadians())).append(',');
            builder.append("\"rangeMeters\":").append(jsonNumber(sample.rangeMeters())).append(',');
            builder.append("\"rangeBin\":").append(sample.rangeBin()).append(',');
            builder.append("\"receivedPower\":").append(jsonNumber(sample.receivedPower())).append(',');
            builder.append("\"occluderType\":\"").append(sample.occluderType()).append("\",");
            builder.append("\"occluderId\":");
            appendNullableString(builder, sample.occluderId());
            builder.append('}');
        }
        builder.append("],\"persistentField\":[");
        for (int i = 0; i < persistentField.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            SearchRadarFrame.PersistentCellView cell = persistentField.get(i);
            builder.append('{');
            builder.append("\"azimuthRadians\":").append(jsonNumber(cell.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":").append(jsonNumber(cell.elevationRadians())).append(',');
            builder.append("\"rangeMeters\":").append(jsonNumber(cell.rangeMeters())).append(',');
            builder.append("\"power\":").append(jsonNumber(cell.power())).append(',');
            builder.append("\"ageMs\":").append(jsonNumber(cell.ageMs()));
            builder.append('}');
        }
        builder.append("],\"quality\":");
        appendMeasurementQuality(builder, result.quality());
        builder.append(",\"updated\":").append(frameUpdated);
        builder.append(",\"sectorAzimuth\":").append(
                Double.isFinite(sectorAzimuth) ? jsonNumber(sectorAzimuth) : "null");
        builder.append(",\"receiverNoisePower\":").append(jsonNumber(effectiveNoisePower(query))).append(',');
        builder.append("\"rangeResolutionMeters\":").append(jsonNumber(rangeResolutionMeters(query))).append(',');
        builder.append("\"timestampNanos\":").append(startedNanos).append(',');
        appendClutterAuthority(builder, raster);
    }

    /** Raw receiver noise power used for consistent backend-power-to-light mapping. */
    private static double effectiveNoisePower(RadarQuery query) {
        return query.receiverNoisePower() * query.sensorProfile().receiverNoiseMultiplier();
    }

    /** Raw range resolution (m) of the sensor processing profile; NaN when not modeled. */
    private static double rangeResolutionMeters(RadarQuery query) {
        double value = query.sensorProfile().rangeResolutionMeters();
        return Double.isFinite(value) && value > 0.0 ? value : Double.NaN;
    }

    /** Cell geometry shared by instantaneous and persistent web-display fields. */
    private static void appendRadarDisplayGrid(StringBuilder builder, RadarQuery query) {
        builder.append("\"displayGrid\":{");
        builder.append("\"azimuthCellWidthRadians\":").append(jsonNumber(
                RadarPpiField.cellAzimuthWidthRadians(query.beamAzHalfWidthRadians())
        )).append(',');
        builder.append("\"elevationCellWidthRadians\":").append(jsonNumber(
                RadarPpiField.cellElevationWidthRadians(query.beamElHalfWidthRadians())
        )).append(',');
        builder.append("\"rangeCellWidthMeters\":")
                .append(jsonNumber(rangeResolutionMeters(query)));
        builder.append('}');
    }

    private static void appendRadarHandoffJson(StringBuilder builder, RadarTrackHandoff handoff) {
        if (handoff == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"targetId\":\"").append(json(handoff.targetId())).append("\",");
        builder.append("\"sourceRadarId\":");
        appendNullableString(builder, handoff.sourceRadarId());
        builder.append(",\"targetRadarId\":");
        appendNullableString(builder, handoff.targetRadarId());
        builder.append(",\"status\":\"").append(handoff.status()).append("\",");
        builder.append("\"timestampNanos\":").append(handoff.timestampNanos()).append(',');
        builder.append("\"continuityConfirmed\":").append(handoff.continuityConfirmed());
        builder.append('}');
    }

    /**
     * Authoritative clutter field and verification digest. Debug clients decode the exact
     * server raster instead of maintaining a JavaScript port of its reconstruction/decay
     * algorithm, so later radar changes cannot silently drift away from the displayed image.
     */
    private static void appendClutterAuthority(StringBuilder builder, ClutterRasterCache raster) {
        int[] cells = raster.cells();
        byte[] encodedCells = new byte[cells.length];
        for (int index = 0; index < cells.length; index++) {
            encodedCells[index] = (byte) Math.max(0, Math.min(255, cells[index]));
        }
        builder.append("\"clutterField\":{");
        builder.append("\"columns\":").append(raster.cols()).append(',');
        builder.append("\"rows\":").append(raster.rows()).append(',');
        builder.append("\"halfAngleRadians\":")
                .append(jsonNumber(CLUTTER_RASTER_HALF_ANGLE)).append(',');
        builder.append("\"maxRangeMeters\":")
                .append(jsonNumber(raster.maxRange())).append(',');
        builder.append("\"encoding\":\"u8-base64-column-major-near-to-far\",");
        builder.append("\"dataBase64\":\"")
                .append(Base64.getEncoder().encodeToString(encodedCells)).append("\"},");
        builder.append("\"clutterReset\":").append(raster.reset()).append(',');
        builder.append("\"clutterSignature\":{");
        int nonZero = 0;
        int max = 0;
        long sum = 0;
        int crc = 0xffffffff;
        for (byte encodedCell : encodedCells) {
            int value = Byte.toUnsignedInt(encodedCell);
            if (value > 0) {
                nonZero++;
            }
            if (value > max) {
                max = value;
            }
            sum += value;
            crc ^= value;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
            }
        }
        builder.append("\"nonZero\":").append(nonZero).append(',');
        builder.append("\"max\":").append(max).append(',');
        builder.append("\"sum\":").append(sum).append(',');
        builder.append("\"crc\":").append(Integer.toUnsignedLong(crc ^ 0xffffffff));
        builder.append('}');
    }

    private static void appendMeasurementQuality(
            StringBuilder builder,
            SensorMeasurementQuality quality
    ) {
        builder.append('{');
        builder.append("\"terrainComplete\":").append(quality.terrainComplete()).append(',');
        builder.append("\"budgetExhausted\":").append(quality.budgetExhausted()).append(',');
        builder.append("\"sampledCoverage\":").append(jsonNumber(quality.sampledCoverage())).append(',');
        builder.append("\"confidence\":").append(jsonNumber(quality.confidence())).append(',');
        builder.append("\"raysUsed\":").append(quality.raysUsed()).append(',');
        builder.append("\"rayLimit\":").append(quality.rayLimit());
        builder.append('}');
    }

    private static void appendSensorTiming(StringBuilder builder, SensorFrameTiming timing) {
        builder.append('{');
        builder.append("\"captureNanos\":").append(timing.captureNanos()).append(',');
        builder.append("\"indexBuildMs\":").append(jsonNumber(timing.indexBuildNanos() / 1_000_000.0)).append(',');
        builder.append("\"radarMs\":").append(jsonNumber(timing.radarNanos() / 1_000_000.0)).append(',');
        builder.append("\"infraredMs\":").append(jsonNumber(timing.infraredNanos() / 1_000_000.0)).append(',');
        builder.append("\"fullChainMs\":").append(jsonNumber(timing.fullChainNanos() / 1_000_000.0));
        builder.append('}');
    }

    private byte[] terrainTileBinary(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        int tileX = intQuery(query, "x", 0, -16_000_000, 16_000_000);
        int tileZ = intQuery(query, "z", 0, -16_000_000, 16_000_000);
        int lodLevel = intQuery(query, "lod", TerrainTileService.LOD_STEPS.length - 1,
                0, TerrainTileService.LOD_STEPS.length - 1);
        return terrainTiles.tile(worldId, tileX, tileZ, lodLevel);
    }

    private static boolean cellContributesTerrainOcclusion(LodTerrainCell cell, double opaqueThreshold) {
        if (!cell.isRenderable() || cell.subcellMask() == 0) {
            return false;
        }
        if (cell.type() == LodTerrainCell.Type.SURFACE
                || cell.type() == LodTerrainCell.Type.PARTIAL
                || cell.type() == LodTerrainCell.Type.FLUID) {
            return true;
        }
        return cell.opaqueRatio() >= opaqueThreshold;
    }

    private static int visualStepCells(int gridX, int gridZ, double terrainX, double terrainZ) {
        double centerX = gridX * 4.0 + 2.0;
        double centerZ = gridZ * 4.0 + 2.0;
        double distance = Math.max(Math.abs(centerX - terrainX), Math.abs(centerZ - terrainZ));
        if (distance <= 5.0 * 16.0) {
            return 1;
        }
        if (distance <= 32.0 * 16.0) {
            return 4;
        }
        if (distance <= 128.0 * 16.0) {
            return 16;
        }
        if (distance <= 512.0 * 16.0) {
            return 64;
        }
        return 256;
    }

    private static List<VisualBox> mergeVisualBoxes(Iterable<VisualBoxAccumulator> accumulators, int maxBoxes) {
        Map<VisualRunKey, List<VisualBoxAccumulator>> byColumn = new LinkedHashMap<>();
        for (VisualBoxAccumulator accumulator : accumulators) {
            byColumn.computeIfAbsent(new VisualRunKey(
                    accumulator.key().step(),
                    accumulator.key().boxX(),
                    accumulator.key().boxZ(),
                    accumulator.key().type()
            ), ignored -> new ArrayList<>()).add(accumulator);
        }
        List<VisualBox> boxes = new ArrayList<>();
        for (List<VisualBoxAccumulator> column : byColumn.values()) {
            column.sort(java.util.Comparator.comparingInt(value -> value.key().boxY()));
            VisualBoxAccumulator runStart = null;
            VisualBoxAccumulator previous = null;
            for (VisualBoxAccumulator current : column) {
                if (runStart == null) {
                    runStart = current;
                    previous = current;
                    continue;
                }
                if (current.key().boxY() == previous.key().boxY() + 1) {
                    previous = current;
                    continue;
                }
                boxes.add(visualBox(runStart, previous));
                if (boxes.size() >= maxBoxes) {
                    return boxes;
                }
                runStart = current;
                previous = current;
            }
            if (runStart != null) {
                boxes.add(visualBox(runStart, previous));
                if (boxes.size() >= maxBoxes) {
                    return boxes;
                }
            }
        }
        return boxes;
    }

    private static VisualBox visualBox(VisualBoxAccumulator start, VisualBoxAccumulator end) {
        VisualBoxKey key = start.key();
        int stepBlocks = key.step() * LodTerrainChunk.DEFAULT_CELL_SIZE;
        return new VisualBox(
                key.boxX() * (double) stepBlocks,
                start.key().boxY() * (double) LodTerrainChunk.DEFAULT_CELL_SIZE,
                key.boxZ() * (double) stepBlocks,
                (key.boxX() + 1) * (double) stepBlocks,
                (end.key().boxY() + 1) * (double) LodTerrainChunk.DEFAULT_CELL_SIZE,
                (key.boxZ() + 1) * (double) stepBlocks,
                key.type()
        );
    }

    private static int estimateTerrainBinarySize(List<LodTerrainChunk> chunks) {
        long size = 20L;
        for (LodTerrainChunk chunk : chunks) {
            size += 20L + (long) chunk.cells().size() * 5L;
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(32L, size));
    }

    private static void writeTerrainCellBinary(DataOutputStream output, LodTerrainCell cell) throws IOException {
        int localPacked = (cell.localCellX() & 0x3) | ((cell.localCellZ() & 0x3) << 2);
        int cellY = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, cell.cellY()));
        output.writeByte(localPacked);
        output.writeShort(cellY);
        output.writeByte(cell.type().ordinal());
        output.writeByte(cell.subcellMask());
    }

    private String putBlock(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        LodBlockPos position = new LodBlockPos(
                intQuery(query, "x", 0, Integer.MIN_VALUE, Integer.MAX_VALUE),
                intQuery(query, "y", 0, Integer.MIN_VALUE, Integer.MAX_VALUE),
                intQuery(query, "z", 0, Integer.MIN_VALUE, Integer.MAX_VALUE)
        );
        LodBlock block = new LodBlock(
                doubleQuery(query, "temperatureKelvin", 293.15, 0.0, 2500.0),
                floatQuery(query, "depth", 0.0f, 0.0f, 1.0f),
                floatQuery(query, "opacity", 1.0f, 0.0f, 1.0f),
                floatQuery(query, "reflectivity", 1.0f, 0.0f, Float.MAX_VALUE)
        );
        boolean accepted = lodServer.putBlock(worldId, position, block);
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\"}";
    }

    private String putBox(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "box");
        Vec3d min = vectorQuery(query, "min", new Vec3d(-1.0, 0.0, -1.0));
        Vec3d max = vectorQuery(query, "max", new Vec3d(1.0, 2.0, 1.0));
        BodyBounds bounds = new BodyBounds(min, max);
        GlowingCollisionBox box = new GlowingCollisionBox(
                id,
                bounds,
                BodyTransformSnapshot.identity(bounds.center()),
                doubleQuery(query, "temperatureKelvin", 450.0, 0.0, 2500.0),
                floatQuery(query, "glow", 1.0f, 0.0f, 1.0f),
                floatQuery(query, "depth", 0.5f, 0.0f, 1.0f)
        );
        boolean accepted = lodServer.putGlowingBox(worldId, box);
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\",\"id\":\"" + json(id) + "\"}";
    }

    private String putPhysicalBox(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "physical-box");
        Vec3d min = vectorQuery(query, "min", new Vec3d(-1.0, 0.0, -1.0));
        Vec3d max = vectorQuery(query, "max", new Vec3d(1.0, 2.0, 1.0));
        Vec3d center = new Vec3d(
                (min.x() + max.x()) * 0.5,
                (min.y() + max.y()) * 0.5,
                (min.z() + max.z()) * 0.5
        );
        Vec3d half = new Vec3d(
                Math.max(0.0, (max.x() - min.x()) * 0.5),
                Math.max(0.0, (max.y() - min.y()) * 0.5),
                Math.max(0.0, (max.z() - min.z()) * 0.5)
        );
        BodyBounds bounds = new BodyBounds(
                new Vec3d(-half.x(), -half.y(), -half.z()),
                new Vec3d(half.x(), half.y(), half.z())
        );
        double temperatureKelvin = doubleQuery(
                query, "temperatureKelvin", 600.0, 0.0, 2500.0
        );
        int resolution = intQuery(query, "resolution", 8, 1, 64);
        double yaw = doubleQuery(query, "yaw", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        Vec3d angularVelocity = vectorQuery(query, "angularVelocity", Vec3d.ZERO);
        Matrix3d rotation = yawMatrix(yaw);
        PhysicalEntityShapeInput shape = new PhysicalEntityShapeInput(
                id,
                bounds,
                List.of(
                        new ExposedGridFace((int) Math.floor(bounds.min().x()), (int) Math.floor(bounds.center().y()), (int) Math.floor(bounds.center().z()), SensorFace.WEST, InfraredThermalModel.scaleTemperatureContrast(temperatureKelvin, 0.90), 0.05f, true),
                        new ExposedGridFace((int) Math.floor(bounds.max().x()), (int) Math.floor(bounds.center().y()), (int) Math.floor(bounds.center().z()), SensorFace.EAST, InfraredThermalModel.scaleTemperatureContrast(temperatureKelvin, 0.90), 0.05f, true),
                        new ExposedGridFace((int) Math.floor(bounds.center().x()), (int) Math.floor(bounds.min().y()), (int) Math.floor(bounds.center().z()), SensorFace.DOWN, InfraredThermalModel.scaleTemperatureContrast(temperatureKelvin, 0.65), 0.12f, true),
                        new ExposedGridFace((int) Math.floor(bounds.center().x()), (int) Math.floor(bounds.max().y()), (int) Math.floor(bounds.center().z()), SensorFace.UP, InfraredThermalModel.scaleTemperatureContrast(temperatureKelvin, 1.15), 0.02f, true),
                        new ExposedGridFace((int) Math.floor(bounds.center().x()), (int) Math.floor(bounds.center().y()), (int) Math.floor(bounds.min().z()), SensorFace.NORTH, temperatureKelvin, 0.08f, true),
                        new ExposedGridFace((int) Math.floor(bounds.center().x()), (int) Math.floor(bounds.center().y()), (int) Math.floor(bounds.max().z()), SensorFace.SOUTH, temperatureKelvin, 0.08f, true)
                ),
                resolution
        );
        boolean accepted = lodServer.submitPriority(engine -> {
            engine.world(worldId).removeGlowingBox(id);
            engine.registerPhysicalEntityShape(worldId, shape);
            engine.updatePhysicalEntityPose(worldId, new PhysicalEntityPoseInput(id, center, rotation, Vec3d.ZERO, angularVelocity));
            engine.putRadarSignature(worldId, id, RadarSignature.uniform(
                    doubleQuery(query, "radarCrossSection", 120.0, 0.0, Double.MAX_VALUE)
            ));
        });
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\",\"id\":\"" + json(id) + "\"}";
    }

    private String putPhysicalPose(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "physical-box");
        Vec3d position = vectorQuery(query, "pos", Vec3d.ZERO);
        double yaw = doubleQuery(query, "yaw", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        Vec3d velocity = vectorQuery(query, "velocity", Vec3d.ZERO);
        Vec3d angularVelocity = vectorQuery(query, "angularVelocity", Vec3d.ZERO);
        boolean accepted = lodServer.updatePhysicalEntityPose(
                worldId,
                new PhysicalEntityPoseInput(id, position, yawMatrix(yaw), velocity, angularVelocity)
        );
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\",\"id\":\"" + json(id) + "\"}";
    }

    private String putVsBlockShip(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "vs-demo-block-ship");
        Vec3d position = vectorQuery(query, "pos", new Vec3d(0.0, 96.0, 220.0));
        double yaw = doubleQuery(query, "yaw", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        Vec3d velocity = vectorQuery(query, "velocity", Vec3d.ZERO);
        Vec3d angularVelocity = vectorQuery(query, "angularVelocity", Vec3d.ZERO);
        int resolution = intQuery(query, "resolution", 64, 1, 64);
        VsStyleBlockShipDemo.Model model = VsStyleBlockShipDemo.build();
        SurfacePatchAudit.PatchResult patchAudit = SurfacePatchAudit.comparePatches(
                model.bounds(), model.exposedFaces(),
                SurfaceFacePatchBuilder.build(model.bounds(), model.exposedFaces())
        );
        PhysicalEntitySurfacePatchInput surfacePatch = new PhysicalEntitySurfacePatchInput(
                id, model.bounds(), model.exposedFaces(), List.of(), resolution
        );
        PhysicalEntityPoseInput pose = new PhysicalEntityPoseInput(
                id, position, yawMatrix(yaw), velocity, angularVelocity
        );
        boolean accepted = lodServer.submitPriority(engine -> {
            engine.removePhysicalEntity(worldId, id);
            engine.applyPhysicalEntitySurfacePatch(worldId, surfacePatch, pose);
        });
        return "{\"accepted\":" + accepted
                + ",\"worldId\":\"" + json(worldId) + "\""
                + ",\"id\":\"" + json(id) + "\""
                + ",\"path\":\"vs-style-surface-patch\""
                + ",\"blocks\":" + model.blockCount()
                + ",\"exposedFaces\":" + model.exposedFaces().size()
                + ",\"theoreticalFaces\":" + model.surfaceAudit().theoreticalFaces()
                + ",\"missingFaces\":" + model.surfaceAudit().missingFaces().size()
                + ",\"extraFaces\":" + model.surfaceAudit().extraFaces().size()
                + ",\"positionMismatches\":" + model.surfaceAudit().positionMismatches().size()
                + ",\"surfacePatches\":" + patchAudit.patchCount()
                + ",\"patchMissingFaces\":" + patchAudit.missingFaces().size()
                + ",\"patchExtraFaces\":" + patchAudit.extraFaces().size()
                + ",\"patchDuplicateFaces\":" + patchAudit.duplicateFaces()
                + ",\"patchPhantomCells\":" + patchAudit.phantomCells()
                + ",\"patchOutOfRectangleFaces\":" + patchAudit.outOfRectangleFaces()
                + ",\"patchPositionMismatches\":" + patchAudit.positionMismatchFaces()
                + ",\"patchAttributeMismatches\":" + patchAudit.attributeMismatchFaces()
                + ",\"resolution\":" + resolution
                + "}";
    }

    private String putRadarTargetAttributes(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "camera-test-box");
        TargetFaction faction = parseEnum(
                TargetFaction.class, stringQuery(query, "faction", "HOSTILE"), TargetFaction.UNKNOWN
        );
        RadarTargetType targetType = parseEnum(
                RadarTargetType.class, stringQuery(query, "targetType", "UNKNOWN"), RadarTargetType.UNKNOWN
        );
        double threatLevel = doubleQuery(query, "threatLevel", 0.0, 0.0, 1.0);
        String displayName = stringQuery(query, "displayName", "");
        boolean accepted = lodServer.putRadarTargetAttributes(
                worldId,
                id,
                new RadarTargetAttributes(faction, targetType, threatLevel, displayName)
        );
        return "{\"accepted\":" + accepted
                + ",\"worldId\":\"" + json(worldId) + "\""
                + ",\"id\":\"" + json(id) + "\""
                + ",\"faction\":\"" + faction + "\""
                + ",\"targetType\":\"" + targetType + "\""
                + ",\"threatLevel\":" + jsonNumber(threatLevel)
                + "}";
    }

    private String putRadarJammer(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "debug-jammer");
        Vec3d position = vectorQuery(query, "position", Vec3d.ZERO);
        boolean accepted = lodServer.putRadarJammerSource(
                worldId,
                new RadarJammerSource(
                        id,
                        position,
                        vectorQuery(query, "velocity", Vec3d.ZERO),
                        doubleQuery(query, "effectivePower", 1.0e10, 0.0, Double.MAX_VALUE),
                        doubleQuery(query, "jammerRadius", 50.0, 0.1, 100_000.0),
                        doubleQuery(query, "rangeGatePull", 15.0, 0.0, 10_000.0),
                        doubleQuery(query, "velocityGatePull", 2.0, 0.0, 1_000.0),
                        booleanQuery(query, "active", true),
                        System.nanoTime()
                )
        );
        return "{\"accepted\":" + accepted
                + ",\"worldId\":\"" + json(worldId) + "\""
                + ",\"id\":\"" + json(id) + "\""
                + ",\"position\":[" + jsonNumber(position.x()) + ","
                + jsonNumber(position.y()) + "," + jsonNumber(position.z()) + "]"
                + "}";
    }

    private String removeRadarJammer(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "debug-jammer");
        boolean accepted = lodServer.removeRadarJammerSource(worldId, id);
        return "{\"accepted\":" + accepted
                + ",\"worldId\":\"" + json(worldId) + "\""
                + ",\"id\":\"" + json(id) + "\""
                + "}";
    }

    /** Fused world-coordinate track files shared by every radar in the world. */
    private String radarWorldTracksJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        RadarTargetMemory memory = lodServer.radarTargetMemory(worldId);
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"worldTracks\":[");
        if (memory != null) {
            List<RadarWorldTrack> tracks = memory.worldTracks();
            for (int i = 0; i < tracks.size(); i++) {
                if (i > 0) {
                    builder.append(',');
                }
                RadarWorldTrack track = tracks.get(i);
                builder.append('{');
                builder.append("\"targetId\":\"").append(json(track.targetId())).append("\",");
                builder.append("\"position\":[")
                        .append(jsonNumber(track.position().x())).append(',')
                        .append(jsonNumber(track.position().y())).append(',')
                        .append(jsonNumber(track.position().z())).append("],");
                builder.append("\"velocity\":[")
                        .append(jsonNumber(track.velocity().x())).append(',')
                        .append(jsonNumber(track.velocity().y())).append(',')
                        .append(jsonNumber(track.velocity().z())).append("],");
                builder.append("\"lastRadarId\":");
                appendNullableString(builder, track.lastRadarId());
                builder.append(",\"firstSeenNanos\":").append(track.firstSeenNanos()).append(',');
                builder.append("\"lastSeenNanos\":").append(track.lastSeenNanos()).append(',');
                builder.append("\"confidence\":").append(jsonNumber(track.confidence())).append(',');
                builder.append("\"coasting\":").append(track.coasting()).append(',');
                appendRadarAttributesJson(builder, track.attributes());
                builder.append('}');
            }
        }
        builder.append("]}");
        return builder.toString();
    }

    /**
     * Recomputes the viewer's RWR list from the world's live radar emissions. The viewer's own
     * debug radars are excluded so the camera never warns about its own beams.
     */
    private String radarRwrJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String receiverId = stringQuery(query, "receiverId", "debug-rwr");
        java.util.Set<String> ownRadars = booleanQuery(query, "includeOwn", false)
                ? java.util.Set.of()
                : java.util.Set.of("debug-radar", "debug-fire-control", "debug-active-seeker");
        List<RadarRwrWarning> warnings = lodServer.updateRadarWarnings(
                worldId,
                receiverId,
                vectorQuery(query, "origin", Vec3d.ZERO),
                vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0)),
                vectorQuery(query, "up", new Vec3d(0.0, 1.0, 0.0)),
                ownRadars,
                System.nanoTime()
        );
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"receiverId\":\"").append(json(receiverId)).append("\",");
        builder.append("\"emitterCount\":").append(lodServer.radarEmissions(worldId).size()).append(',');
        builder.append("\"warnings\":[");
        for (int i = 0; i < warnings.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            RadarRwrWarning warning = warnings.get(i);
            builder.append('{');
            builder.append("\"radarId\":\"").append(json(warning.radarId())).append("\",");
            builder.append("\"estimatedRangeMeters\":")
                    .append(jsonNumber(warning.estimatedRangeMeters())).append(',');
            builder.append("\"azimuthRadians\":")
                    .append(jsonNumber(warning.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":")
                    .append(jsonNumber(warning.elevationRadians())).append(',');
            builder.append("\"threatLevel\":").append(jsonNumber(warning.threatLevel())).append(',');
            builder.append("\"operatingMode\":\"").append(warning.operatingMode()).append("\",");
            builder.append("\"lockSignal\":").append(warning.lockSignal()).append(',');
            builder.append("\"timestampNanos\":").append(warning.timestampNanos());
            builder.append('}');
        }
        builder.append("]}");
        return builder.toString();
    }

    /**
     * Marks one cell as an RWR receiver antenna. {@code host} attaches the marker to a physical
     * entity so the antenna follows that hull; leaving it empty anchors the marker in world space.
     * {@code position} is body-local when a host is given and absolute otherwise.
     *
     * <p>The marker is queued like every other world mutation, so the resolved world position
     * only shows up on {@code /api/radar/rwr-receivers} after the next server tick.</p>
     */
    private String putRwrReceiver(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String receiverId = stringQuery(query, "id", "debug-rwr-block");
        String hostEntityId = stringQuery(query, "host", "");
        Vec3d position = vectorQuery(query, "position", Vec3d.ZERO);
        TargetFaction ownFaction = parseEnum(
                TargetFaction.class, stringQuery(query, "faction", "FRIEND"), TargetFaction.UNKNOWN
        );
        RadarRwrReceiverMarker marker = new RadarRwrReceiverMarker(
                receiverId,
                hostEntityId.isBlank() ? null : hostEntityId,
                position,
                vectorQuery(query, "forward", new Vec3d(0.0, 0.0, 1.0)),
                vectorQuery(query, "up", new Vec3d(0.0, 1.0, 0.0)),
                doubleQuery(query, "sensitivityPower",
                        RadarRwrReceiverMarker.DEFAULT_SENSITIVITY_POWER, 0.0, Double.MAX_VALUE),
                doubleQuery(query, "minWavelength",
                        RadarRwrReceiverMarker.DEFAULT_MIN_WAVELENGTH, 0.0, Double.MAX_VALUE),
                doubleQuery(query, "maxWavelength",
                        RadarRwrReceiverMarker.DEFAULT_MAX_WAVELENGTH, 0.0, Double.MAX_VALUE),
                ownFaction,
                booleanQuery(query, "active", true),
                System.nanoTime()
        );
        boolean accepted = lodServer.putRadarRwrReceiverMarker(worldId, marker);
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"accepted\":").append(accepted);
        builder.append(",\"worldId\":\"").append(json(worldId)).append("\"");
        builder.append(",\"marker\":");
        appendRwrReceiverMarkerJson(builder, marker);
        builder.append('}');
        return builder.toString();
    }

    private String removeRwrReceiver(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String receiverId = stringQuery(query, "id", "debug-rwr-block");
        boolean accepted = lodServer.removeRadarRwrReceiverMarker(worldId, receiverId);
        return "{\"accepted\":" + accepted
                + ",\"worldId\":\"" + json(worldId) + "\""
                + ",\"id\":\"" + json(receiverId) + "\""
                + "}";
    }

    /** Every marked antenna plus the world coordinates its host pose currently resolves to. */
    private String rwrReceiversJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        List<RadarRwrReceiverMarker> markers = lodServer.radarRwrReceiverMarkers(worldId);
        List<RadarRwrReceiver> resolved = lodServer.radarRwrReceivers(worldId);
        StringBuilder builder = new StringBuilder(512);
        builder.append("{\"ok\":true,\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"markers\":[");
        for (int i = 0; i < markers.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendRwrReceiverMarkerJson(builder, markers.get(i));
        }
        builder.append("],\"resolved\":[");
        for (int i = 0; i < resolved.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendRwrReceiverJson(builder, resolved.get(i));
        }
        builder.append("]}");
        return builder.toString();
    }

    /**
     * Runs the marked-block RWR chain. Every emission recorded by the world's radars is tested
     * against each antenna for beam illumination, line of sight, IFF, received power and band, so
     * a rejected sweep stays visible as a verdict instead of silently producing no warning.
     */
    private String rwrAlertsJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String receiverId = stringQuery(query, "id", "");
        long timestampNanos = System.nanoTime();
        List<RadarRwrAlert> alerts = receiverId.isBlank()
                ? lodServer.updateRadarRwrAlerts(worldId, timestampNanos)
                : lodServer.updateRadarRwrAlerts(worldId, receiverId, timestampNanos);
        StringBuilder builder = new StringBuilder(512);
        builder.append("{\"ok\":true,\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"receiverId\":");
        appendNullableString(builder, receiverId.isBlank() ? null : receiverId);
        builder.append(",\"receiverCount\":")
                .append(lodServer.radarRwrReceivers(worldId).size()).append(',');
        builder.append("\"emitterCount\":")
                .append(lodServer.radarEmissions(worldId).size()).append(',');
        int alerted = 0;
        for (RadarRwrAlert alert : alerts) {
            if (alert.alerted()) {
                alerted++;
            }
        }
        builder.append("\"alertedCount\":").append(alerted).append(',');
        builder.append("\"alerts\":[");
        for (int i = 0; i < alerts.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendRwrAlertJson(builder, alerts.get(i));
        }
        builder.append("]}");
        return builder.toString();
    }

    private static void appendRwrReceiverMarkerJson(
            StringBuilder builder, RadarRwrReceiverMarker marker
    ) {
        if (marker == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"receiverId\":\"").append(json(marker.receiverId())).append("\",");
        builder.append("\"hostEntityId\":");
        appendNullableString(builder, marker.hostEntityId());
        builder.append(",\"localPosition\":[")
                .append(jsonNumber(marker.localPosition().x())).append(',')
                .append(jsonNumber(marker.localPosition().y())).append(',')
                .append(jsonNumber(marker.localPosition().z())).append("],");
        builder.append("\"localForward\":[")
                .append(jsonNumber(marker.localForward().x())).append(',')
                .append(jsonNumber(marker.localForward().y())).append(',')
                .append(jsonNumber(marker.localForward().z())).append("],");
        builder.append("\"sensitivityPower\":")
                .append(jsonNumber(marker.sensitivityPower())).append(',');
        builder.append("\"minimumWavelength\":")
                .append(jsonNumber(marker.minimumWavelength())).append(',');
        builder.append("\"maximumWavelength\":")
                .append(jsonNumber(marker.maximumWavelength())).append(',');
        builder.append("\"ownFaction\":\"").append(marker.ownFaction()).append("\",");
        builder.append("\"worldAnchored\":").append(marker.worldAnchored()).append(',');
        builder.append("\"active\":").append(marker.active()).append(',');
        builder.append("\"version\":").append(marker.version());
        builder.append('}');
    }

    private static void appendRwrReceiverJson(StringBuilder builder, RadarRwrReceiver receiver) {
        if (receiver == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"receiverId\":\"").append(json(receiver.receiverId())).append("\",");
        builder.append("\"hostEntityId\":");
        appendNullableString(builder, receiver.hostEntityId());
        builder.append(",\"worldPosition\":[")
                .append(jsonNumber(receiver.worldPosition().x())).append(',')
                .append(jsonNumber(receiver.worldPosition().y())).append(',')
                .append(jsonNumber(receiver.worldPosition().z())).append("],");
        builder.append("\"forward\":[")
                .append(jsonNumber(receiver.forward().x())).append(',')
                .append(jsonNumber(receiver.forward().y())).append(',')
                .append(jsonNumber(receiver.forward().z())).append("],");
        builder.append("\"sensitivityPower\":")
                .append(jsonNumber(receiver.sensitivityPower())).append(',');
        builder.append("\"minimumWavelength\":")
                .append(jsonNumber(receiver.minimumWavelength())).append(',');
        builder.append("\"maximumWavelength\":")
                .append(jsonNumber(receiver.maximumWavelength())).append(',');
        builder.append("\"ownFaction\":\"").append(receiver.ownFaction()).append("\"");
        builder.append('}');
    }

    private static void appendRwrAlertJson(StringBuilder builder, RadarRwrAlert alert) {
        if (alert == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"receiverId\":\"").append(json(alert.receiverId())).append("\",");
        builder.append("\"hostEntityId\":");
        appendNullableString(builder, alert.hostEntityId());
        builder.append(",\"radarId\":\"").append(json(alert.radarId())).append("\",");
        builder.append("\"verdict\":\"").append(alert.verdict()).append("\",");
        builder.append("\"alerted\":").append(alert.alerted()).append(',');
        builder.append("\"beamIlluminated\":").append(alert.beamIlluminated()).append(',');
        builder.append("\"receivedPower\":").append(jsonNumber(alert.receivedPower())).append(',');
        builder.append("\"wavelength\":").append(jsonNumber(alert.wavelength())).append(',');
        builder.append("\"emitterFaction\":\"").append(alert.emitterFaction()).append("\",");
        builder.append("\"timestampNanos\":").append(alert.timestampNanos()).append(',');
        builder.append("\"warning\":");
        RadarRwrWarning warning = alert.warning();
        if (warning == null) {
            builder.append("null");
        } else {
            builder.append('{');
            builder.append("\"radarId\":\"").append(json(warning.radarId())).append("\",");
            builder.append("\"estimatedRangeMeters\":")
                    .append(jsonNumber(warning.estimatedRangeMeters())).append(',');
            builder.append("\"azimuthRadians\":")
                    .append(jsonNumber(warning.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":")
                    .append(jsonNumber(warning.elevationRadians())).append(',');
            builder.append("\"threatLevel\":").append(jsonNumber(warning.threatLevel())).append(',');
            builder.append("\"operatingMode\":\"").append(warning.operatingMode()).append("\",");
            builder.append("\"lockSignal\":").append(warning.lockSignal());
            builder.append('}');
        }
        builder.append('}');
    }

    private String radarWeaponsJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"worldId\":\"").append(json(worldId)).append("\",");
        appendRadarWeaponsArray(builder, lodServer.radarWeaponStatuses(worldId));
        builder.append('}');
        return builder.toString();
    }

    private static void appendRadarWeaponsArray(
            StringBuilder builder,
            List<RadarWeaponStatus> weapons
    ) {
        builder.append("\"weapons\":[");
        for (int i = 0; i < weapons.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendRadarWeaponJson(builder, weapons.get(i));
        }
        builder.append(']');
    }

    private static void appendRadarWeaponJson(StringBuilder builder, RadarWeaponStatus weapon) {
        if (weapon == null) {
            builder.append("null");
            return;
        }
        builder.append('{');
        builder.append("\"weaponId\":\"").append(json(weapon.weaponId())).append("\",");
        builder.append("\"state\":\"").append(weapon.state()).append("\",");
        builder.append("\"targetId\":");
        appendNullableString(builder, weapon.targetId());
        builder.append(",\"handoff\":");
        appendRadarHandoffJson(builder, weapon.handoff());
        builder.append(",\"launchedNanos\":").append(weapon.launchedNanos()).append(',');
        builder.append("\"lastUpdateNanos\":").append(weapon.lastUpdateNanos());
        builder.append('}');
    }

    /**
     * Launch permission: runs one fire-control update for the requested target and asks
     * the shared weapon chain to authorize a launch when a lock is established. Core does
     * not compute fire solutions; prediction belongs to downstream gameplay modules.
     */
    private String radarWeaponLaunchJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String weaponId = stringQuery(query, "weaponId", "debug-weapon-1");
        String targetId = stringQuery(query, "targetId", null);
        if (targetId == null || targetId.isBlank()) {
            return "{\"ok\":false,\"error\":\"targetId required\"}";
        }
        RadarTargetState target = lodServer.radarTargetState(worldId, targetId).orElse(null);
        if (target == null) {
            return "{\"ok\":false,\"error\":\"target unavailable\"}";
        }
        long now = System.nanoTime();
        RadarPlatformState platform = radarPlatformState(query, "debug-fire-control", now);
        FireControlRadarResult fireControl = lodServer.updateFireControlRadar(
                worldId,
                new FireControlRadarRequest(
                        platform,
                        viewerProfile(VIEWER_FIRE_CONTROL_PROFILE, query),
                        targetId
                )
        );
        RadarLaunchResult result = lodServer.launchRadarWeapon(
                worldId,
                new RadarLaunchRequest(
                        weaponId,
                        platform.radarId(),
                        targetId,
                        target,
                        fireControl.mode()
                                == com.verr1.simlib.core.radar.GameplayRadarMode.SINGLE_TARGET_TRACK,
                        doubleQuery(query, "maximumFlightSeconds", 60.0, 1.0, 600.0)
                )
        );
        StringBuilder builder = new StringBuilder(256);
        builder.append('{');
        builder.append("\"ok\":true,");
        builder.append("\"weaponId\":\"").append(json(result.weaponId())).append("\",");
        builder.append("\"allowed\":").append(result.allowed()).append(',');
        builder.append("\"reason\":\"").append(json(result.reason())).append("\",");
        builder.append("\"state\":\"").append(result.state()).append("\",");
        builder.append("\"fireControlMode\":\"").append(fireControl.mode()).append("\",");
        appendRadarWeaponsArray(builder, lodServer.radarWeaponStatuses(worldId));
        builder.append('}');
        return builder.toString();
    }

    /** One mid-course/terminal data-link update for an in-flight weapon. */
    private String radarWeaponGuideJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String weaponId = stringQuery(query, "weaponId", "debug-weapon-1");
        String targetId = stringQuery(query, "targetId", null);
        if (targetId == null || targetId.isBlank()) {
            return "{\"ok\":false,\"error\":\"targetId required\"}";
        }
        long now = System.nanoTime();
        RadarTargetState target = lodServer
                .predictRadarTargetForDelivery(worldId, "debug-fire-control", targetId, now)
                .or(() -> lodServer.radarTargetState(worldId, targetId))
                .orElse(null);
        if (target == null) {
            return "{\"ok\":false,\"error\":\"target unavailable\"}";
        }
        RadarWeaponStatus status = lodServer.updateRadarWeapon(
                worldId,
                new RadarWeaponGuidanceUpdate(
                        weaponId,
                        radarPlatformState(query, "debug-weapon-seeker", now),
                        target,
                        booleanQuery(query, "terminalHandoff", false),
                        now
                )
        );
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"weapon\":");
        appendRadarWeaponJson(builder, status);
        builder.append(',');
        appendRadarWeaponsArray(builder, lodServer.radarWeaponStatuses(worldId));
        builder.append('}');
        return builder.toString();
    }

    private String radarWeaponFinishJson(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String weaponId = stringQuery(query, "weaponId", "debug-weapon-1");
        RadarWeaponState outcome = parseEnum(
                RadarWeaponState.class,
                stringQuery(query, "outcome", "IMPACT"),
                RadarWeaponState.IMPACT
        );
        RadarWeaponStatus status = lodServer.finishRadarWeapon(worldId, weaponId, outcome);
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"ok\":true,\"weapon\":");
        appendRadarWeaponJson(builder, status);
        builder.append(',');
        appendRadarWeaponsArray(builder, lodServer.radarWeaponStatuses(worldId));
        builder.append('}');
        return builder.toString();
    }

    /**
     * Lists recorded guidance runs ({@code MissileRunRecorder} JSON files) under a runs
     * directory. {@code dir} is optional and defaults to {@code .tmp/guidance-runs};
     * every row carries the summary extracted from the run's header and outcome.
     */
    private String guidanceRunsJson(java.util.Map<String, String> query) {
        java.nio.file.Path directory = guidanceRunsDirectory(query);
        StringBuilder builder = new StringBuilder(512);
        builder.append("{\"ok\":true,\"dir\":");
        appendNullableString(builder, directory.toAbsolutePath().normalize().toString());
        builder.append(",\"runs\":[");
        boolean first = true;
        if (java.nio.file.Files.isDirectory(directory)) {
            try (java.util.stream.Stream<java.nio.file.Path> stream =
                         java.nio.file.Files.list(directory)) {
                java.util.List<java.nio.file.Path> files = stream
                        .filter(path -> path.getFileName().toString().endsWith(".json"))
                        .filter(path -> !path.getFileName().toString().equals("report.json"))
                        .sorted()
                        .toList();
                for (java.nio.file.Path file : files) {
                    if (!first) {
                        builder.append(',');
                    }
                    first = false;
                    builder.append(guidanceRunSummary(file));
                }
            } catch (java.io.IOException e) {
                return "{\"ok\":false,\"error\":\"" + json(e.getMessage()) + "\"}";
            }
        }
        builder.append("]}");
        return builder.toString();
    }

    /** Reads one recorded run file; {@code id} is the file name (path traversal rejected). */
    private String guidanceRunJson(java.util.Map<String, String> query) {
        String id = stringQuery(query, "id", "");
        if (id.isBlank() || id.contains("..") || id.contains("/") || id.contains("\\")) {
            return "{\"ok\":false,\"error\":\"invalid id\"}";
        }
        if (!id.endsWith(".json")) {
            id = id + ".json";
        }
        java.nio.file.Path file = guidanceRunsDirectory(query).resolve(id);
        if (!java.nio.file.Files.isRegularFile(file)) {
            return "{\"ok\":false,\"error\":\"run not found\"}";
        }
        try {
            return java.nio.file.Files.readString(file, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "{\"ok\":false,\"error\":\"" + json(e.getMessage()) + "\"}";
        }
    }

    private static java.nio.file.Path guidanceRunsDirectory(java.util.Map<String, String> query) {
        String dir = stringQuery(query, "dir", "");
        return dir.isBlank()
                ? java.nio.file.Path.of(".tmp", "guidance-runs")
                : java.nio.file.Path.of(dir);
    }

    /** Cheap summary extraction without a JSON parser (run files are recorder-authored). */
    private static String guidanceRunSummary(java.nio.file.Path file) {
        StringBuilder builder = new StringBuilder(256);
        builder.append("{\"id\":\"").append(json(file.getFileName().toString())).append("\"");
        try {
            String text = java.nio.file.Files.readString(file, StandardCharsets.UTF_8);
            builder.append(",\"seekerKind\":\"").append(
                    extractJsonToken(text, "seekerKind")).append("\"");
            builder.append(",\"hit\":").append(
                    text.contains("\"outcome\":{" + "\"hit\":true") || text.contains("\"hit\":true")
                            ? "true" : "false");
            builder.append(",\"missReason\":\"").append(
                    extractJsonToken(text, "missReason")).append("\"");
            builder.append(",\"minApproach\":");
            String minApproach = extractJsonToken(text, "minApproachMeters");
            builder.append(minApproach.isEmpty() ? "null" : minApproach);
        } catch (java.io.IOException e) {
            builder.append(",\"error\":\"").append(json(e.getMessage())).append('"');
        }
        return builder.append('}').toString();
    }

    private static String extractJsonToken(String text, String key) {
        String needle = "\"" + key + "\"" + ":";
        int from = text.indexOf(needle);
        if (from < 0) {
            return "";
        }
        int start = from + needle.length();
        if (start >= text.length()) {
            return "";
        }
        if (text.charAt(start) == '"') {
            int end = text.indexOf('"', start + 1);
            return end < 0 ? "" : text.substring(start + 1, end);
        }
        int end = start;
        while (end < text.length()
                && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '.'
                || text.charAt(end) == '-' || text.charAt(end) == 'e'
                || text.charAt(end) == 'E')) {
            end++;
        }
        return text.substring(start, end);
    }

    /** Optional live guidance-world driver (null in plain preview/offline modes). */
    public interface GuidanceLiveHandler {
        String launch(java.util.Map<String, String> query);

        /** Manual camera launch: origin/direction come from the viewer camera. */
        String launchCamera(java.util.Map<String, String> query);

        /** Carrier motion: get current state, apply a preset or set fields manually. */
        String carrier(java.util.Map<String, String> query);

        /** Camera-bound fire-control radar toggle/pose-publish/datalink status. */
        String fireControl(java.util.Map<String, String> query);

        String flights();

        String vessels();

        /** Live trajectory overlay data (vessel tracks, active and finished missile trails). */
        String trails();
    }

    /**
     * Runtime-toggleable guidance scene: off is normal world logic, on loads the noise
     * terrain (baked into this server's terrain root) plus the missile/vessel simulation.
     */
    public interface GuidanceScene {
        boolean start();

        boolean stop();

        boolean isRunning();

        String worldId();

        GuidanceLiveHandler liveHandler();
    }

    private volatile GuidanceLiveHandler guidanceLiveHandler;
    private volatile GuidanceScene guidanceScene;

    public void setGuidanceLiveHandler(GuidanceLiveHandler handler) {
        this.guidanceLiveHandler = handler;
    }

    public void setGuidanceScene(GuidanceScene scene) {
        this.guidanceScene = scene;
    }

    public GuidanceScene guidanceScene() {
        return guidanceScene;
    }

    private String guidanceModeJson(java.util.Map<String, String> query) {
        GuidanceScene scene = guidanceScene;
        if (scene == null) {
            return "{\"ok\":false,\"available\":false,\"error\":\"guidance scene not configured\"}";
        }
        String action = query.getOrDefault("action", "status");
        boolean running;
        switch (action) {
            case "on" -> {
                scene.start();
                guidanceLiveHandler = scene.liveHandler();
                running = scene.isRunning();
            }
            case "off" -> {
                scene.stop();
                guidanceLiveHandler = null;
                running = false;
            }
            default -> running = scene.isRunning();
        }
        return "{\"ok\":true,\"available\":true,\"running\":" + running
                + ",\"world\":\"" + json(scene.worldId()) + "\"}";
    }

    private GuidanceLiveHandler guidanceLiveHandler() {
        GuidanceScene scene = guidanceScene;
        GuidanceLiveHandler fromScene = scene == null ? null : scene.liveHandler();
        return fromScene != null ? fromScene : guidanceLiveHandler;
    }

    private String guidanceLiveLaunch(java.util.Map<String, String> query) {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.launch(query);
    }

    private String guidanceLiveFlights() {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.flights();
    }

    private String guidanceLiveVessels() {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.vessels();
    }

    private String guidanceLiveTrails() {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.trails();
    }

    /** Real game entities with seekers, rendered with the same green/yellow test trail style. */
    private String guidedEntityTrailsJson(java.util.Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        com.verr1.simlib.core.debug.GuidedEntityTrailStore.Snapshot snapshot =
                lodServer.guidedEntityTrails(worldId);
        StringBuilder builder = new StringBuilder(4096);
        builder.append("{\"ok\":true,\"worldId\":\"").append(json(worldId)).append('"');
        builder.append(",\"t\":").append(snapshot.timestampNanos());
        builder.append(",\"active\":[");
        appendGuidedEntityTrails(builder, snapshot.active());
        builder.append("],\"finished\":[");
        appendGuidedEntityTrails(builder, snapshot.finished());
        return builder.append("]}").toString();
    }

    private static void appendGuidedEntityTrails(
            StringBuilder builder,
            java.util.List<com.verr1.simlib.core.debug.GuidedEntityTrailStore.Trail> trails
    ) {
        for (int index = 0; index < trails.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            com.verr1.simlib.core.debug.GuidedEntityTrailStore.Trail trail = trails.get(index);
            builder.append("{\"id\":\"").append(json(trail.entityId())).append('"');
            builder.append(",\"seeker\":\"").append(json(trail.seekerKind())).append('"');
            builder.append(",\"hit\":").append(trail.hit());
            builder.append(",\"missReason\":\"").append(json(trail.reason())).append('"');
            builder.append(",\"points\":[");
            for (int pointIndex = 0; pointIndex < trail.points().size(); pointIndex++) {
                if (pointIndex > 0) {
                    builder.append(',');
                }
                com.verr1.simlib.core.debug.GuidedEntityTrailStore.Point point =
                        trail.points().get(pointIndex);
                builder.append('[').append(String.format(
                        java.util.Locale.ROOT,
                        "%.3f,%.3f,%.3f,%s",
                        point.position().x(), point.position().y(), point.position().z(),
                        point.seekerLocked())).append(']');
            }
            builder.append("],\"events\":[]}");
        }
    }

    private String guidanceLiveLaunchCamera(java.util.Map<String, String> query) {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.launchCamera(query);
    }

    private String guidanceLiveCarrier(java.util.Map<String, String> query) {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.carrier(query);
    }

    private String guidanceLiveFireControl(java.util.Map<String, String> query) {
        GuidanceLiveHandler handler = guidanceLiveHandler();
        return handler == null
                ? "{\"ok\":false,\"error\":\"guidance live not running\"}"
                : handler.fireControl(query);
    }

    /** Lists the shared fire-control data link (information platform) reports. */
    private String radarDataLinkJson(java.util.Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        com.verr1.simlib.core.radar.RadarDataLink link = lodServer.radarDataLink(worldId);
        // Against the freshest stored clock so logical (non-nano) worlds still show;
        // ages are computed against that same clock.
        long now = System.nanoTime();
        if (link != null && !link.snapshotAll().isEmpty()) {
            now = link.snapshotAll().stream()
                    .mapToLong(com.verr1.simlib.core.radar.DataLinkMessage::timestampNanos)
                    .max().orElse(now);
        }
        java.util.List<com.verr1.simlib.core.radar.DataLinkMessage> messages =
                link == null || link.snapshotAll().isEmpty()
                        ? java.util.List.of() : link.messages(now);
        StringBuilder builder = new StringBuilder(512);
        builder.append("{\"ok\":true,\"messages\":[ ");
        for (int i = 0; i < messages.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            com.verr1.simlib.core.radar.DataLinkMessage message = messages.get(i);
            builder.append("{\"radarId\":\"").append(json(message.radarId())).append("\"");
            builder.append(",\"targetId\":\"").append(json(message.targetId())).append("\"");
            builder.append(",\"quality\":").append(String.format(
                    java.util.Locale.ROOT, "%.3f", message.quality()));
            builder.append(",\"ageNanos\":").append(message.ageNanos(now));
            builder.append(",\"position\":[").append(String.format(
                    java.util.Locale.ROOT, "%.1f,%.1f,%.1f",
                    message.position().x(), message.position().y(),
                    message.position().z())).append(']');
            builder.append("}");
        }
        builder.append("]}");
        return builder.toString();
    }

    private static <E extends Enum<E>> E parseEnum(
            Class<E> type,
            String raw,
            E fallback
    ) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    private String putPlayer(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        String id = stringQuery(query, "id", "player");
        String name = stringQuery(query, "name", id);
        Vec3d position = vectorQuery(query, "pos", Vec3d.ZERO);
        double headY = doubleQuery(query, "headY", position.y() + 2.2, -Double.MAX_VALUE, Double.MAX_VALUE);
        LodPlayerMarker player = new LodPlayerMarker(id, name, position, headY);
        boolean accepted = lodServer.putPlayerMarker(worldId, player);
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\",\"id\":\"" + json(id) + "\"}";
    }

    private String clearWorld(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        boolean accepted = lodServer.clearDynamic(worldId);
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\"}";
    }

    private String clearWholeWorld(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        boolean accepted = lodServer.clearWorld(worldId);
        return "{\"accepted\":" + accepted + ",\"worldId\":\"" + json(worldId) + "\",\"terrainCleared\":true}";
    }

    private void appendEntity(
            StringBuilder builder,
            PhysicalCubeEntity entity,
            boolean worldFaces
    ) {
        Vec3d position = entity.transform().position();
        Vec3d velocity = entity.transform().linearVelocity();
        Vec3d angularVelocity = entity.transform().angularVelocity();
        Matrix3d rotation = entity.transform().rotationMatrix();
        boolean boundsOnly = entity.type() == PhysicalCubeEntity.Type.VOLUMETRIC_THERMAL_SOURCE
                || (entity.type() == PhysicalCubeEntity.Type.PHYSICAL_BODY
                && entity.totalThermalSignal() <= 0.0f);
        builder.append('{');
        builder.append("\"id\":\"").append(json(entity.entityId())).append("\",");
        builder.append("\"type\":\"").append(entity.type().name()).append("\",");
        builder.append("\"totalThermalSignal\":").append(entity.totalThermalSignal()).append(',');
        builder.append("\"peakThermalSignal\":").append(entity.peakThermalSignal()).append(',');
        builder.append("\"textureLods\":[");
        for (int i = 0; i < entity.textureLods().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(entity.textureLods().get(i).resolution());
        }
        builder.append("],");
        builder.append("\"boundsOnly\":").append(boundsOnly).append(',');
        builder.append("\"position\":[").append(position.x()).append(',').append(position.y()).append(',').append(position.z()).append("],");
        builder.append("\"velocity\":[").append(velocity.x()).append(',').append(velocity.y()).append(',').append(velocity.z()).append("],");
        builder.append("\"angularVelocity\":[").append(angularVelocity.x()).append(',').append(angularVelocity.y()).append(',').append(angularVelocity.z()).append("],");
        builder.append("\"rotationMatrix\":[")
                .append(rotation.m00()).append(',').append(rotation.m01()).append(',').append(rotation.m02()).append(',')
                .append(rotation.m10()).append(',').append(rotation.m11()).append(',').append(rotation.m12()).append(',')
                .append(rotation.m20()).append(',').append(rotation.m21()).append(',').append(rotation.m22()).append("],");
        appendBounds(builder, entity.bounds());
        if (boundsOnly) {
            builder.append('}');
            return;
        }
        builder.append(',');
        builder.append("\"faces\":{");
        SensorFace[] faces = SensorFace.values();
        for (int faceIndex = 0; faceIndex < faces.length; faceIndex++) {
            if (faceIndex > 0) {
                builder.append(',');
            }
            SensorFace face = faces[faceIndex];
            builder.append('"').append(face.name()).append("\":");
            appendFace(builder, entity.texture().face(face));
        }
        builder.append('}');
        if (!entity.rawFaces().isEmpty()) {
            builder.append(",\"rawFaces\":[");
            for (int i = 0; i < entity.rawFaces().size(); i++) {
                if (i > 0) {
                    builder.append(',');
                }
                appendRawFace(builder, entity, entity.rawFaces().get(i));
            }
            builder.append(']');
            if (worldFaces) {
                builder.append(",\"worldRawFaces\":[");
                boolean firstWorldFace = true;
                for (ExposedGridFace rawFace : entity.rawFaces()) {
                    // Unexposed faces only mark empty texels on the bounding-box texture.
                    // Restoring them to world space would paint those blank texels as
                    // black phantom quads; world raw faces are display geometry and must
                    // only contain faces that actually emit/reflect IR.
                    if (!rawFace.exposed() || rawFace.areaSquareMeters() <= 0.0) {
                        continue;
                    }
                    if (!firstWorldFace) {
                        builder.append(',');
                    }
                    firstWorldFace = false;
                    appendWorldRawFace(builder, entity, rawFace);
                }
                builder.append(']');
            }
        }
        builder.append('}');
    }

    private void appendTerrainCell(StringBuilder builder, LodTerrainCell cell) {
        builder.append('{');
        builder.append("\"id\":\"terrain:")
                .append(cell.chunkX()).append(':')
                .append(cell.chunkZ()).append(':')
                .append(cell.localCellX()).append(':')
                .append(cell.cellY()).append(':')
                .append(cell.localCellZ()).append("\",");
        builder.append("\"type\":\"").append(cell.type().name()).append("\",");
        builder.append("\"chunk\":[").append(cell.chunkX()).append(',').append(cell.chunkZ()).append("],");
        builder.append("\"localCell\":[").append(cell.localCellX()).append(',').append(cell.cellY()).append(',').append(cell.localCellZ()).append("],");
        builder.append("\"solidRatio\":").append(cell.solidRatio()).append(',');
        builder.append("\"opaqueRatio\":").append(cell.opaqueRatio()).append(',');
        builder.append("\"surfaceCoverage\":").append(cell.surfaceCoverage()).append(',');
        builder.append("\"surfaceYMin\":").append(cell.surfaceYMin()).append(',');
        builder.append("\"surfaceYMax\":").append(cell.surfaceYMax()).append(',');
        builder.append("\"skyVisibleRatio\":").append(cell.skyVisibleRatio()).append(',');
        builder.append("\"bounds\":{");
        builder.append("\"min\":[").append(cell.minX()).append(',').append(cell.minY()).append(',').append(cell.minZ()).append("],");
        builder.append("\"max\":[").append(cell.maxX()).append(',').append(cell.maxY()).append(',').append(cell.maxZ()).append("]");
        builder.append("}}");
    }

    private void appendTerrainChunkInfo(StringBuilder builder, LodTerrainSnapshot.ChunkInfo info) {
        builder.append('{');
        builder.append("\"chunk\":[").append(info.chunkX()).append(',').append(info.chunkZ()).append("],");
        builder.append("\"version\":").append(info.version()).append(',');
        builder.append("\"changeVersion\":").append(info.changeVersion()).append(',');
        builder.append("\"cellCount\":").append(info.cellCount());
        builder.append('}');
    }

    private void appendTerrainChunk(StringBuilder builder, LodTerrainChunk chunk, boolean compact) {
        builder.append('{');
        builder.append("\"chunk\":[").append(chunk.chunkX()).append(',').append(chunk.chunkZ()).append("],");
        builder.append("\"version\":").append(chunk.version()).append(',');
        builder.append("\"cellCount\":").append(chunk.cells().size()).append(',');
        builder.append("\"cells\":[");
        for (int i = 0; i < chunk.cells().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            if (compact) {
                appendCompactTerrainCell(builder, chunk.cells().get(i));
            } else {
                appendTerrainCell(builder, chunk.cells().get(i));
            }
        }
        builder.append("]}");
    }

    private void appendCompactTerrainCell(StringBuilder builder, LodTerrainCell cell) {
        builder.append('[')
                .append(cell.localCellX()).append(',')
                .append(cell.cellY()).append(',')
                .append(cell.localCellZ()).append(',')
                .append(cell.type().ordinal())
                .append(']');
    }

    private void appendPlayer(StringBuilder builder, LodPlayerMarker player) {
        Vec3d position = player.position();
        builder.append('{');
        builder.append("\"id\":\"").append(json(player.playerId())).append("\",");
        builder.append("\"name\":\"").append(json(player.name())).append("\",");
        builder.append("\"position\":[")
                .append(position.x()).append(',')
                .append(position.y()).append(',')
                .append(position.z()).append("],");
        builder.append("\"headY\":").append(player.headY()).append(',');
        appendBounds(builder, player.bounds());
        builder.append('}');
    }

    private void appendBounds(StringBuilder builder, BodyBounds bounds) {
        builder.append("\"bounds\":{");
        builder.append("\"min\":[").append(bounds.min().x()).append(',').append(bounds.min().y()).append(',').append(bounds.min().z()).append("],");
        builder.append("\"max\":[").append(bounds.max().x()).append(',').append(bounds.max().y()).append(',').append(bounds.max().z()).append("]");
        builder.append('}');
    }

    private void appendFace(StringBuilder builder, FaceSignalTexture texture) {
        builder.append('{');
        builder.append("\"resolution\":").append(texture.resolution()).append(',');
        builder.append("\"width\":").append(texture.width()).append(',');
        builder.append("\"height\":").append(texture.height()).append(',');
        builder.append("\"thermalSignal\":[");
        for (int v = 0; v < texture.height(); v++) {
            for (int u = 0; u < texture.width(); u++) {
                if (v > 0 || u > 0) {
                    builder.append(',');
                }
                builder.append(texture.thermalSignalAt(u, v));
            }
        }
        builder.append("],\"depth\":[");
        for (int v = 0; v < texture.height(); v++) {
            for (int u = 0; u < texture.width(); u++) {
                if (v > 0 || u > 0) {
                    builder.append(',');
                }
                builder.append(texture.visibleDepthAt(u, v));
            }
        }
        builder.append("],\"lwirRadiance\":[");
        for (int v = 0; v < texture.height(); v++) {
            for (int u = 0; u < texture.width(); u++) {
                if (v > 0 || u > 0) {
                    builder.append(',');
                }
                builder.append(jsonNumber(
                        texture.visibleBandRadianceDensityAt(u, v, IrBand.LWIR)
                ));
            }
        }
        builder.append("]}");
    }

    private void appendRawFace(
            StringBuilder builder,
            PhysicalCubeEntity entity,
            ExposedGridFace face
    ) {
        builder.append('{');
        builder.append("\"x\":").append(face.blockX()).append(',');
        builder.append("\"y\":").append(face.blockY()).append(',');
        builder.append("\"z\":").append(face.blockZ()).append(',');
        builder.append("\"face\":\"").append(face.face().name()).append("\",");
        builder.append("\"temperatureKelvin\":").append(face.temperatureKelvin()).append(',');
        builder.append("\"depth\":").append(face.depth()).append(',');
        // Canonical local plane coordinate (block face + depth inset). The client uses
        // it directly instead of re-deriving a second, drift-prone offset.
        builder.append("\"plane\":").append(jsonNumber(
                SurfaceTextureMapper.rawFacePlane(entity.bounds(), face)
        )).append(',');
        builder.append("\"exposed\":").append(face.exposed());
        builder.append('}');
    }

    private void appendWorldRawFace(StringBuilder builder, PhysicalCubeEntity entity, ExposedGridFace face) {
        SensorMaterialProfile material = WEB_SENSOR_MATERIALS.get(face.materialId());
        double lwirRadiance = face.exposed()
                ? InfraredThermalModel.relativeRadiance(face.temperatureKelvin(), IrBand.LWIR)
                * material.lwirEmissivity()
                : 0.0;
        builder.append('{');
        builder.append("\"face\":\"").append(face.face().name()).append("\",");
        builder.append("\"materialId\":\"").append(json(face.materialId())).append("\",");
        builder.append("\"temperatureKelvin\":").append(jsonNumber(face.temperatureKelvin())).append(',');
        builder.append("\"lwirRadiance\":").append(jsonNumber(lwirRadiance)).append(',');
        builder.append("\"depth\":").append(jsonNumber(face.depth())).append(',');
        builder.append("\"exposed\":").append(face.exposed()).append(',');
        builder.append("\"corners\":[");
        double[][] corners = rawFaceCorners(face, entity.bounds());
        for (int i = 0; i < corners.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendWorldPoint(builder, entity, corners[i][0], corners[i][1], corners[i][2]);
        }
        builder.append("]}");
    }

    private static double[][] rawFaceCorners(ExposedGridFace face, BodyBounds bounds) {
        double x = face.blockX();
        double y = face.blockY();
        double z = face.blockZ();
        // Canonical plane: block face plus the authoritative normalized depth inset.
        // No second offset is applied here or by the client.
        double plane = SurfaceTextureMapper.rawFacePlane(bounds, face);
        return switch (face.face()) {
            case EAST -> new double[][]{
                    {plane, y, z},
                    {plane, y + 1.0, z},
                    {plane, y + 1.0, z + 1.0},
                    {plane, y, z + 1.0}
            };
            case WEST -> new double[][]{
                    {plane, y, z},
                    {plane, y, z + 1.0},
                    {plane, y + 1.0, z + 1.0},
                    {plane, y + 1.0, z}
            };
            case UP -> new double[][]{
                    {x, plane, z},
                    {x, plane, z + 1.0},
                    {x + 1.0, plane, z + 1.0},
                    {x + 1.0, plane, z}
            };
            case DOWN -> new double[][]{
                    {x, plane, z},
                    {x + 1.0, plane, z},
                    {x + 1.0, plane, z + 1.0},
                    {x, plane, z + 1.0}
            };
            case SOUTH -> new double[][]{
                    {x, y, plane},
                    {x + 1.0, y, plane},
                    {x + 1.0, y + 1.0, plane},
                    {x, y + 1.0, plane}
            };
            case NORTH -> new double[][]{
                    {x, y, plane},
                    {x, y + 1.0, plane},
                    {x + 1.0, y + 1.0, plane},
                    {x + 1.0, y, plane}
            };
            default -> throw new IllegalStateException("Unexpected face: " + face.face());
        };
    }

    private static void appendWorldPoint(
            StringBuilder builder,
            PhysicalCubeEntity entity,
            double localX,
            double localY,
            double localZ
    ) {
        BodyBounds bounds = entity.bounds();
        Vec3d center = bounds.center();
        Matrix3d rotation = entity.transform().rotationMatrix();
        Vec3d position = entity.transform().position();
        double x = localX - center.x();
        double y = localY - center.y();
        double z = localZ - center.z();
        double worldX = position.x() + rotation.m00() * x + rotation.m01() * y + rotation.m02() * z;
        double worldY = position.y() + rotation.m10() * x + rotation.m11() * y + rotation.m12() * z;
        double worldZ = position.z() + rotation.m20() * x + rotation.m21() * y + rotation.m22() * z;
        builder.append('[')
                .append(jsonNumber(worldX)).append(',')
                .append(jsonNumber(worldY)).append(',')
                .append(jsonNumber(worldZ)).append(']');
    }

    private void writeResponse(OutputStream outputStream, Request request, Response response) throws IOException {
        byte[] body = response.body();
        String contentType = response.textLike()
                ? response.contentType() + "; charset=utf-8"
                : response.contentType();
        // Never use a wildcard ACAO: the debug API serves world state and write endpoints,
        // so only reflect an Origin that is itself loopback (same-machine dev tools).
        String origin = request == null ? null : request.headers().get("origin");
        String allowOrigin = origin != null && isLoopbackUrl(origin) ? origin : null;
        String headers = "HTTP/1.1 " + response.statusCode() + " " + response.statusText() + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Cache-Control: no-store\r\n"
                + (allowOrigin != null ? "Access-Control-Allow-Origin: " + allowOrigin + "\r\n" : "")
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        outputStream.write(headers.getBytes(StandardCharsets.UTF_8));
        outputStream.write(body);
        outputStream.flush();
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> values = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return values;
        }
        String[] pairs = rawQuery.split("&");
        for (String pair : pairs) {
            int equals = pair.indexOf('=');
            String key = equals >= 0 ? pair.substring(0, equals) : pair;
            String value = equals >= 0 ? pair.substring(equals + 1) : "";
            values.put(urlDecode(key), urlDecode(value));
        }
        return values;
    }

    private static String urlDecode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static String stringQuery(Map<String, String> query, String key, String fallback) {
        String value = query.get(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static boolean booleanQuery(Map<String, String> query, String key, boolean fallback) {
        String value = query.get(key);
        return value == null || value.isBlank() ? fallback : Boolean.parseBoolean(value);
    }

    private static int intQuery(Map<String, String> query, String key, int fallback, int min, int max) {
        try {
            int value = Integer.parseInt(stringQuery(query, key, Integer.toString(fallback)));
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long longQuery(Map<String, String> query, String key, long fallback, long min, long max) {
        try {
            long value = Long.parseLong(stringQuery(query, key, Long.toString(fallback)));
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static float floatQuery(Map<String, String> query, String key, float fallback, float min, float max) {
        try {
            float value = Float.parseFloat(stringQuery(query, key, Float.toString(fallback)));
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static double doubleQuery(Map<String, String> query, String key, double fallback, double min, double max) {
        try {
            double value = Double.parseDouble(stringQuery(query, key, Double.toString(fallback)));
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static Vec3d vectorQuery(Map<String, String> query, String key, Vec3d fallback) {
        String value = query.get(key);
        if (value == null) {
            return fallback;
        }
        String[] parts = value.split(",");
        if (parts.length != 3) {
            return fallback;
        }
        try {
            return new Vec3d(
                    Double.parseDouble(parts[0]),
                    Double.parseDouble(parts[1]),
                    Double.parseDouble(parts[2])
            );
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static Matrix3d yawMatrix(double yaw) {
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        return new Matrix3d(
                cos, 0.0, sin,
                0.0, 1.0, 0.0,
                -sin, 0.0, cos
        );
    }

    /**
     * Emits the one authoritative set of instantaneous target cells consumed by every web
     * radar view. The browser deliberately does not rebuild target geometry from echoes or
     * collapse it back to detection centroids. Processed detections gate visibility; their
     * power is distributed over the matching backend extent cells while preserving the
     * physical spatial pattern. Point targets remain a one-cell compatibility case.
     */
    private static void appendRadarInstantaneousField(
            StringBuilder builder,
            RadarQuery query,
            RadarQueryResult result,
            double sectorAzimuth,
            double sectorElevation
    ) {
        boolean first = true;
        for (RadarDetection detection : result.detections()) {
            if (detection.kind() == RadarDetectionKind.CLUTTER) {
                continue;
            }
            RadarEcho echo = result.echoes().stream()
                    .filter(candidate -> Objects.equals(candidate.targetId(), detection.sourceId()))
                    .findFirst()
                    .orElse(null);
            List<RadarDisplayProjection.Contribution> cells =
                    RadarDisplayProjection.contributions(query, echo, detection);
            if (cells.isEmpty()) {
                continue;
            }
            double physicalPower = cells.stream()
                    .mapToDouble(RadarDisplayProjection.Contribution::power)
                    .sum();
            if (!(physicalPower > 0.0)) {
                continue;
            }
            double powerScale = detection.receivedPower() > 0.0
                    ? detection.receivedPower() / physicalPower
                    : 1.0;
            double strongestPower = cells.stream()
                    .mapToDouble(RadarDisplayProjection.Contribution::power)
                    .max()
                    .orElse(1.0);
            for (RadarDisplayProjection.Contribution contribution : cells) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                // Each resolved cell competes with its own receiver/clutter neighborhood.
                // Preserve the processed detection SNR at the strongest cell and scale the
                // remaining cells by physical power, rather than dividing one noise floor
                // across the whole target and making every large-ship cell disappear.
                double snr = strongestPower > 0.0
                        ? detection.snr() * contribution.power() / strongestPower
                        : detection.snr();
                builder.append('{');
                builder.append("\"sourceId\":");
                appendNullableString(builder, detection.sourceId());
                builder.append(",\"kind\":\"").append(detection.kind()).append("\",");
                builder.append("\"rangeBin\":").append(detection.rangeBin()).append(',');
                builder.append("\"dopplerBin\":").append(detection.dopplerBin()).append(',');
                builder.append("\"azimuthRadians\":").append(jsonNumber(
                        finiteOrZero(sectorAzimuth) + contribution.azimuthRadians()
                )).append(',');
                builder.append("\"elevationRadians\":").append(jsonNumber(
                        finiteOrZero(sectorElevation) + contribution.elevationRadians()
                )).append(',');
                builder.append("\"rangeMeters\":")
                        .append(jsonNumber(contribution.rangeMeters())).append(',');
                builder.append("\"power\":")
                        .append(jsonNumber(contribution.power() * powerScale)).append(',');
                builder.append("\"snr\":").append(jsonNumber(snr)).append(',');
                builder.append("\"radialVelocity\":")
                        .append(jsonNumber(detection.radialVelocity())).append(',');
                builder.append("\"confidence\":")
                        .append(jsonNumber(detection.confidence())).append(',');
                appendRadarAttributesJson(builder, detection.attributes());
                builder.append('}');
            }
        }
    }

    /**
     * Emits one authoritative span per detected target: the independent ship display element.
     * The span is aggregated in core from the same filtered extent cells used by the
     * instantaneous field, so clients draw a continuous target line without reconstructing
     * target geometry and without any afterglow state. Point targets produce a one-cell span.
     */
    private static void appendRadarTargetField(
            StringBuilder builder,
            List<RadarTargetSpan> targets
    ) {
        boolean first = true;
        for (RadarTargetSpan target : targets) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append('{');
            builder.append("\"sourceId\":");
            appendNullableString(builder, target.sourceId());
            builder.append(",\"kind\":\"").append(target.kind()).append("\",");
            builder.append("\"rangeBin\":").append(target.rangeBin()).append(',');
            builder.append("\"dopplerBin\":").append(target.dopplerBin()).append(',');
            builder.append("\"azimuthRadians\":")
                    .append(jsonNumber(target.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":")
                    .append(jsonNumber(target.elevationRadians())).append(',');
            builder.append("\"rangeMeters\":")
                    .append(jsonNumber(target.rangeMeters())).append(',');
            builder.append("\"azimuthMinRadians\":")
                    .append(jsonNumber(target.azimuthMinRadians())).append(',');
            builder.append("\"azimuthMaxRadians\":")
                    .append(jsonNumber(target.azimuthMaxRadians())).append(',');
            builder.append("\"elevationMinRadians\":")
                    .append(jsonNumber(target.elevationMinRadians())).append(',');
            builder.append("\"elevationMaxRadians\":")
                    .append(jsonNumber(target.elevationMaxRadians())).append(',');
            builder.append("\"rangeMinMeters\":")
                    .append(jsonNumber(target.rangeMinMeters())).append(',');
            builder.append("\"rangeMaxMeters\":")
                    .append(jsonNumber(target.rangeMaxMeters())).append(',');
            builder.append("\"power\":").append(jsonNumber(target.power())).append(',');
            builder.append("\"snr\":").append(jsonNumber(target.snr())).append(',');
            builder.append("\"radialVelocity\":")
                    .append(jsonNumber(target.radialVelocity())).append(',');
            builder.append("\"confidence\":").append(jsonNumber(target.confidence())).append(',');
            appendRadarAttributesJson(builder, target.attributes());
            builder.append(",\"cellCount\":").append(target.cellCount());
            builder.append('}');
        }
    }

    private static void appendRadarAttributesJson(
            StringBuilder builder,
            RadarTargetAttributes attributes
    ) {
        RadarTargetAttributes safe = attributes == null
                ? RadarTargetAttributes.UNKNOWN : attributes;
        builder.append("\"faction\":\"").append(safe.faction()).append("\",");
        builder.append("\"targetType\":\"").append(safe.targetType()).append("\",");
        builder.append("\"threatLevel\":").append(jsonNumber(safe.threatLevel())).append(',');
        builder.append("\"displayName\":\"")
                .append(json(safe.displayName()))
                .append('"');
    }

    /**
     * Authoritative display targets for this frame. The projection itself lives in core
     * ({@link RadarDisplayProjection}) for the web viewer.
     * The spans are then handed to the per-radar {@link RadarTargetSpanRetention} so a
     * whole-hull element stays on the scope for its hold time instead of flashing for the one
     * frame in which the beam happened to cross the ship.
     */
    private List<RadarTargetSpan> radarDisplayTargets(
            RadarQuery query,
            RadarQueryResult result,
            double sectorAzimuth,
            double sectorElevation
    ) {
        return targetSpanRetention(result.radarId()).update(
                System.nanoTime(),
                RadarDisplayProjection.spans(query, result, sectorAzimuth, sectorElevation)
        );
    }

    /** Held display elements of an already-projected frame (search controller output). */
    private List<RadarTargetSpan> radarDisplayTargets(
            String radarId,
            List<RadarTargetSpan> projectedSpans
    ) {
        return targetSpanRetention(radarId).update(System.nanoTime(), projectedSpans);
    }

    private RadarTargetSpanRetention targetSpanRetention(String radarId) {
        return targetSpanRetentions.computeIfAbsent(
                radarId == null ? "" : radarId, id -> new RadarTargetSpanRetention()
        );
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static void appendRadarExtentCells(StringBuilder builder, RadarEcho echo) {
        builder.append("\"extentCells\":[");
        for (int index = 0; index < echo.extentCells().size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            RadarEcho.ExtentCell cell = echo.extentCells().get(index);
            builder.append('{');
            builder.append("\"azimuthRadians\":").append(jsonNumber(cell.azimuthRadians())).append(',');
            builder.append("\"elevationRadians\":").append(jsonNumber(cell.elevationRadians())).append(',');
            builder.append("\"rangeMeters\":").append(jsonNumber(cell.rangeMeters())).append(',');
            builder.append("\"power\":").append(jsonNumber(cell.power())).append(',');
            builder.append("\"directPower\":").append(jsonNumber(cell.directPower())).append(',');
            builder.append("\"reflectedPower\":").append(jsonNumber(cell.reflectedPower())).append(',');
            builder.append("\"reflectedRangeMeters\":")
                    .append(jsonNumber(cell.reflectedRangeMeters())).append(',');
            builder.append("\"clutterMasked\":").append(cell.clutterMasked());
            builder.append('}');
        }
        builder.append(']');
    }

    /** Live world ids known to the engine, sorted; the viewer world picker discovers them here. */
    private String terrainManifestJson(Map<String, String> query) {
        String world = stringQuery(query, "world", "main");
        if (!query.containsKey("nearX") || !query.containsKey("nearZ")) return terrainTiles.manifestJson(world);
        return terrainTiles.nearbyManifestJson(world,
                intQuery(query, "nearX", 0, -1000000, 1000000),
                intQuery(query, "nearZ", 0, -1000000, 1000000));
    }

    private String worldsJson() {
        java.util.List<String> ids = new java.util.ArrayList<>(lodServer.engine().worldIds());
        java.util.Collections.sort(ids);
        StringBuilder builder = new StringBuilder("{\"worlds\":[");
        for (int index = 0; index < ids.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append('\"').append(json(ids.get(index))).append('\"');
        }
        return builder.append("]}").toString();
    }

    private static String json(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String jsonNumber(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "0.0";
    }

    private static String jsonNumberOrNull(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "null";
    }

    private static void appendVectorJson(StringBuilder builder, Vec3d vector) {
        builder.append('[')
                .append(jsonNumber(vector.x())).append(',')
                .append(jsonNumber(vector.y())).append(',')
                .append(jsonNumber(vector.z())).append(']');
    }

    private static String drainJsonArray(ArrayDeque<String> values) {
        StringBuilder builder = new StringBuilder(Math.max(2, values.size() * 256));
        builder.append('[');
        boolean first = true;
        while (!values.isEmpty()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(values.removeFirst());
        }
        builder.append(']');
        return builder.toString();
    }

    @Override
    public void close() {
        stop();
        radarTrackManager.clear();
        requestExecutor.shutdownNow();
    }

    private record VisualBoxKey(int step, int boxX, int boxY, int boxZ, LodTerrainCell.Type type) {
    }

    private record VisualRunKey(int step, int boxX, int boxZ, LodTerrainCell.Type type) {
    }

    private static final class VisualBoxAccumulator {
        private final VisualBoxKey key;

        private VisualBoxAccumulator(VisualBoxKey key) {
            this.key = key;
        }

        private VisualBoxKey key() {
            return key;
        }

        private void add() {
        }
    }

    private record VisualBox(
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ,
            LodTerrainCell.Type type
    ) {
    }

    private record Request(
            String method,
            String path,
            Map<String, String> query,
            Map<String, String> headers,
            String body
    ) {
        static Request parse(String requestLine, Map<String, String> headers, String body) {
            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String target = parts.length > 1 ? parts[1] : "/";
            int queryStart = target.indexOf('?');
            String path = queryStart >= 0 ? target.substring(0, queryStart) : target;
            String rawQuery = queryStart >= 0 ? target.substring(queryStart + 1) : "";
            return new Request(
                    method.toUpperCase(Locale.ROOT), path, parseQuery(rawQuery),
                    headers == null ? Map.of() : headers,
                    body != null ? body : ""
            );
        }
    }

    private record Response(int statusCode, String statusText, String contentType, byte[] body, boolean textLike) {
        static Response html(int statusCode, String statusText, String body) {
            return textBody(statusCode, statusText, "text/html", body);
        }

        static Response json(int statusCode, String statusText, String body) {
            return textBody(statusCode, statusText, "application/json", body);
        }

        static Response text(int statusCode, String statusText, String body) {
            return textBody(statusCode, statusText, "text/plain", body);
        }

        static Response binary(int statusCode, String statusText, String contentType, byte[] body) {
            return new Response(statusCode, statusText, contentType, body, false);
        }

        private static Response textBody(int statusCode, String statusText, String contentType, String body) {
            return new Response(statusCode, statusText, contentType, body.getBytes(StandardCharsets.UTF_8), true);
        }
    }

    private static String viewerHtml() {
        StringBuilder builder = new StringBuilder(
                VIEWER_HTML_HEAD.length()
                        + VIEWER_HTML_SCRIPT_A.length()
                        + VIEWER_HTML_SCRIPT_A2.length()
                        + VIEWER_HTML_SCRIPT_B.length()
                        + VIEWER_HTML_SCRIPT_B2.length()
                        + VIEWER_HTML_SCRIPT_C.length()
                        + VIEWER_HTML_SCRIPT_D.length()
                        + VIEWER_HTML_TAIL.length()
        );
        String html = builder.append(VIEWER_HTML_HEAD)
                .append(VIEWER_HTML_SCRIPT_A)
                .append(VIEWER_HTML_SCRIPT_A2)
                .append(VIEWER_HTML_SCRIPT_B)
                .append(VIEWER_HTML_SCRIPT_B2)
                .append(VIEWER_HTML_SCRIPT_C)
                .append(VIEWER_HTML_SCRIPT_D)
                .append(VIEWER_HTML_TAIL)
                .toString();
        return html;
    }

    private static Response viewerJavascript() {
        String resource = "/simlib-viewer/terrain-streaming.js";
        try (InputStream input = LodDebugWebServer.class.getResourceAsStream(resource)) {
            if (input == null) {
                return Response.text(404, "Not Found", "Viewer asset is missing.");
            }
            return Response.textBody(
                    200,
                    "OK",
                    "application/javascript",
                    new String(input.readAllBytes(), StandardCharsets.UTF_8)
            );
        } catch (IOException error) {
            return Response.text(500, "Internal Server Error", "Failed to read viewer asset.");
        }
    }

    private String viewerHtmlWithRayDebug() {
        StringBuilder builder = new StringBuilder(
                VIEWER_HTML_HEAD.length()
                        + VIEWER_HTML_SCRIPT_A.length()
                        + VIEWER_HTML_SCRIPT_A2.length()
                        + VIEWER_HTML_SCRIPT_B.length()
                        + VIEWER_HTML_SCRIPT_B2.length()
                        + VIEWER_HTML_SCRIPT_C.length()
                        + VIEWER_HTML_SCRIPT_D.length()
                        + VIEWER_HTML_TAIL.length()
                        + VIEWER_HTML_RAY_DEBUG_JS.length()
        );
        return builder.append(VIEWER_HTML_HEAD)
                .append(VIEWER_HTML_SCRIPT_A)
                .append(VIEWER_HTML_SCRIPT_A2)
                .append(VIEWER_HTML_SCRIPT_B)
                .append(VIEWER_HTML_SCRIPT_B2)
                .append(VIEWER_HTML_SCRIPT_C)
                .append(VIEWER_HTML_SCRIPT_D)
                .append(VIEWER_HTML_RAY_DEBUG_JS)
                .append(VIEWER_HTML_TAIL)
                .toString();
    }

    // ---- Ray Debug ----

    /// GET: generate rays server-side (hemisphere, random, or camera cone)
    private Response handleRayDebug(Map<String, String> query) {
        String worldId = stringQuery(query, "world", "main");
        double originX = doubleQuery(query, "x", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double originY = doubleQuery(query, "y", 64.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double originZ = doubleQuery(query, "z", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
        double maxDist = doubleQuery(query, "maxDist", 256.0, 1.0, 2048.0);
        int raysPerAxis = intQuery(query, "raysPerAxis", 8, 1, 64);
        int count = intQuery(query, "count", 0, 0, 4096);
        double opaqueThreshold = doubleQuery(query, "opaqueThreshold", 0.5, 0.01, 1.0);

        // camera-cone mode: cx, cy, cz, yaw, pitch, fov
        boolean coneMode = query.containsKey("cx") || query.containsKey("yaw");
        Vec3d origin = new Vec3d(originX, originY, originZ);
        List<OcclusionRayInput> inputs;
        if (coneMode) {
            double cx = doubleQuery(query, "cx", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
            double cy = doubleQuery(query, "cy", 64.0, -Double.MAX_VALUE, Double.MAX_VALUE);
            double cz = doubleQuery(query, "cz", 0.0, -Double.MAX_VALUE, Double.MAX_VALUE);
            double yaw = doubleQuery(query, "yaw", 0.0, -Math.PI * 2, Math.PI * 2);
            double pitch = doubleQuery(query, "pitch", 0.0, -Math.PI / 2, Math.PI / 2);
            double fovDeg = doubleQuery(query, "fov", 50.0, 10.0, 120.0);
            int coneRays = intQuery(query, "coneRays", 96, 8, 1024);
            inputs = generateConeRays(new Vec3d(cx, cy, cz), yaw, pitch, Math.toRadians(fovDeg), maxDist, coneRays);
        } else if (count > 0) {
            inputs = generateRandomRays(origin, maxDist, count);
        } else {
            inputs = generateHemisphereRays(origin, maxDist, raysPerAxis);
        }

        return jsonRayResults(worldId, inputs, opaqueThreshold, maxDist, originX, originY, originZ);
    }

    /// POST /api/debug/rays/batch: client submits rays as JSON, server queries occlusion
    private Response handleRayDebugBatch(String body) {
        // parse {rays:[{ox,oy,oz,tx,ty,tz},...], opaqueThreshold, world}
        String worldId = extractJsonString(body, "world", "main");
        double opaqueThreshold = extractJsonNumber(body, "opaqueThreshold", 0.5);
        double maxDist = extractJsonNumber(body, "maxDist", 256.0);

        List<OcclusionRayInput> inputs = new ArrayList<>();
        int raysStart = body.indexOf("\"rays\"");
        if (raysStart < 0) {
            return Response.json(400, "Bad Request", "{\"error\":\"missing rays array\"}");
        }
        int arrayStart = body.indexOf('[', raysStart);
        int arrayEnd = findMatchingBracket(body, arrayStart);
        if (arrayStart < 0 || arrayEnd < 0) {
            return Response.json(400, "Bad Request", "{\"error\":\"invalid rays array\"}");
        }
        String raysBody = body.substring(arrayStart + 1, arrayEnd);
        int pos = 0;
        while (pos < raysBody.length()) {
            int objStart = raysBody.indexOf('{', pos);
            if (objStart < 0) {
                break;
            }
            int objEnd = findMatchingBracket(raysBody, objStart);
            if (objEnd < 0) {
                break;
            }
            String obj = raysBody.substring(objStart, objEnd + 1);
            double ox = extractJsonNumber(obj, "ox", 0);
            double oy = extractJsonNumber(obj, "oy", 0);
            double oz = extractJsonNumber(obj, "oz", 0);
            double tx = extractJsonNumber(obj, "tx", 0);
            double ty = extractJsonNumber(obj, "ty", 0);
            double tz = extractJsonNumber(obj, "tz", 0);
            Vec3d origin = new Vec3d(ox, oy, oz);
            Vec3d target = new Vec3d(tx, ty, tz);
            if (OcclusionMath.finite(origin) && OcclusionMath.finite(target)
                    && OcclusionMath.length(origin, target) > OcclusionMath.EPSILON) {
                inputs.add(new OcclusionRayInput("r" + inputs.size(), origin, target, "", ""));
            }
            pos = objEnd + 1;
        }

        return jsonRayResults(worldId, inputs, opaqueThreshold, maxDist, Double.NaN, Double.NaN, Double.NaN);
    }

    private Response jsonRayResults(String worldId, List<OcclusionRayInput> inputs,
                                    double opaqueThreshold, double maxDist,
                                    double originX, double originY, double originZ) {
        if (inputs.isEmpty()) {
            return Response.json(200, "OK", "{\"origin\":[0,0,0],\"maxDist\":" + maxDist + ",\"rays\":[]}");
        }
        OcclusionBatchResult batchResult = lodServer.queryOcclusionBatch(
                worldId, new OcclusionBatchInput(new ArrayList<>(inputs), opaqueThreshold)
        );
        List<OcclusionRayResult> results = batchResult.results();

        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"origin\":[").append(format(originX)).append(',').append(format(originY)).append(',').append(format(originZ))
                .append("],\"maxDist\":").append(format(maxDist))
                .append(",\"rays\":[");
        Set<String> hitCells = new LinkedHashSet<>();
        int grid = lodServer.engine().terrainPages(worldId)==null ? 2 : 1;
        for (int i = 0; i < results.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            OcclusionRayInput in = inputs.get(i);
            OcclusionRayResult out = results.get(i);
            sb.append("{");
            sb.append("\"i\":").append(i).append(',');
            sb.append("\"ox\":").append(format(in.origin().x())).append(',');
            sb.append("\"oy\":").append(format(in.origin().y())).append(',');
            sb.append("\"oz\":").append(format(in.origin().z())).append(',');
            sb.append("\"tx\":").append(format(in.target().x())).append(',');
            sb.append("\"ty\":").append(format(in.target().y())).append(',');
            sb.append("\"tz\":").append(format(in.target().z())).append(',');
            sb.append("\"terrainComplete\":").append(out.terrainComplete()).append(',');
            boolean blocked = out.blocked();
            sb.append("\"blocked\":").append(blocked).append(',');
            sb.append("\"hitDist\":").append(format(out.hitDistance()));
            if (blocked) {
                sb.append(",\"hitType\":\"").append(json(out.occluderType().name())).append("\"");
                if (out.occluderId() != null) {
                    sb.append(",\"hitId\":\"").append(json(out.occluderId())).append("\"");
                }
                // hitDistance is absolute block distance (not fraction), normalize direction first
                double rdx = in.target().x() - in.origin().x();
                double rdy = in.target().y() - in.origin().y();
                double rdz = in.target().z() - in.origin().z();
                double rLen = Math.sqrt(rdx * rdx + rdy * rdy + rdz * rdz);
                double hitDist = out.hitDistance();
                double hx, hy, hz;
                if (rLen > 1e-9) {
                    hx = in.origin().x() + (rdx / rLen) * hitDist;
                    hy = in.origin().y() + (rdy / rLen) * hitDist;
                    hz = in.origin().z() + (rdz / rLen) * hitDist;
                } else {
                    hx = in.origin().x();
                    hy = in.origin().y();
                    hz = in.origin().z();
                }
                sb.append(",\"hx\":").append(format(hx));
                sb.append(",\"hy\":").append(format(hy));
                sb.append(",\"hz\":").append(format(hz));
                if (out.occluderType() == com.verr1.simlib.core.propagation.OccluderType.TERRAIN) {
                    int bx = (int)Math.floor(hx + Math.signum(rdx)*1e-7);
                    int by = (int)Math.floor(hy + Math.signum(rdy)*1e-7);
                    int bz = (int)Math.floor(hz + Math.signum(rdz)*1e-7);
                    int gx = bx>>2, gy = by>>2, gz = bz>>2;
                    int sx = (bx&3)/grid, sy = (by&3)/grid, sz = (bz&3)/grid;
                    hitCells.add(gx + "," + gy + "," + gz + "," + sx + "," + sy + "," + sz);
                }
            }
            sb.append('}');
        }
        sb.append("],\"hits\":[");
        boolean firstHit = true;
        for (String hc : hitCells) {
            if (!firstHit) sb.append(',');
            firstHit = false;
            String[] parts = hc.split(",");
            sb.append("{\"size\":").append(grid).append(",\"gx\":").append(parts[0])
              .append(",\"gy\":").append(parts[1])
              .append(",\"gz\":").append(parts[2])
              .append(",\"sx\":").append(parts.length > 3 ? parts[3] : "0")
              .append(",\"sy\":").append(parts.length > 4 ? parts[4] : "0")
              .append(",\"sz\":").append(parts.length > 5 ? parts[5] : "0")
              .append('}');
        }
        sb.append("]}");
        return Response.json(200, "OK", sb.toString());
    }

    /// Generate cone rays from camera position in view direction (matches frontend camera conventions)
    private static List<OcclusionRayInput> generateConeRays(Vec3d cameraPos, double yaw, double pitch,
                                                            double coneHalfAngle, double maxDist, int count) {
        List<OcclusionRayInput> inputs = new ArrayList<>();
        // frontend cameraForward = viewVectorToWorld(0,0,1):
        //   fwdX = cos(pitch)*sin(yaw), fwdY = sin(pitch), fwdZ = cos(pitch)*cos(yaw)
        double cosPitch = Math.cos(pitch), sinPitch = Math.sin(pitch);
        double cosYaw = Math.cos(yaw), sinYaw = Math.sin(yaw);
        double fwdX = cosPitch * sinYaw;
        double fwdY = sinPitch;
        double fwdZ = cosPitch * cosYaw;
        Vec3d forward = new Vec3d(fwdX, fwdY, fwdZ);

        // frontend right = viewVectorToWorld(1,0,0) = (cos(yaw), 0, -sin(yaw))
        Vec3d right = new Vec3d(cosYaw, 0, -sinYaw);

        // frontend up = viewVectorToWorld(0,1,0) = (-sinP*sinY, cosP, -sinP*cosY)
        Vec3d up = new Vec3d(-sinPitch * sinYaw, cosPitch, -sinPitch * cosYaw);

        // Generate rays in concentric rings for even coverage of the cone
        // First ray: exact center (forward direction)
        double fwdLen = Math.sqrt(forward.x() * forward.x() + forward.y() * forward.y() + forward.z() * forward.z());
        Vec3d centerTarget = new Vec3d(
                cameraPos.x() + forward.x() * maxDist / fwdLen,
                cameraPos.y() + forward.y() * maxDist / fwdLen,
                cameraPos.z() + forward.z() * maxDist / fwdLen
        );
        inputs.add(new OcclusionRayInput("cone_0", cameraPos, centerTarget, "", ""));
        int rayIdx = 1;

        // Remaining rays in concentric rings around center
        int rings = (int) Math.ceil(Math.sqrt((count - 1) / Math.PI));
        rings = Math.max(2, rings);
        for (int r = 0; r < rings && rayIdx < count; r++) {
            double ringFraction = (r + 1.0) / rings;
            double ringAngle = ringFraction * coneHalfAngle;
            int ringRays = (int) Math.ceil((r + 1) * Math.PI * 2);
            ringRays = Math.min(ringRays, count - rayIdx);
            for (int a = 0; a < ringRays && rayIdx < count; a++) {
                double azimuth = a * 2.0 * Math.PI / ringRays;
                double cosRing = Math.cos(ringAngle);
                double sinRing = Math.sin(ringAngle);
                // Direction in local space: z=forward (cone axis), x=right, y=up
                double lx = sinRing * Math.cos(azimuth);
                double ly = sinRing * Math.sin(azimuth);
                double lz = cosRing;
                // Transform to world using basis
                Vec3d dir = new Vec3d(
                        right.x() * lx + up.x() * ly + forward.x() * lz,
                        right.y() * lx + up.y() * ly + forward.y() * lz,
                        right.z() * lx + up.z() * ly + forward.z() * lz
                );
                double len = Math.sqrt(dir.x() * dir.x() + dir.y() * dir.y() + dir.z() * dir.z());
                if (len < 1e-9) {
                    continue;
                }
                Vec3d target = new Vec3d(
                        cameraPos.x() + dir.x() * maxDist / len,
                        cameraPos.y() + dir.y() * maxDist / len,
                        cameraPos.z() + dir.z() * maxDist / len
                );
                inputs.add(new OcclusionRayInput("cone_" + rayIdx, cameraPos, target, "", ""));
                rayIdx++;
            }
        }
        return inputs;
    }

    /// Simple JSON number extraction (no library dependency)
    private static double extractJsonNumber(String json, String key, double defaultValue) {
        String searchKey = "\"" + key + "\"";
        int keyPos = json.indexOf(searchKey);
        if (keyPos < 0) {
            return defaultValue;
        }
        int colonPos = json.indexOf(':', keyPos + searchKey.length());
        if (colonPos < 0) {
            return defaultValue;
        }
        int start = colonPos + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) {
            start++;
        }
        if (start >= json.length()) {
            return defaultValue;
        }
        int end = start;
        boolean hasDecimal = false;
        if (json.charAt(end) == '-') {
            end++;
        }
        while (end < json.length()) {
            char c = json.charAt(end);
            if (c >= '0' && c <= '9') {
                end++;
            } else if (c == '.' && !hasDecimal) {
                hasDecimal = true;
                end++;
            } else if (c == 'e' || c == 'E') {
                end++;
                if (end < json.length() && (json.charAt(end) == '+' || json.charAt(end) == '-')) {
                    end++;
                }
            } else {
                break;
            }
        }
        if (end == start) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(json.substring(start, end));
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private static String extractJsonString(String json, String key, String defaultValue) {
        String searchKey = "\"" + key + "\"";
        int keyPos = json.indexOf(searchKey);
        if (keyPos < 0) {
            return defaultValue;
        }
        int colonPos = json.indexOf(':', keyPos + searchKey.length());
        if (colonPos < 0) {
            return defaultValue;
        }
        int start = colonPos + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) {
            start++;
        }
        if (start >= json.length() || json.charAt(start) != '"') {
            return defaultValue;
        }
        int end = start + 1;
        while (end < json.length() && json.charAt(end) != '"') {
            if (json.charAt(end) == '\\') {
                end++; // skip escaped char
            }
            end++;
        }
        if (end >= json.length()) {
            return defaultValue;
        }
        return json.substring(start + 1, end).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static float[] extractJsonFloatArray(String json, String key) {
        String searchKey = "\"" + key + "\"";
        int keyPos = json.indexOf(searchKey);
        if (keyPos < 0) {
            return new float[0];
        }
        int colonPos = json.indexOf(':', keyPos + searchKey.length());
        if (colonPos < 0) {
            return new float[0];
        }
        int arrayStart = json.indexOf('[', colonPos + 1);
        int arrayEnd = findMatchingBracket(json, arrayStart);
        if (arrayStart < 0 || arrayEnd < 0) {
            return new float[0];
        }
        String arrayBody = json.substring(arrayStart + 1, arrayEnd).trim();
        if (arrayBody.isEmpty()) {
            return new float[0];
        }
        String[] parts = arrayBody.split(",");
        float[] values = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                values[i] = Float.parseFloat(parts[i].trim());
            } catch (NumberFormatException ignored) {
                values[i] = 0.0f;
            }
        }
        return values;
    }

    private static int findMatchingBracket(String s, int openPos) {
        if (openPos < 0 || openPos >= s.length()) {
            return -1;
        }
        char open = s.charAt(openPos);
        char close;
        if (open == '{') {
            close = '}';
        } else if (open == '[') {
            close = ']';
        } else {
            return -1;
        }
        int depth = 0;
        boolean inString = false;
        for (int i = openPos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (c == '"') {
                    inString = false;
                } else if (c == '\\') {
                    i++; // skip escaped
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String format(double value) {
        long rounded = Math.round(value * 100.0);
        return (rounded / 100.0) == Math.floor(rounded / 100.0)
                ? String.valueOf(Math.round(value))
                : String.format(Locale.US, "%.2f", value);
    }

    private static List<OcclusionRayInput> generateHemisphereRays(Vec3d origin, double maxDist, int raysPerAxis) {
        List<OcclusionRayInput> inputs = new ArrayList<>();
        double step = Math.PI / (2.0 * raysPerAxis);
        for (int az = 0; az < raysPerAxis * 4; az++) {
            double azimuth = az * 2.0 * Math.PI / (raysPerAxis * 4);
            for (int el = 0; el < raysPerAxis; el++) {
                double elevation = el * step + step * 0.5;
                double dx = Math.cos(elevation) * Math.cos(azimuth);
                double dy = Math.sin(elevation);
                double dz = Math.cos(elevation) * Math.sin(azimuth);
                Vec3d target = new Vec3d(
                        origin.x() + dx * maxDist,
                        origin.y() + dy * maxDist,
                        origin.z() + dz * maxDist
                );
                inputs.add(new OcclusionRayInput("hs_" + inputs.size(), origin, target, "", ""));
            }
        }
        return inputs;
    }

    private static List<OcclusionRayInput> generateRandomRays(Vec3d origin, double maxDist, int count) {
        List<OcclusionRayInput> inputs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            double theta = 2.0 * Math.PI * java.util.concurrent.ThreadLocalRandom.current().nextDouble();
            double phi = Math.acos(2.0 * java.util.concurrent.ThreadLocalRandom.current().nextDouble() - 1.0);
            double dx = Math.sin(phi) * Math.cos(theta);
            double dy = Math.cos(phi);
            double dz = Math.sin(phi) * Math.sin(theta);
            Vec3d target = new Vec3d(
                    origin.x() + dx * maxDist,
                    origin.y() + dy * maxDist,
                    origin.z() + dz * maxDist
            );
            inputs.add(new OcclusionRayInput("rnd_" + i, origin, target, "", ""));
        }
        return inputs;
    }

    private static final String VIEWER_HTML_RAY_DEBUG_JS = """
            // ---- ray debug (camera-following cone) ----
            window.simlibRayDebugMode = true;
            let rayDebugData = null;
            let rayDebugProgram = null;
            let rayDebugBuffer = null;
            let rayDebugVertexCount = 0;
            let coneRaysActive = false;
            let coneRaysInFlight = false;
            let highlightProgram = null;
            let highlightBuffer = null;
            let highlightVertexCount = 0;

            function createRayDebugProgram(glContext) {
              const vs = compileShader(glContext, glContext.VERTEX_SHADER, `
                attribute vec3 aPosition;
                attribute vec3 aColor;
                uniform vec3 uCamera;
                uniform vec2 uYaw;
                uniform vec2 uPitch;
                uniform vec2 uScale;
                uniform float uYOffset;
                uniform float uNear;
                uniform float uFar;
                varying vec3 vColor;
                varying float vViewZ;
                void main() {
                  vec3 d = aPosition - uCamera;
                  float x1 = d.x * uYaw.x - d.z * uYaw.y;
                  float z1 = d.x * uYaw.y + d.z * uYaw.x;
                  float y2 = d.y * uPitch.x - z1 * uPitch.y;
                  float z2 = d.y * uPitch.y + z1 * uPitch.x;
                  float zc = max(z2, 0.05);
                  // Standard perspective (1/z) depth: ndc z interpolates linearly in screen
                  // space, matching true hyperbolic view-z (the old linear-z was exact only
                  // at vertices, causing far-field z-fighting on oblique quads).
                  float ndcZ = (uFar + uNear) / (uFar - uNear)
                    - (2.0 * uFar * uNear) / ((uFar - uNear) * zc);
                  vViewZ = z2;
                  gl_Position = vec4(
                    uScale.x * x1,
                    uScale.y * y2 - uYOffset * zc,
                    ndcZ * zc,
                    zc
                  );
                  vColor = aColor;
                }
              `);
              const fs = compileShader(glContext, glContext.FRAGMENT_SHADER, `
                precision mediump float;
                varying vec3 vColor;
                varying float vViewZ;
                void main() {
                  if (vViewZ < 0.05) discard;
                  gl_FragColor = vec4(vColor, 0.3);
                }
              `);
              const program = glContext.createProgram();
              glContext.attachShader(program, vs);
              glContext.attachShader(program, fs);
              glContext.linkProgram(program);
              if (!glContext.getProgramParameter(program, glContext.LINK_STATUS)) {
                console.error('ray debug shader link:', glContext.getProgramInfoLog(program));
                return null;
              }
              return {
                program,
                positionLoc: glContext.getAttribLocation(program, 'aPosition'),
                colorLoc: glContext.getAttribLocation(program, 'aColor'),
                cameraLoc: glContext.getUniformLocation(program, 'uCamera'),
                yawLoc: glContext.getUniformLocation(program, 'uYaw'),
                pitchLoc: glContext.getUniformLocation(program, 'uPitch'),
                scaleLoc: glContext.getUniformLocation(program, 'uScale'),
                yOffsetLoc: glContext.getUniformLocation(program, 'uYOffset'),
                nearLoc: glContext.getUniformLocation(program, 'uNear'),
                farLoc: glContext.getUniformLocation(program, 'uFar')
              };
            }

            function applyRayProgramUniforms(glCtx, prg) {
              glCtx.uniform3f(prg.cameraLoc, camera.x, camera.y, camera.z);
              glCtx.uniform2f(prg.yawLoc, Math.cos(camera.yaw), Math.sin(camera.yaw));
              glCtx.uniform2f(prg.pitchLoc, Math.cos(camera.pitch), Math.sin(camera.pitch));
              const sceneWidth = Math.max(320, canvas.clientWidth);
              const sceneHeight = canvas.clientHeight;
              const focal = sceneFocal(sceneWidth);
              glCtx.uniform2f(prg.scaleLoc, 2.0 * focal / sceneWidth, 2.0 * focal / sceneHeight);
              glCtx.uniform1f(prg.yOffsetLoc, 0.12);
              glCtx.uniform1f(prg.nearLoc, NEAR_PLANE);
              glCtx.uniform1f(prg.farLoc, 200000.0);
            }

            function createHighlightProgram(glContext) {
              const vs = compileShader(glContext, glContext.VERTEX_SHADER, `
                attribute vec3 aPosition;
                attribute vec3 aColor;
                uniform vec3 uCamera;
                uniform vec2 uYaw;
                uniform vec2 uPitch;
                uniform vec2 uScale;
                uniform float uYOffset;
                uniform float uNear;
                uniform float uFar;
                varying vec3 vColor;
                varying float vViewZ;
                void main() {
                  vec3 d = aPosition - uCamera;
                  float x1 = d.x * uYaw.x - d.z * uYaw.y;
                  float z1 = d.x * uYaw.y + d.z * uYaw.x;
                  float y2 = d.y * uPitch.x - z1 * uPitch.y;
                  float z2 = d.y * uPitch.y + z1 * uPitch.x;
                  float zc = max(z2, 0.05);
                  // Standard perspective (1/z) depth: ndc z interpolates linearly in screen
                  // space, matching true hyperbolic view-z (the old linear-z was exact only
                  // at vertices, causing far-field z-fighting on oblique quads).
                  float ndcZ = (uFar + uNear) / (uFar - uNear)
                    - (2.0 * uFar * uNear) / ((uFar - uNear) * zc);
                  vViewZ = z2;
                  gl_Position = vec4(
                    uScale.x * x1,
                    uScale.y * y2 - uYOffset * zc,
                    ndcZ * zc,
                    zc
                  );
                  vColor = aColor;
                }
              `);
              const fs = compileShader(glContext, glContext.FRAGMENT_SHADER, `
                precision mediump float;
                varying vec3 vColor;
                varying float vViewZ;
                void main() {
                  if (vViewZ < 0.05) discard;
                  gl_FragColor = vec4(vColor, 1.0);
                }
              `);
              const program = glContext.createProgram();
              glContext.attachShader(program, vs);
              glContext.attachShader(program, fs);
              glContext.linkProgram(program);
              if (!glContext.getProgramParameter(program, glContext.LINK_STATUS)) {
                console.error('highlight shader link:', glContext.getProgramInfoLog(program));
                return null;
              }
              return {
                program,
                positionLoc: glContext.getAttribLocation(program, 'aPosition'),
                colorLoc: glContext.getAttribLocation(program, 'aColor'),
                cameraLoc: glContext.getUniformLocation(program, 'uCamera'),
                yawLoc: glContext.getUniformLocation(program, 'uYaw'),
                pitchLoc: glContext.getUniformLocation(program, 'uPitch'),
                scaleLoc: glContext.getUniformLocation(program, 'uScale'),
                yOffsetLoc: glContext.getUniformLocation(program, 'uYOffset'),
                nearLoc: glContext.getUniformLocation(program, 'uNear'),
                farLoc: glContext.getUniformLocation(program, 'uFar')
              };
            }

            async function fireRayCone() {
              if (coneRaysInFlight || gl === null) return;
              coneRaysInFlight = true;
              const fov = parseFloat(document.getElementById('ray-dbg-fov').value) || 50;
              const maxDist = parseFloat(document.getElementById('ray-dbg-r').value) || 256;
              const worldId = worldEl.value || 'main';
              // snapshot camera at button-press moment
              const cx = camera.x, cy = camera.y, cz = camera.z;
              const yaw = camera.yaw, pitch = camera.pitch;
              const coneRays = 128;
              try {
                const resp = await fetch('/api/debug/rays?world=' + encodeURIComponent(worldId)
                  + '&cx=' + cx.toFixed(1) + '&cy=' + cy.toFixed(1) + '&cz=' + cz.toFixed(1)
                  + '&yaw=' + yaw.toFixed(4) + '&pitch=' + pitch.toFixed(4)
                  + '&fov=' + fov + '&maxDist=' + maxDist + '&coneRays=' + coneRays,
                  { cache: 'no-store' });
                rayDebugData = await resp.json();
                uploadRayDebugLines(rayDebugData);
                uploadHighlightBoxes(rayDebugData);
                coneRaysActive = true;
                document.getElementById('ray-debug-btn').textContent = 'fire rays';
              } catch (err) {
                coneRaysActive = false;
                rayDebugVertexCount = 0;
                highlightVertexCount = 0;
                rayDebugData = null;
                document.getElementById('ray-debug-btn').textContent = 'Fire Rays';
                console.error('fire rays:', err);
              } finally {
                coneRaysInFlight = false;
              }
            }

            function uploadRayDebugLines(data) {
              if (!gl || !data || !data.rays || data.rays.length === 0) { rayDebugVertexCount = 0; return; }
              if (!rayDebugProgram) {
                rayDebugProgram = createRayDebugProgram(gl);
                if (!rayDebugProgram) { rayDebugVertexCount = 0; return; }
              }
              const vertices = [];
              for (const ray of data.rays) {
                const blocked = ray.blocked;
                const r = blocked ? 1.0 : 0.0;
                const g = blocked ? 0.0 : 1.0;
                const b = 0.0;
                const endX = blocked && ray.hx !== undefined ? ray.hx : ray.tx;
                const endY = blocked && ray.hy !== undefined ? ray.hy : ray.ty;
                const endZ = blocked && ray.hz !== undefined ? ray.hz : ray.tz;
                vertices.push(ray.ox, ray.oy, ray.oz, r, g, b);
                vertices.push(endX, endY, endZ, r, g, b);
              }
              if (!rayDebugBuffer) rayDebugBuffer = gl.createBuffer();
              gl.bindBuffer(gl.ARRAY_BUFFER, rayDebugBuffer);
              gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(vertices), gl.DYNAMIC_DRAW);
              rayDebugVertexCount = vertices.length / 6;
            }

            function uploadHighlightBoxes(data) {
              if (!gl || !data || !data.hits || data.hits.length === 0) { highlightVertexCount = 0; return; }
              if (!highlightProgram) {
                highlightProgram = createHighlightProgram(gl);
                if (!highlightProgram) { highlightVertexCount = 0; return; }
              }
              const Y = 1.0, G = 1.0, B = 0.0; // bright yellow
              const vertices = [];
              for (const hit of data.hits) {
                const gx = hit.gx, gy = hit.gy, gz = hit.gz;
                const sx = hit.sx || 0, sy = hit.sy || 0, sz = hit.sz || 0;
                const size = hit.size || 2;
                const x0 = gx * 4 + sx * size, x1 = x0 + size;
                const y0 = gy * 4 + sy * size, y1 = y0 + size;
                const z0 = gz * 4 + sz * size, z1 = z0 + size;
                // 12 edges of the box
                const edges = [
                  [x0,y0,z0, x1,y0,z0], [x0,y0,z1, x1,y0,z1],
                  [x0,y1,z0, x1,y1,z0], [x0,y1,z1, x1,y1,z1],
                  [x0,y0,z0, x0,y1,z0], [x1,y0,z0, x1,y1,z0],
                  [x0,y0,z1, x0,y1,z1], [x1,y0,z1, x1,y1,z1],
                  [x0,y0,z0, x0,y0,z1], [x1,y0,z0, x1,y0,z1],
                  [x0,y1,z0, x0,y1,z1], [x1,y1,z0, x1,y1,z1]
                ];
                for (const e of edges) {
                  vertices.push(e[0],e[1],e[2],Y,G,B);
                  vertices.push(e[3],e[4],e[5],Y,G,B);
                }
              }
              if (!highlightBuffer) highlightBuffer = gl.createBuffer();
              gl.bindBuffer(gl.ARRAY_BUFFER, highlightBuffer);
              gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(vertices), gl.DYNAMIC_DRAW);
              highlightVertexCount = vertices.length / 6;
            }

            function renderRayDebugLines() {
              if (!rayDebugProgram || rayDebugVertexCount <= 0) return;
              const glCtx = gl;
              glCtx.useProgram(rayDebugProgram.program);
              glCtx.enable(glCtx.BLEND);
              glCtx.blendFunc(glCtx.SRC_ALPHA, glCtx.ONE_MINUS_SRC_ALPHA);
              glCtx.bindBuffer(glCtx.ARRAY_BUFFER, rayDebugBuffer);
              glCtx.enableVertexAttribArray(rayDebugProgram.positionLoc);
              glCtx.vertexAttribPointer(rayDebugProgram.positionLoc, 3, glCtx.FLOAT, false, 24, 0);
              glCtx.enableVertexAttribArray(rayDebugProgram.colorLoc);
              glCtx.vertexAttribPointer(rayDebugProgram.colorLoc, 3, glCtx.FLOAT, false, 24, 12);
              applyRayProgramUniforms(glCtx, rayDebugProgram);
              glCtx.drawArrays(glCtx.LINES, 0, rayDebugVertexCount);
              glCtx.disable(glCtx.BLEND);
              glCtx.disableVertexAttribArray(rayDebugProgram.positionLoc);
              glCtx.disableVertexAttribArray(rayDebugProgram.colorLoc);
            }

            function renderHighlightBoxes() {
              if (!highlightProgram || highlightVertexCount <= 0) return;
              const glCtx = gl;
              glCtx.useProgram(highlightProgram.program);
              glCtx.disable(glCtx.DEPTH_TEST);
              glCtx.enable(glCtx.BLEND);
              glCtx.blendFunc(glCtx.SRC_ALPHA, glCtx.ONE_MINUS_SRC_ALPHA);
              glCtx.lineWidth(2.0);
              glCtx.bindBuffer(glCtx.ARRAY_BUFFER, highlightBuffer);
              glCtx.enableVertexAttribArray(highlightProgram.positionLoc);
              glCtx.vertexAttribPointer(highlightProgram.positionLoc, 3, glCtx.FLOAT, false, 24, 0);
              glCtx.enableVertexAttribArray(highlightProgram.colorLoc);
              glCtx.vertexAttribPointer(highlightProgram.colorLoc, 3, glCtx.FLOAT, false, 24, 12);
              applyRayProgramUniforms(glCtx, highlightProgram);
              glCtx.drawArrays(glCtx.LINES, 0, highlightVertexCount);
              glCtx.enable(glCtx.DEPTH_TEST);
              glCtx.disable(glCtx.BLEND);
              glCtx.lineWidth(1.0);
              glCtx.disableVertexAttribArray(highlightProgram.positionLoc);
              glCtx.disableVertexAttribArray(highlightProgram.colorLoc);
            }

            // Hook into existing draw
            const _originalDraw = draw;
            draw = function() {
              const ctxLost = !gl || gl.isContextLost();
              if (ctxLost) {
                updateStatus.connectionStatus = 'WebGL context lost';
                ctx.clearRect(0, 0, canvas.clientWidth, canvas.clientHeight);
                ctx.fillStyle = '#080b10';
                ctx.fillRect(0, 0, canvas.clientWidth, canvas.clientHeight);
                coneRaysActive = false;
                rayDebugVertexCount = 0;
                highlightVertexCount = 0;
                return;
              }
              _originalDraw();
              if (coneRaysActive && rayDebugData && rayDebugProgram && rayDebugVertexCount > 0) {
                try {
                  renderRayDebugLines();
                  if (highlightVertexCount > 0) renderHighlightBoxes();
                } catch (e) {
                  console.error('ray debug webgl error, clearing rays:', e);
                  coneRaysActive = false;
                  rayDebugVertexCount = 0;
                  highlightVertexCount = 0;
                  rayDebugData = null;
                }
              }
            };

            // clear rays
            function clearRays() {
              coneRaysActive = false;
              rayDebugVertexCount = 0;
              highlightVertexCount = 0;
              rayDebugData = null;
            }

            // Button: fire rays snapshot at current camera
            document.getElementById('ray-debug-btn').textContent = 'fire rays';
            document.getElementById('ray-debug-btn').addEventListener('click', function() {
              if (coneRaysActive && !coneRaysInFlight) {
                clearRays();
                this.textContent = 'fire rays';
              } else if (!coneRaysInFlight) {
                fireRayCone();
              }
            });

            let snapshotExportBusy = false;

            // Button: export snapshot
            async function exportSnapshot() {
              if (snapshotExportBusy) return;
              snapshotExportBusy = true;
              const btn = document.getElementById('snapshot-btn');
              const origText = btn.textContent;
              btn.textContent = 'fetching...';
              try {
                const worldId = worldEl.value || 'main';
                const resp = await fetch('/api/snapshot/terrain?world=' + encodeURIComponent(worldId));
                const terrainChunks = await resp.json();
                const snap = {
                  timestamp: new Date().toISOString(),
                  worldId: worldId,
                  terrainVersion: lastTerrainVersion || 0,
                  camera: {
                    x: camera.x, y: camera.y, z: camera.z,
                    yaw: camera.yaw, pitch: camera.pitch,
                    zoom: camera.zoom
                  },
                  terrainChunks: terrainChunks,
                  rays: rayDebugData || null,
                  config: {
                    fov: document.getElementById('ray-dbg-fov')?.value || '50',
                    maxDist: document.getElementById('ray-dbg-r')?.value || '256'
                  }
                };
                const blob = new Blob([JSON.stringify(snap, null, 2)], {type: 'application/json'});
                const url = URL.createObjectURL(blob);
                const a = document.createElement('a');
                a.href = url;
                a.download = 'lod-snapshot-' + snap.timestamp.replace(/[:.]/g, '-') + '.json';
                document.body.appendChild(a);
                a.click();
                document.body.removeChild(a);
                URL.revokeObjectURL(url);
              } catch (err) {
                console.error('export snapshot:', err);
              } finally {
                btn.textContent = origText;
                snapshotExportBusy = false;
              }
            }
            document.getElementById('snapshot-btn').addEventListener('click', exportSnapshot);
            """;

    private static final String VIEWER_HTML_HEAD = """
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <link rel="icon" href="data:,">
            <title>SimLib LOD Viewer</title>
            <style>
            :root { color-scheme: dark; font-family: Segoe UI, Arial, sans-serif; }
            html, body { height: 100%; }
            body { margin: 0; background: #080b10; color: #d9e6f2; overflow: hidden; display: flex; flex-direction: column; }
            #topwrap { flex: 0 0 auto; position: relative; z-index: 30; }
            #bar { min-height: 34px; display: flex; align-items: center; gap: 4px; padding: 0 8px; background: #111821; border-bottom: 1px solid #243143; box-sizing: border-box; overflow-x: auto; scrollbar-width: thin; }
            #bar button { flex: 0 0 auto; height: 24px; border: 1px solid #314056; background: #0d141d; color: #b9cbe0; cursor: pointer; font-size: 12px; padding: 0 8px; }
            #bar button.tab-btn.active { background: #1d2f45; color: #ffcf8a; border-color: #ff9f43; }
            #bar button.win-toggle.active { background: #1d2f45; color: #a9e9cf; border-color: #3f7d64; }
            #bar .sep { flex: 0 0 auto; width: 1px; height: 18px; background: #243143; margin: 0 4px; }
            #camera-status { flex: 0 0 auto; color: #b9cbe0; font-size: 12px; font-variant-numeric: tabular-nums; white-space: nowrap; }
            #status { flex: 0 0 auto; margin-left: auto; color: #93a7bb; font-size: 12px; white-space: nowrap; padding-left: 8px; }
            #tab-panel { display: none; background: #0d131b; border-bottom: 1px solid #1f2c3a; padding: 4px 8px; box-sizing: border-box; }
            #tab-panel.open { display: block; }
            .tab-page { display: none; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 12px; color: #b9cbe0; }
            .tab-page.active { display: flex; }
            .tab-page input, .tab-page select { background: #0b1018; color: #d9e6f2; border: 1px solid #314056; height: 22px; padding: 0 6px; font-size: 12px; }
            .tab-page input[type="checkbox"] { height: auto; padding: 0; accent-color: #ff9f43; }
            .tab-page input[type="range"] { height: auto; padding: 0; accent-color: #ff9f43; }
            .tab-page button { height: 22px; border: 1px solid #46627f; background: #162335; color: #d9e6f2; cursor: pointer; font-size: 12px; }
            #stage { flex: 1 1 auto; position: relative; min-height: 0; background: #080b10; }
            canvas { position: absolute; inset: 0; display: block; width: 100%; height: 100%; outline: none; }
            #view { cursor: crosshair; }
            #view.locked { cursor: none; }
            #overlay { pointer-events: none; }
            .float-win { position: fixed; z-index: 40; border: 1px solid #3a5573; box-shadow: 0 4px 16px rgba(0,0,0,0.55); }
            .float-title { height: 22px; box-sizing: border-box; padding: 0 3px 0 8px; background: #182738; color: #cfe2f5; font-size: 12px; line-height: 22px; cursor: move; user-select: none; display: flex; align-items: center; justify-content: space-between; gap: 6px; }
            .float-title-text { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
            .float-close { flex: 0 0 auto; width: 18px; height: 18px; border: 1px solid #46627f; background: #22344a; color: #d9e6f2; cursor: pointer; font-size: 11px; line-height: 1; padding: 0; }
            .float-body { position: absolute; inset: 22px 0 0 0; }
            .float-resize { position: absolute; right: 0; bottom: 0; width: 14px; height: 14px; cursor: nwse-resize; background: linear-gradient(135deg, transparent 50%, #46627f 50%); }
            #win-ships .float-body { background: rgba(8,12,18,0.92); overflow: auto; }
            #ship-table { border-collapse: collapse; width: 100%; font-size: 11px; color: #cfd8e3; }
            #ship-table th, #ship-table td { border-bottom: 1px solid #1c2836; padding: 2px 6px; text-align: left; white-space: nowrap; }
            #ship-table thead th { position: sticky; top: 0; background: #14202e; color: #9fc9e7; }
            #ship-table tr.ship-row:hover td { background: #1a2a3c; }
            #ship-table tr.ship-row.selected td { background: #2a3d2f; }
            </style>
            </head>
            <body>
            <div id="topwrap">
              <div id="bar">
                <button class="tab-btn" data-tab="world" title="世界与相机：world、地形分辨率、相机速度、清空世界">world</button>
                <button class="tab-btn" data-tab="objects" title="调试对象：demo 热源盒、旋转测试盒 (B)、VS 方块船、地形快照导出">objects</button>
                <button class="tab-btn" data-tab="ir" title="红外导引头：n×n CPU 帧分辨率">IR</button>
                <button class="tab-btn" data-tab="radar" title="雷达：模式/扫描/PRF/CFAR/IFF、干扰、发射、RWR 接收方块、调试导出">radar</button>
                <button class="tab-btn" data-tab="rays" title="遮挡射线调试：相机锥形射线束">rays</button>
                <button class="tab-btn" data-tab="guidance" title="导引仿真：场景开关、记录回放、相机发射">guidance</button>
                <button class="tab-btn" data-tab="carrier" title="载舰运动控制：预设与手动三轴速度/姿态">carrier</button>
                <span class="sep"></span>
                <button class="win-toggle active" data-win="win-ir" title="打开/关闭 IR 画面浮动窗口">IR win</button>
                <button class="win-toggle active" data-win="win-radar" title="打开/关闭雷达画面浮动窗口">radar win</button>
                <button class="win-toggle active" data-win="win-ships" title="打开/关闭船只列表浮动窗口">ships</button>
                <span id="camera-status">cam x=0.0 y=16.0 z=-36.0</span>
                <span id="status">connecting</span>
              </div>
              <div id="tab-panel">
                <div class="tab-page" id="tab-world">
                  <label>world <input id="world" value="main" size="12" list="world-list" title="世界 id；下拉候选来自 /api/worlds 的活跃世界发现（游戏内为 minecraft_overworld 等维度 id）"><datalist id="world-list"></datalist></label>
                  <label>resolution <select id="resolution"><option>8</option><option>16</option><option>32</option></select></label>
                  <label>terrain <select id="terrain-mode"><option value="shell">shell</option></select></label>
                  <label>speed <input id="camera-speed" type="number" value="12" min="0.1" step="1" size="5"></label>
                  <button id="clear">clear</button>
                </div>
                <div class="tab-page" id="tab-objects">
                  <button id="demo">demo pulse</button>
                  <button id="test-box" title="在相机前方放置旋转测试盒 (B)">test box</button>
                  <button id="block-ship" title="VS-style block faces mapped onto a sensor bounding box">block ship</button>
                  <button id="snapshot-btn">export snapshot</button>
                </div>
                <div class="tab-page" id="tab-ir">
                  <label title="实际 n×n CPU 导引头分辨率（4-1024），动态调整 IR 显示器帧尺寸"><input id="ir-resolution" type="number" value="64" min="4" max="1024" step="1" size="4"> IR n×n</label>
                  <label title="临时调试：只把与背景矩阵相同的像素显示为白色；冷于背景的实体面仍按自身绝对辐亮度显示"><input id="ir-white-bg" type="checkbox"> white bg</label>
                </div>
                <div class="tab-page" id="tab-radar">
                  <label>radar <select id="radar-mode"><option value="SRC">SRC</option><option value="PD">PD</option><option value="HDN">HDN</option><option value="ACM">ACM</option></select></label>
                  <label>scan <select id="radar-pattern"><option value="RASTER">RASTER</option><option value="WIDE_SECTOR">WIDE</option><option value="NARROW_SECTOR">NARROW</option><option value="VERTICAL">VERTICAL</option></select></label>
                  <label>sector°<input id="radar-sector" type="number" value="45" min="1" max="90" step="1" size="3"></label>
                  <label>prf <select id="radar-prf"><option value="">profile</option><option value="HPRF">HPRF</option><option value="MPRF">MPRF</option><option value="LPRF">LPRF</option></select></label>
                  <label title="服务端 CFAR 自适应门限；空=沿用 profile 设置"><input id="radar-cfar" type="checkbox" checked> CFAR</label>
                  <label title="生成目标的中立身份属性，服务端按 IFF 规则拒绝锁定友军">iff <select id="radar-iff"><option value="HOSTILE">HOSTILE</option><option value="FRIEND">FRIEND</option><option value="NEUTRAL">NEUTRAL</option><option value="UNKNOWN">UNKNOWN</option></select></label>
                  <button id="radar-jammer-btn" title="在相机前方放置/移除干扰源，触发距离与速度波门拖引">jammer</button>
                  <button id="radar-launch-btn" title="按当前火控解算请求发射许可，并持续下发中制导数据链 (L)">launch</button>
                  <button id="rwr-receiver-btn" title="在相机位置标记/移除一个 RWR 接收方块，后端按命中→敌我→功率→波段链路产生告警">rwr block</button>
                  <button id="radar-dump-btn" title="抓取雷达显示全部数据化日志 (R)：绘制层日志 + 后端帧历史 + 余晖画布">radar dump</button>
                </div>
                <div class="tab-page" id="tab-rays">
                  <button id="ray-debug-btn">cone rays</button>
                  <label>fov<input id="ray-dbg-fov" type="number" value="50" min="10" max="120" step="5" size="3"></label>
                  <label>r<input id="ray-dbg-r" type="number" value="256" min="16" max="2048" step="16" size="4"></label>
                </div>
                <div class="tab-page" id="tab-guidance" title="3D 导引平台：相机手动发射→逐帧记录→存为测试用例；load runs/play 回放；实时轨迹以折线叠加（船灰线、导弹锁定绿/失明黄），不落幽灵盒实体">
                  <button id="guidance-mode-btn" title="仿真开关：关闭=正常世界逻辑；打开=加载噪声地形+导弹模拟场景">guidance: off</button>
                  <label>runs dir <input id="guidance-runs-dir" value=".tmp/guidance-runs" size="20"></label>
                  <button id="guidance-load-runs">load runs</button>
                  <select id="guidance-run-select"></select>
                  <label>frame <input id="guidance-frame-slider" type="range" min="0" max="0" value="0" style="width:280px"></label>
                  <button id="guidance-play-btn">play</button>
                  <span id="guidance-frame-label">no run loaded</span>
                  <button id="guidance-launch-ir" title="从相机位置沿视线手动发射红外导弹：从发射开始记录，命中/触地/超时自爆后自动保存为测试用例(testcase-*.json)">launch IR (cam)</button>
                  <button id="guidance-launch-radar" title="从相机位置沿视线手动发射雷达导弹：从发射开始记录，命中/触地/超时自爆后自动保存为测试用例(testcase-*.json)">launch RADAR (cam)</button>
                  <button id="guidance-fc-btn" title="相机绑定火控雷达：开启后按当前相机位姿锁定目标并持续向共享数据链上行目标航迹；每 0.5 秒重发相机姿态">fc: off</button>
                  <button id="guidance-launch-datalink" title="发射无导引头数据链导弹：惯性导航+从共享数据链读取火控目标信息制导">launch DATALINK (cam)</button>
                  <button id="guidance-launch-sarh" title="发射半主动雷达弹：弹体无发射机，靠火控照明波束溅射目标制导">launch SARH (cam)</button>
                  <button id="guidance-launch-passive" title="发射反辐射弹：直接跟踪敌方雷达发射源">launch PASSIVE (cam)</button>
                  <span id="guidance-fc-status"></span>
                  <span id="guidance-launch-status"></span>
                </div>
                <div class="tab-page" id="tab-carrier" title="载舰（方块船）运动控制：静止/直航/转弯预设，或手动输入三轴速度与姿态角后 apply">
                  <span>carrier:</span>
                  <button id="carrier-static" title="载舰静止：三轴速度归零">static</button>
                  <button id="carrier-straight" title="载舰直航：按 speed 沿 yaw 方向匀速直航">straight</button>
                  <button id="carrier-turning" title="载舰转弯：按 speed 直航并以 yawRate 持续转向">turning</button>
                  <label>vx<input id="carrier-vx" type="number" value="0" step="1"></label>
                  <label>vy<input id="carrier-vy" type="number" value="0" step="1"></label>
                  <label>vz<input id="carrier-vz" type="number" value="0" step="1"></label>
                  <label>yaw&deg;<input id="carrier-yaw" type="number" value="0" step="5"></label>
                  <label>pitch&deg;<input id="carrier-pitch" type="number" value="0" step="1"></label>
                  <label>roll&deg;<input id="carrier-roll" type="number" value="0" step="1"></label>
                  <label>yawRate&deg;/s<input id="carrier-yawrate" type="number" value="8" step="1"></label>
                  <label>speed<input id="carrier-speed" type="number" value="12" step="1"></label>
                  <button id="carrier-apply" title="把左侧输入框的三轴速度与姿态角手动应用到载舰">apply</button>
                  <span id="carrier-status"></span>
                </div>
              </div>
            </div>
            <div id="stage">
              <canvas id="view" tabindex="0"></canvas>
              <canvas id="overlay"></canvas>
            </div>
            <div class="float-win" id="win-ir" style="left:12px;top:46px;width:300px;height:312px">
              <div class="float-title"><span class="float-title-text">IR seeker</span><button class="float-close" title="关闭（顶栏 IR win 重新打开）">×</button></div>
              <div class="float-body"></div>
              <div class="float-resize"></div>
            </div>
            <div class="float-win" id="win-radar" style="left:700px;top:46px;width:360px;height:452px">
              <div class="float-title"><span class="float-title-text">radar B-scope</span><button class="float-close" title="关闭（顶栏 radar win 重新打开）">×</button></div>
              <div class="float-body"></div>
              <div class="float-resize"></div>
            </div>
            <div class="float-win" id="win-ships" style="left:12px;top:370px;width:520px;height:260px">
              <div class="float-title"><span class="float-title-text">ships / entities</span><button class="float-close" title="关闭（顶栏 ships 重新打开）">×</button></div>
              <div class="float-body">
                <table id="ship-table">
                  <thead><tr><th>id</th><th>type</th><th>pos x,y,z</th><th>size</th><th>m/s</th><th>faces</th><th>signal tot/peak</th></tr></thead>
                  <tbody id="ship-table-body"></tbody>
                </table>
              </div>
              <div class="float-resize"></div>
            </div>
            <script>
            """;

    private static final String VIEWER_HTML_SCRIPT_A = """
            // State-changing endpoints require the X-Simlib-Write header (CSRF guard):
            // same-origin requests get it here; cross-origin pages cannot add custom
            // headers without a CORS preflight the server never answers.
            const simlibNativeFetch = window.fetch.bind(window);
            window.fetch = (input, init) => {
              const merged = Object.assign({}, init);
              merged.headers = Object.assign({}, merged.headers, { 'X-Simlib-Write': '1' });
              return simlibNativeFetch(input, merged);
            };
            const canvas = document.getElementById('view');
            const overlay = document.getElementById('overlay');
            const ctx = overlay.getContext('2d');
            const statusEl = document.getElementById('status');
            const cameraStatusEl = document.getElementById('camera-status');
            const worldEl = document.getElementById('world');
            const resEl = document.getElementById('resolution');
            const terrainModeEl = document.getElementById('terrain-mode');
            const speedEl = document.getElementById('camera-speed');
            // 实际 n×n CPU 导引头分辨率输入，仅影响 /api/sensor/frame 的 n。
            const irResolutionEl = document.getElementById('ir-resolution');
            const irWhiteBgEl = document.getElementById('ir-white-bg');
            let lastSnapshot = null;
            let lastSnapshotFetchMs = 0;
            const SNAPSHOT_MIN_INTERVAL_MS = 66;
            let terrainMeshFaces = [];
            let lastWorldId = worldEl.value || 'main';
            let lastWorldVersion = 0;
            let lastTerrainVersion = -1;
            let lastEntityStaticVersion = -1;
            let terrainIndexInFlight = false;
            let terrainSyncQueued = false;
            let lastTerrainPageKey = '';
            let lastTerrainSyncTime = 0;
            let terrainSyncTimer = 0;
            let lastIrFrame = null;
            let irRasterCanvas = null;
            let irWhiteBackgroundDebug = false;
            let irRasterFrame = null;
            let irLastAgcScale = 0;
            // 亚像素追踪标记（纯显示层）：把每帧服务端质心量测世界锚定，渲染帧间按当前
            // 相机位姿重新投影，门控内平滑、门外瞬时切换；无质心时按锚点惯性外推。
            let irTrackDir = null;
            let irTrackCoast = 0;
            // 取帧时的相机位姿：标记按它投影，与显示的栅格严格对齐（栅格本身也是该位姿
            // 渲染的）；下一帧到达前两者一起静止，到达后一起滑动。
            let irTrackPose = null;
            const IR_TRACK_GATE_PIXELS = 4.0;
            const IR_TRACK_COAST_LIMIT = 12;
            const IR_TRACK_BLEND = 0.45;
            function irUvToWorldDir(u, v, fovDeg, yaw, pitch) {
              const tanHalf = Math.tan(fovDeg * Math.PI / 360);
              const pitchCos = Math.cos(pitch), pitchSin = Math.sin(pitch);
              const dy = (1 - v * 2) * tanHalf * pitchCos + 1 * pitchSin;
              const z1 = -(1 - v * 2) * tanHalf * pitchSin + 1 * pitchCos;
              const vx = (u * 2 - 1) * tanHalf;
              const yawCos = Math.cos(yaw), yawSin = Math.sin(yaw);
              const wx = vx * yawCos + z1 * yawSin;
              const wz = -vx * yawSin + z1 * yawCos;
              const l = Math.hypot(wx, dy, wz) || 1;
              return [wx / l, dy / l, wz / l];
            }
            function irWorldDirToUv(dir, pose) {
              const yawCos = Math.cos(pose.yaw), yawSin = Math.sin(pose.yaw);
              const x1 = dir[0] * yawCos - dir[2] * yawSin;
              const z1 = dir[0] * yawSin + dir[2] * yawCos;
              const pitchCos = Math.cos(pose.pitch), pitchSin = Math.sin(pose.pitch);
              const vy = dir[1] * pitchCos - z1 * pitchSin;
              const vz = dir[1] * pitchSin + z1 * pitchCos;
              if (vz <= 1e-6) return null;
              const tanHalf = Math.tan(pose.fov * Math.PI / 360);
              const u = (x1 / vz / tanHalf + 1) * 0.5;
              const v = (1 - vy / vz / tanHalf) * 0.5;
              if (!Number.isFinite(u) || !Number.isFinite(v)) return null;
              return [u, v];
            }
            function updateIrTrackMarker(frame) {
              if (!frame || frame.ok === false || !Array.isArray(frame.radiance)) {
                irTrackDir = null;
                irTrackCoast = 0;
                return;
              }
              const hasMeas = frame.hasCentroid
                && Number.isFinite(frame.centroidU) && Number.isFinite(frame.centroidV);
              irTrackPose = { yaw: camera.yaw, pitch: camera.pitch, fov: sensorFovDegrees() };
              if (hasMeas) {
                const meas = irUvToWorldDir(frame.centroidU, frame.centroidV, irTrackPose.fov, irTrackPose.yaw, irTrackPose.pitch);
                if (irTrackDir) {
                  const pred = irWorldDirToUv(irTrackDir, irTrackPose);
                  const fw = Math.max(1, frame.width || 1);
                  const fh = Math.max(1, frame.height || 1);
                  const dxPx = pred ? (frame.centroidU - pred[0]) * fw : 1e9;
                  const dyPx = pred ? (frame.centroidV - pred[1]) * fh : 1e9;
                  if (pred && dxPx * dxPx + dyPx * dyPx <= IR_TRACK_GATE_PIXELS * IR_TRACK_GATE_PIXELS) {
                    const nx = irTrackDir[0] + IR_TRACK_BLEND * (meas[0] - irTrackDir[0]);
                    const ny = irTrackDir[1] + IR_TRACK_BLEND * (meas[1] - irTrackDir[1]);
                    const nz = irTrackDir[2] + IR_TRACK_BLEND * (meas[2] - irTrackDir[2]);
                    const nl = Math.hypot(nx, ny, nz) || 1;
                    irTrackDir = [nx / nl, ny / nl, nz / nl];
                  } else {
                    irTrackDir = meas;
                  }
                } else {
                  irTrackDir = meas;
                }
                irTrackCoast = 0;
              } else if (irTrackDir) {
                irTrackCoast++;
                if (irTrackCoast > IR_TRACK_COAST_LIMIT) {
                  irTrackDir = null;
                  irTrackCoast = 0;
                }
              }
            }
            let lastRadarFrame = null;
            let lastRadarFrameReceivedAt = 0;
            let radarScopeMode = 'SRC';
            let radarPatternMode = 'RASTER';
            let radarSectorDegrees = 45;
            // Backend processing controls. Empty pulse mode means "use the server profile".
            let radarPulseMode = '';
            let radarCfarEnabled = true;
            let radarIffFaction = 'HOSTILE';
            let radarJammerActive = false;
            let rwrReceiverActive = false;
            // Authoritative backend panels; the client only renders what these contain.
            let radarWorldTracks = [];
            let radarRwrWarnings = [];
            // Marked-block RWR chain: alert verdicts plus the resolved antenna count.
            let rwrReceiverAlerts = [];
            let rwrReceiverCount = 0;
            let rwrReceiverAlertedCount = 0;
            let radarWeapons = [];
            let radarWeaponId = null;
            let radarPanelInFlight = false;
            let radarPanelLastFetch = 0;
            let radarLockTargetId = null;
            let radarLockTrack = null;
            let radarLockMode = 'LOST';
            let radarLockTrackInFlight = false;
            let lastSensorTiming = null;
            let lastObserverTerrainTopY = Number.NaN;
            let observerBelowLocalTerrainTop = false;
            let sensorFrameInFlight = false;
            let lastSensorFetchTime = 0;
            let sensorRequestSeq = 0;
            let cameraSpawnInitializedWorld = '';
            let waitingForChanges = false;
            let demoTick = 0;
            let lastFrame = performance.now();
            let glRenderer = null;
            let lastViewerDebugPostMs = 0;
            let viewerDebugInFlight = false;
            const VERSION_WAIT_MS = 25000;
            const MAX_TERRAIN_INDEX_CHUNKS = 65536;
            const TERRAIN_VIEW_RADIUS_BLOCKS = 256;
            const TERRAIN_PAGE_CHUNK_STRIDE = 4;
            const TERRAIN_SYNC_MIN_INTERVAL_MS = 1200;
            const TERRAIN_FETCH_BATCH_CHUNKS = 12;
            const TERRAIN_FETCH_CONCURRENCY = 1;
            const TERRAIN_UPLOAD_DELAY_MS = 350;
            const TERRAIN_CELL_SIZE = 4;
            const TERRAIN_TYPES = ['EMPTY', 'SOLID', 'SURFACE', 'PARTIAL', 'CANOPY', 'FLUID'];
            const TERRAIN_SUBDIVIDED_TYPES = new Set(['SURFACE', 'PARTIAL']);
            const TERRAIN_SUBDIVISION = 2;
            const TERRAIN_CACHE_DB = 'simlib-lod-terrain-v3';
            const TERRAIN_CACHE_STORE = 'chunks';
            const GLOBAL_MERGE_AFTER_CHUNKS = 500;
            const NEAR_PLANE = 0.2;
            const IR_FRAME_INTERVAL_MS = 50;
            const IR_DISPLAY_RADIANCE_SCALE = 0.0025;
            const SENSOR_BASE_HALF_FOV_RADIANS = 35 * Math.PI / 180;
            const TEST_BOX_ID = 'camera-test-box';
            const TEST_BOX_SIZE = [100, 30, 40];
            const TEST_BOX_DISTANCE = 180;
            const TEST_BOX_ROTATION_RPM = 10;
            const TEST_BOX_ROTATION_RAD_PER_SEC = TEST_BOX_ROTATION_RPM * Math.PI * 2 / 60;
            const BLOCK_SHIP_ID = 'vs-demo-block-ship';
            const BLOCK_SHIP_DISTANCE = 220;
            const debugViewParams = new URLSearchParams(window.location.search);
            // ?viewerDebug=1 re-enables the ~10 Hz /api/debug/viewer-frame POSTs
            // (face-level per-entity diagnostics); default off to keep the scene cheap.
            const viewerDebugPostEnabled = debugViewParams.get('viewerDebug') === '1';
            // 启动项直达：?world=guidance-range 直接选中对应世界，走与正常 viewer 完全相同的加载链路。
            const urlWorld = debugViewParams.get('world');
            if (urlWorld && urlWorld.trim()) {
              worldEl.value = urlWorld.trim();
            }
            // 世界发现：/api/worlds 列出后端全部活跃世界 id 并填进 world 输入框的候选下拉，
            // 游戏内各维度（minecraft_overworld 等）不再需要手背 id；周期刷新跟上世界增删。
            // 输入框默认值 "main" 只是离线/预览世界的占位，游戏内
            // 世界是 minecraft_overworld —— 以前只填 datalist 不自动切换，用户打开页面不手动
            // 选世界就永远看着空 main，地形/船全部“加载不出来”。现在只要用户没带 ?world=
            // 且没手动改过输入框，占位 main 优先让位于已加载的主世界。
            let worldManuallySet = Boolean(urlWorld && urlWorld.trim());
            worldEl.addEventListener('input', () => { worldManuallySet = true; });
            async function refreshWorldList(initial = false) {
              try {
                const resp = await fetch('/api/worlds', { cache: 'no-store' });
                if (!resp.ok) return;
                const data = await resp.json();
                const list = document.getElementById('world-list');
                if (!list || !data || !Array.isArray(data.worlds) || data.worlds.length === 0) return;
                list.innerHTML = '';
                for (const id of data.worlds) {
                  const opt = document.createElement('option');
                  opt.value = id;
                  list.appendChild(opt);
                }
                // A previous page can leave an empty "main" in the live world set.
                const overworld = data.worlds.find(id => id === 'minecraft_overworld')
                  || data.worlds.find(id => id.includes('overworld'));
                if (!worldManuallySet && (!data.worlds.includes(worldEl.value)
                    || (worldEl.value === 'main' && overworld))) {
                  const preferred = overworld || data.worlds[0];
                  worldEl.value = preferred;
                  if (initial) {
                    lastWorldId = preferred;
                    if (debugCameraRequested) cameraSpawnInitializedWorld = preferred;
                  } else {
                    worldEl.dispatchEvent(new Event('change'));
                  }
                }
              } catch (err) { /* 世界列表失败不影响主加载链路 */ }
            }
            const initialWorldList = refreshWorldList(true);
            setInterval(refreshWorldList, 5000);
            function debugViewNumber(name, fallback) {
              // URLSearchParams.get returns null when the parameter is absent; Number(null) is 0,
              // which would defeat the NaN fallback and pin the radar sweep override at 0 degrees.
              const raw = debugViewParams.get(name);
              if (raw === null) return fallback;
              const parsed = Number(raw);
              return Number.isFinite(parsed) ? parsed : fallback;
            }
            const debugCameraRequested = ['cameraX', 'cameraY', 'cameraZ', 'cameraYaw', 'cameraPitch']
              .some(name => debugViewParams.has(name));
            const debugSweepAzimuth = debugViewNumber('sweepAzimuth', Number.NaN);
            const camera = {
              x: debugViewNumber('cameraX', 0),
              y: debugViewNumber('cameraY', 16),
              z: debugViewNumber('cameraZ', -36),
              yaw: debugViewNumber('cameraYaw', 0),
              pitch: debugViewNumber('cameraPitch', -0.38),
              zoom: 1
            };
            if (debugCameraRequested) cameraSpawnInitializedWorld = worldEl.value || 'main';
            const keys = new Set();
            const pointer = { locked: false, inputStatus: 'mouse free' };
            let sceneTimeSeconds = 0;

            function resize() {
              const dpr = window.devicePixelRatio || 1;
              canvas.width = Math.floor(canvas.clientWidth * dpr);
              canvas.height = Math.floor(canvas.clientHeight * dpr);
              overlay.width = canvas.width;
              overlay.height = canvas.height;
              ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
            }
            window.addEventListener('resize', resize);
            resize();
            // The 3D terrain/entity view is GPU-resident by design (non-simulation
            // path): prefer the high-performance GPU and keep the CPU canvas fallback
            // strictly as a last resort when WebGL is genuinely unavailable.
            const gl = canvas.getContext('webgl2', { antialias: false, alpha: false, powerPreference: 'high-performance' })
              || canvas.getContext('webgl', { antialias: false, alpha: false, powerPreference: 'high-performance' });
            let glInitError = '';
            if (!gl) {
              glInitError = 'no-webgl-context';
              console.error('simlib viewer: canvas.getContext(webgl2/webgl) returned null — WebGL is unavailable in this browser/device; the 3D terrain view cannot render (the IR window keeps working because it is server-computed).');
            }
            try {
              glRenderer = createWebGlRenderer(gl);
              if (!glRenderer) glInitError = glInitError || 'program-link-failed';
            } catch (err) {
              glRenderer = null;
              glInitError = (err && err.message) || String(err);
              console.error('simlib viewer: WebGL renderer init failed:', err);
            }

            function isTypingTarget() {
              const tag = document.activeElement && document.activeElement.tagName;
              return tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA';
            }

            // Sensor polling activity gates: server-computed IR/radar frames carry a
            // real CPU ray budget per request, so they only run while a visible
            // consumer exists. floatWins/activeTab/fcEnabled live in later script
            // blocks and are always initialised before the first frame runs.
            function irWindowOpen() {
              const win = floatWins['win-ir'];
              return !!(win && win.open);
            }

            function radarPollingActive() {
              const win = floatWins['win-radar'];
              return !!(win && win.open) || activeTab === 'radar'
                || !!radarLockTargetId || !!radarWeaponId || !!fcEnabled;
            }

            window.addEventListener('keydown', event => {
              if (isTypingTarget()) return;
              const key = event.key.toLowerCase();
              if (key === 'b' && !event.repeat) {
                placeTestBoxAtCamera();
                event.preventDefault();
                return;
              }
              if (key === 'm' && !event.repeat) {
                radarScopeMode = radarScopeMode === 'PD' ? 'SRC' : 'PD';
                const modeEl = document.getElementById('radar-mode');
                if (modeEl) modeEl.value = radarScopeMode;
                lastRadarFetchTime = Number.NEGATIVE_INFINITY;
                event.preventDefault();
                return;
              }
              if (key === 'l' && !event.repeat) {
                toggleRadarLock();
                event.preventDefault();
                return;
              }
              if (key === 'r' && !event.repeat) {
                exportRadarDebugDump();
                event.preventDefault();
                return;
              }
              if (['w','a','s','d','q','e','shift',' '].includes(key)) {
                keys.add(key);
                event.preventDefault();
              }
            });

            window.addEventListener('keyup', event => {
              keys.delete(event.key.toLowerCase());
            });

            canvas.addEventListener('pointerdown', event => {
              event.preventDefault();
              lockMouse();
            });

            document.addEventListener('mousemove', event => {
              if (!pointer.locked) return;
              camera.yaw += event.movementX * 0.0028;
              camera.pitch = clamp(camera.pitch - event.movementY * 0.0024, -1.45, 1.25);
            });

            document.addEventListener('pointerlockchange', () => {
              pointer.locked = document.pointerLockElement === canvas;
              pointer.inputStatus = pointer.locked ? 'mouse locked' : 'mouse free';
              canvas.classList.toggle('locked', pointer.locked);
              updateStatus();
            });

            document.addEventListener('pointerlockerror', () => {
              pointer.locked = false;
              pointer.inputStatus = 'mouse unavailable';
              canvas.classList.remove('locked');
              updateStatus();
            });

            canvas.addEventListener('wheel', event => {
              camera.zoom = clamp(camera.zoom * Math.exp(-event.deltaY * 0.001), 0.35, 2.8);
              event.preventDefault();
            }, { passive: false });

            document.addEventListener('visibilitychange', () => {
              lastFrame = performance.now();
              if (!document.hidden) {
                terrainSyncQueued = false;
                scheduleTerrainSync(true);
              }
            });

            function lockMouse() {
              canvas.focus({ preventScroll: true });
              if (!canvas.requestPointerLock) {
                pointer.inputStatus = 'mouse unavailable';
                updateStatus();
                return;
              }
              try {
                const result = canvas.requestPointerLock({ unadjustedMovement: true });
                if (result && typeof result.catch === 'function') {
                  result.catch(() => canvas.requestPointerLock());
                }
              } catch (err) {
                try {
                  canvas.requestPointerLock();
                } catch (ignored) {
                  pointer.inputStatus = 'mouse unavailable';
                  updateStatus();
                }
              }
            }

            document.getElementById('clear').onclick = () => {
              fetch('/api/clear?world=' + encodeURIComponent(worldEl.value));
            };
            document.getElementById('demo').onclick = () => {
              const t = demoTick++;
              const x = Math.sin(t * 0.35) * 14;
              const z = Math.cos(t * 0.22) * 10;
              const temperatureKelvin = 300 + Math.abs(Math.sin(t * 0.4)) * 400;
              const min = [x - 2, 0, z - 2].join(',');
              const max = [x + 2, 4, z + 2].join(',');
              fetch('/api/put/box?world=' + encodeURIComponent(worldEl.value)
                + '&id=demo-box&min=' + encodeURIComponent(min)
                + '&max=' + encodeURIComponent(max)
                + '&temperatureKelvin=' + temperatureKelvin.toFixed(2)
                + '&glow=1&depth=0.35');
            };
            document.getElementById('test-box').onclick = placeTestBoxAtCamera;
            document.getElementById('block-ship').onclick = placeBlockShipAtCamera;
            worldEl.addEventListener('change', () => {
              resetWorldCache(worldEl.value || 'main');
              loadWorld()
                .then(() => scheduleTerrainSync(true))
                .catch(() => updateStatus('disconnected'));
            });
            resEl.addEventListener('change', () => {
              loadWorld().catch(() => updateStatus('disconnected'));
            });
            terrainModeEl.addEventListener('change', () => {
              resetTerrainCache();
              scheduleTerrainSync(true);
            });
            irResolutionEl.addEventListener('change', () => {
              irResolutionEl.value = seekerResolutionNN();
              sensorRequestSeq++;
              lastSensorFetchTime = Number.NEGATIVE_INFINITY;
              lastIrFrame = null;
              irRasterCanvas = null;
              irRasterFrame = null;
            });
            irWhiteBgEl.addEventListener('change', () => {
              irWhiteBackgroundDebug = irWhiteBgEl.checked;
              irRasterCanvas = null;
              irRasterFrame = null;
            });

            function seekerResolutionNN() {
              const parsed = Math.floor(Number(irResolutionEl && irResolutionEl.value));
              if (!Number.isFinite(parsed)) return 16;
              return Math.max(4, Math.min(1024, parsed));
            }

            async function loadWorld() {
              const worldId = worldEl.value || 'main';
              const world = encodeURIComponent(worldId);
              const resolution = encodeURIComponent(resEl.value || '8');
              const controller = new AbortController();
              const timeoutId = setTimeout(() => controller.abort(), 10000);
              try {
                const response = await fetch('/api/world?world=' + world
                  + '&resolution=' + resolution
                  + '&maxEntities=4096'
                  + '&viewerX=' + encodeURIComponent(formatQueryNumber(camera.x))
                  + '&viewerZ=' + encodeURIComponent(formatQueryNumber(camera.z))
                  + '&maxTerrainCells=0', { cache: 'no-store', signal: controller.signal });
                clearTimeout(timeoutId);
                const snapshot = await response.json();
                if (worldId !== (worldEl.value || 'main')) return;
                const snapshotTimeSeconds = performance.now() / 1000;
                for (const entity of snapshot.entities || []) {
                  entity.poseClientTimeSeconds = snapshotTimeSeconds;
                }
                if (cameraSpawnInitializedWorld !== worldId) {
                  // In-game the loaded terrain clusters around the PLAYERS, not world origin:
                  // spawning the camera at (0, y, 0) when the player is thousands of blocks
                  // away leaves the 3D view staring at empty space (IR still sees terrain
                  // within its 4.8km range, which reads as "terrain won't load"). Spawn at
                  // the first player marker when the world has one; otherwise keep the old
                  // origin + suggestedCameraY behaviour (preview/offline worlds).
                  const players = snapshot.players || [];
                  if (players.length > 0 && Array.isArray(players[0].position)) {
                    const px = Number(players[0].position[0]);
                    const py = Number(players[0].position[1]);
                    const pz = Number(players[0].position[2]);
                    if (Number.isFinite(px) && Number.isFinite(py) && Number.isFinite(pz)) {
                      camera.x = px;
                      camera.z = pz;
                      camera.y = py + 24.0;
                    }
                  } else if (Number.isFinite(snapshot.suggestedCameraY)) {
                    camera.y = snapshot.suggestedCameraY;
                  }
                  cameraSpawnInitializedWorld = worldId;
                }

                lastSnapshot = snapshot;
                lastWorldId = worldId;
                lastWorldVersion = snapshot.version || 0;
                lastTerrainVersion = snapshot.terrainVersion || 0;
                lastEntityStaticVersion = snapshot.entityStaticVersion || 0;
                lastSnapshotFetchMs = performance.now();
                updateSceneStatus();
              } catch (err) {
                clearTimeout(timeoutId);
                throw err;
              }
            }

            // 增量动态更新：只拉位姿（id+pose+bounds，数 KB），合并到缓存的静态快照上。
            // 静态内容（面/纹理/包围盒数据结构）只在 entityStaticVersion 变化时全量重拉。
            async function loadWorldDynamic() {
              const worldId = worldEl.value || 'main';
              const response = await fetch('/api/world/dynamic?world=' + encodeURIComponent(worldId), { cache: 'no-store' });
              const dyn = await response.json();
              if (worldId !== (worldEl.value || 'main')) return;
              if (!lastSnapshot || dyn.worldId !== lastWorldId) {
                await loadWorld();
                return;
              }
              const dynEntities = dyn.entities || [];
              const dynById = new Map();
              for (const d of dynEntities) dynById.set(d.id, d);
              const snapshotTimeSeconds = performance.now() / 1000;
              const cachedById = new Map();
              for (const cached of (lastSnapshot.entities || [])) cachedById.set(cached.id, cached);
              const nextEntities = [];
              for (const d of dynEntities) {
                const cached = cachedById.get(d.id);
                if (!cached) continue;
                cached.position = d.position;
                cached.velocity = d.velocity;
                cached.angularVelocity = d.angularVelocity;
                cached.rotationMatrix = d.rotationMatrix;
                cached.bounds = d.bounds;
                cached.poseClientTimeSeconds = snapshotTimeSeconds;
                nextEntities.push(cached);
              }
              lastSnapshot.entities = nextEntities;
              lastSnapshot.players = dyn.players || [];
              lastSnapshot.version = dyn.version;
              lastWorldVersion = dyn.version || lastWorldVersion;
              lastTerrainVersion = dyn.terrainVersion || lastTerrainVersion;
              lastSnapshotFetchMs = performance.now();
              // 静态版本未变但出现了缓存外的实体：防御性全量重拉。
              let unknown = false;
              for (const d of dynEntities) {
                if (!cachedById.has(d.id)) { unknown = true; break; }
              }
              if (unknown) {
                await loadWorld();
              }
            }
            async function watchWorld() {
              if (waitingForChanges) return;
              waitingForChanges = true;
              while (waitingForChanges) {
                try {
                  const worldId = worldEl.value || 'main';
                  if (worldId !== lastWorldId) {
                    resetWorldCache(worldId);
                    await loadWorld();
                    scheduleTerrainSync(true);
                    continue;
                  }
                  const response = await fetch('/api/world/version?world=' + encodeURIComponent(worldId)
                    + '&since=' + encodeURIComponent(String(lastWorldVersion))
                    + '&timeoutMs=' + VERSION_WAIT_MS, { cache: 'no-store' });
                  const event = await response.json();
                  if (worldId !== (worldEl.value || 'main')) {
                    continue;
                  }
                  if (event.changed) {
                    const terrainChanged = event.terrainVersion !== lastTerrainVersion;
                    const staticChanged = (event.entityStaticVersion || 0) !== lastEntityStaticVersion;
                    if (staticChanged) {
                      // 静态内容变化（实体增删/面补丁）：节流后全量重拉。
                      const nowMs = performance.now();
                      const elapsed = nowMs - lastSnapshotFetchMs;
                      if (elapsed < SNAPSHOT_MIN_INTERVAL_MS) {
                        await sleep(SNAPSHOT_MIN_INTERVAL_MS - elapsed);
                      }
                      await loadWorld();
                    } else {
                      // 仅位姿变化：增量更新（数 KB），不再重拉静态面数据。
                      await loadWorldDynamic();
                    }
                    if (terrainChanged) {
                      scheduleTerrainSync(true);
                    } else {
                      scheduleTerrainSync(false);
                    }
                  }
                } catch (err) {
                  updateStatus('disconnected');
                  await sleep(1000);
                }
              }
            }

            function resetWorldCache(worldId) {
              lastSnapshot = null;
              cameraSpawnInitializedWorld = '';
              clearEntityGeomCache();
              resetTerrainCache();
              lastWorldVersion = 0;
              lastTerrainVersion = -1;
              lastEntityStaticVersion = -1;
              lastWorldId = worldId;
            }

            function resetTerrainCache() {
              terrainMeshFaces = [];
              uploadTerrainMeshFromBinary(null);
              terrainIndexInFlight = false;
              terrainSyncQueued = false;
              if (terrainSyncTimer) {
                clearTimeout(terrainSyncTimer);
                terrainSyncTimer = 0;
              }
              lastTerrainPageKey = '';
              lastTerrainSyncTime = 0;
              lastTerrainVersion = -1;
            }


            function terrainPageKey() {
              const chunk = cameraChunk();
              const pageX = Math.floor(chunk.x / TERRAIN_PAGE_CHUNK_STRIDE);
              const pageZ = Math.floor(chunk.z / TERRAIN_PAGE_CHUNK_STRIDE);
              return (worldEl.value || 'main') + ':' + terrainMode() + ':' + pageX + ':' + pageZ;
            }

            function terrainMode() {
              return 'shell';
            }

            function scheduleTerrainSync(force) {
              if (document.hidden) {
                terrainSyncQueued = terrainSyncQueued || force;
                return;
              }
              const now = performance.now();
              const elapsed = now - lastTerrainSyncTime;
              if (elapsed < TERRAIN_SYNC_MIN_INTERVAL_MS) {
                terrainSyncQueued = terrainSyncQueued || force;
                if (!terrainSyncTimer) {
                  terrainSyncTimer = setTimeout(() => {
                    terrainSyncTimer = 0;
                    const queuedForce = terrainSyncQueued;
                    terrainSyncQueued = false;
                    scheduleTerrainSync(queuedForce);
                  }, TERRAIN_SYNC_MIN_INTERVAL_MS - elapsed);
                }
                return;
              }
              if (terrainIndexInFlight) {
                terrainSyncQueued = terrainSyncQueued || force;
                return;
              }
              const pageKey = terrainPageKey();
              if (!force && pageKey === lastTerrainPageKey) {
                return;
              }
              terrainIndexInFlight = true;
              lastTerrainSyncTime = now;
              syncVisualTerrain(pageKey)
                .catch(() => updateStatus('terrain disconnected'))
                .finally(() => {
                  terrainIndexInFlight = false;
                  if (terrainSyncQueued && !document.hidden) {
                    const queuedForce = terrainSyncQueued;
                    terrainSyncQueued = false;
                    scheduleTerrainSync(queuedForce);
                  }
                });
            }

            async function syncVisualTerrain(pageKey) {
              lastTerrainPageKey = pageKey;
              try {
                await loadTerrainMesh();
              } catch (err) {
                console.error('terrain mesh failed:', err);
                updateStatus('terrain disconnected');
              }
            }





            async function loadTerrainMesh() {
              // terrain-streaming.js replaces this compatibility stub after the
              // inline viewer has loaded. Keeping the stub avoids one legacy
              // monolithic mesh request racing the new tile stream on startup.
              return;
            }


            function sleep(ms) {
              return new Promise(function(resolve) { return setTimeout(resolve, ms); });
            }

            function readInt64Number(view, offset) {
              return view.getInt32(offset) * 4294967296 + view.getUint32(offset + 4);
            }

            """;

    private static final String VIEWER_HTML_SCRIPT_A2 = """

            function chunkKey(chunkX, chunkZ) {
              return chunkX + ',' + chunkZ;
            }

            function parseChunkKey(key) {
              const parts = key.split(',');
              return [Number(parts[0]) || 0, Number(parts[1]) || 0];
            }

            function cameraChunk() {
              return {
                x: Math.floor(camera.x / 16),
                z: Math.floor(camera.z / 16)
              };
            }

            function cameraChunkKey() {
              const chunk = cameraChunk();
              return chunk.x + ',' + chunk.z;
            }


            function updateSceneStatus(extra) {
              if (!lastSnapshot) {
                updateStatus('connecting');
                return;
              }
              updateStatus('v' + lastWorldVersion
                + ' entities=' + lastSnapshot.entities.length
                + ' terrain=mesh-lod'
                + ' faces=' + terrainMeshFaces.length
                + (extra || '')
                + ' players=' + ((lastSnapshot.players || []).length));
            }

            // Resolve automatic world selection while WebGL initializes. Explicit links
            // can fetch their snapshot immediately, independently of the world list.
            (worldManuallySet ? loadWorld() : initialWorldList.then(loadWorld))
              .then(() => scheduleTerrainSync(true))
              .catch(() => updateStatus('disconnected'))
              .finally(watchWorld);

            function placeTestBoxAtCamera() {
              const half = [TEST_BOX_SIZE[0] * 0.5, TEST_BOX_SIZE[1] * 0.5, TEST_BOX_SIZE[2] * 0.5];
              const forward = cameraForward();
              const center = [
                camera.x + forward[0] * TEST_BOX_DISTANCE,
                camera.y + forward[1] * TEST_BOX_DISTANCE,
                camera.z + forward[2] * TEST_BOX_DISTANCE
              ];
              const min = [
                center[0] - half[0],
                center[1] - half[1],
                center[2] - half[2]
              ].map(formatQueryNumber).join(',');
              const max = [
                center[0] + half[0],
                center[1] + half[1],
                center[2] + half[2]
              ].map(formatQueryNumber).join(',');
              const angularVelocity = [0, TEST_BOX_ROTATION_RAD_PER_SEC, 0].map(formatQueryNumber).join(',');
              fetch('/api/put/physical-box?world=' + encodeURIComponent(worldEl.value || 'main')
                + '&id=' + encodeURIComponent(TEST_BOX_ID)
                + '&min=' + encodeURIComponent(min)
                + '&max=' + encodeURIComponent(max)
                + '&temperatureKelvin=900'
                + '&resolution=16'
                + '&yaw=0'
                + '&angularVelocity=' + encodeURIComponent(angularVelocity))
                .then(() => {
                  setTimeout(() => loadWorld()
                    .then(() => refreshSensorFrame(true))
                    .catch(() => updateStatus('disconnected')), 120);
                })
                .catch(() => updateStatus('disconnected'));
            }

            function placeBlockShipAtCamera() {
              const forward = [Math.sin(camera.yaw), 0.0, Math.cos(camera.yaw)];
              const center = [
                camera.x + forward[0] * BLOCK_SHIP_DISTANCE,
                camera.y,
                camera.z + forward[2] * BLOCK_SHIP_DISTANCE
              ];
              camera.pitch = 0.0;
              fetch('/api/put/vs-block-ship?world=' + encodeURIComponent(worldEl.value || 'main')
                + '&id=' + encodeURIComponent(BLOCK_SHIP_ID)
                + '&pos=' + encodeURIComponent(center.map(formatQueryNumber).join(','))
                + '&yaw=' + encodeURIComponent(formatQueryNumber(camera.yaw))
                + '&resolution=64')
                .then(response => response.json())
                .then(result => {
                  updateStatus('block ship: ' + (result.blocks || 0)
                    + ' blocks / ' + (result.exposedFaces || 0) + ' exposed faces');
                  setTimeout(() => loadWorld()
                    .then(() => refreshSensorFrame(true))
                    .catch(() => updateStatus('disconnected')), 120);
                })
                .catch(() => updateStatus('disconnected'));
            }

            function formatQueryNumber(value) {
              return Number.isFinite(value) ? value.toFixed(3) : '0';
            }

            function sceneFocal(sceneWidth) {
              return sceneWidth * 0.5 / Math.tan(SENSOR_BASE_HALF_FOV_RADIANS) * camera.zoom;
            }

            function sensorFovDegrees() {
              const halfAngle = Math.atan(Math.tan(SENSOR_BASE_HALF_FOV_RADIANS) / camera.zoom);
              return halfAngle * 2 * 180 / Math.PI;
            }

            function updateStatus(nextConnectionStatus) {
              if (nextConnectionStatus) {
                updateStatus.connectionStatus = nextConnectionStatus;
              }
              statusEl.textContent = updateStatus.connectionStatus + ' / ' + pointer.inputStatus;
            }
            updateStatus.connectionStatus = 'connecting';
            updateStatus();

            function frame() {
              updateCamera();
              updateCameraStatus();
              try { draw(); } catch (e) { console.error('draw error:', e); }
              requestAnimationFrame(frame);
            }
            requestAnimationFrame(frame);

            function updateCameraStatus() {
              cameraStatusEl.textContent = 'cam x=' + camera.x.toFixed(1)
                + ' y=' + camera.y.toFixed(1)
                + ' z=' + camera.z.toFixed(1)
                + (Number.isFinite(lastObserverTerrainTopY)
                  ? ' localTop=' + lastObserverTerrainTopY.toFixed(1)
                    + (observerBelowLocalTerrainTop ? ' BELOW TERRAIN' : '')
                  : '');
            }

            async function refreshSensorFrame(force) {
              const now = performance.now();
              // 唯一的导引头链路：n×n 纯 CPU 帧（/api/sensor/frame，分辨率 = 输入框 n）。
              // The IR frame is server-computed with a real per-request ray budget;
              // only pay for it while the IR window is actually visible (an explicit
              // force refresh, e.g. resolution change, always goes through).
              if (!force && !irWindowOpen()) return;
              if (sensorFrameInFlight || (!force && now - lastSensorFetchTime < IR_FRAME_INTERVAL_MS)) return;
              sensorFrameInFlight = true;
              lastSensorFetchTime = now;
              const requestSeq = ++sensorRequestSeq;
              const forward = cameraForward();
              const up = cameraUp();
              const origin = [camera.x, camera.y, camera.z].map(formatQueryNumber).join(',');
              const forwardText = forward.map(formatQueryNumber).join(',');
              const upText = up.map(formatQueryNumber).join(',');
              const irSize = seekerResolutionNN();
              const irRayBudget = Math.min(1048576, irSize * irSize);
              // 量程跟随相机高度：固定 4800m 时升到 5500m 俯视会让正下方地面整体超程
              // 退化成天空基线。留 1.5km 斜距余量。
              const irMaxRange = Math.min(
                100000, Math.max(4800, Math.ceil(camera.y * 2 + 1500))
              );
              const irTimeoutMs = Math.min(
                600000, Math.max(1500, Math.ceil(1500 * irSize * irSize / 256))
              );
              const controller = new AbortController();
              const timeoutId = setTimeout(() => controller.abort(), irTimeoutMs);
              try {
                const response = await fetch('/api/sensor/frame?world=' + encodeURIComponent(worldEl.value || 'main')
                  + '&origin=' + encodeURIComponent(origin)
                  + '&forward=' + encodeURIComponent(forwardText)
                  + '&up=' + encodeURIComponent(upText)
                  + '&fovDegrees=' + encodeURIComponent(sensorFovDegrees().toFixed(6))
                  + '&maxRange=' + irMaxRange
                  + '&n=' + irSize + '&width=' + irSize + '&height=' + irSize
                  + '&maxTargets=16'
                  + '&maxSamplesPerTarget=16'
                  + '&maxOcclusionRays=' + irRayBudget
                  + '&includeRadar=false'
                  + '&scanSequence=' + encodeURIComponent(requestSeq),
                  { cache: 'no-store', signal: controller.signal });
                const frame = await response.json();
                if (requestSeq === sensorRequestSeq) {
                  lastIrFrame = frame.infrared || emptyIrFrame(
                    'response', 'infrared frame missing', irSize
                  );
                  irRasterFrame = null;
                  updateIrTrackMarker(lastIrFrame);
                  lastSensorTiming = frame.timing || null;
                  pollRadarLockTrack();
                  lastObserverTerrainTopY = frame.observerTerrainKnown
                    ? Number(frame.observerTerrainTopY) : Number.NaN;
                  observerBelowLocalTerrainTop = frame.observerBelowLocalTerrainTop === true;
                }
              } catch (err) {
                if (requestSeq === sensorRequestSeq) {
                  lastIrFrame = emptyIrFrame(
                    'fetch', err && err.name ? err.name : String(err || 'request failed'), irSize
                  );
                  irRasterFrame = null;
                  updateIrTrackMarker(lastIrFrame);
                  lastSensorTiming = null;
                  lastObserverTerrainTopY = Number.NaN;
                  observerBelowLocalTerrainTop = false;
                }
              } finally {
                clearTimeout(timeoutId);
                sensorFrameInFlight = false;
              }
            }

            const RADAR_FRAME_INTERVAL_MS = 50;
            const RADAR_REQUEST_TIMEOUT_MS = 5000;
            const RADAR_FRAME_STALE_MS = 2500;
            // The backend persistentField.power already contains authoritative decay. This
            // constant is used only to interpolate that power while waiting for the next frame.
            const RADAR_REQUEST_MAX_DISTANCE = 16.0;
            const RADAR_REQUEST_MAX_ANGLE_COS = Math.cos(12 * Math.PI / 180);
            const RADAR_REQUEST_MAX_FOV_DELTA = 4.0;
            const RADAR_SCOPE_HALF_ANGLE = Math.PI / 4;
            // Exact backend clutter rasters are decoded as display assets. No radar/clutter
            // reconstruction or temporal integration is duplicated in JavaScript.
            let radarFrameInFlight = false;
            let lastRadarFetchTime = 0;
            let radarRequestSeq = 0;
            let radarViewGeneration = 0;
            let radarViewAnchor = null;
            let radarDisplayPose = null;
            let radarFrameController = null;
            const authoritativeClutterByRadar = new Map();

            // Paint-layer capture: every bright mark the radar display draws is logged here
            // with the data that produced it, so artifacts can be traced back to their layer
            // (instantaneous cell / PPI cell / clear) and to the backend frame behind them.
            const RADAR_PAINT_LOG_LIMIT = 8192;
            const radarPaintLog = [];
            let radarPaintSequence = 0;

            function logRadarPaint(entry) {
              entry.seq = ++radarPaintSequence;
              entry.t = Math.round(performance.now());
              radarPaintLog.push(entry);
              if (radarPaintLog.length > RADAR_PAINT_LOG_LIMIT) {
                radarPaintLog.splice(0, radarPaintLog.length - RADAR_PAINT_LOG_LIMIT);
              }
            }

            function radarPaintCamera() {
              return [
                +camera.x.toFixed(2), +camera.y.toFixed(2), +camera.z.toFixed(2),
                +(camera.yaw * 180 / Math.PI).toFixed(2),
                +(camera.pitch * 180 / Math.PI).toFixed(2)
              ];
            }

            function captureRadarViewPose() {
              return {
                world: worldEl.value || 'main',
                origin: [camera.x, camera.y, camera.z],
                forward: cameraForward(),
                up: cameraUp(),
                fovDegrees: sensorFovDegrees(),
                yaw: camera.yaw,
                pitch: camera.pitch
              };
            }


            function radarPoseDistance(first, second) {
              const dx = first.origin[0] - second.origin[0];
              const dy = first.origin[1] - second.origin[1];
              const dz = first.origin[2] - second.origin[2];
              return Math.sqrt(dx * dx + dy * dy + dz * dz);
            }

            function radarRequestPoseInvalid(first, second) {
              if (!first || !second || first.world !== second.world) return true;
              if (radarPoseDistance(first, second) >= RADAR_REQUEST_MAX_DISTANCE) return true;
              if (Math.abs(first.fovDegrees - second.fovDegrees) >= RADAR_REQUEST_MAX_FOV_DELTA) return true;
              const dot = first.forward[0] * second.forward[0]
                + first.forward[1] * second.forward[1]
                + first.forward[2] * second.forward[2];
              return dot <= RADAR_REQUEST_MAX_ANGLE_COS;
            }

            function updateRadarDisplayForViewMotion() {
              // No client-side phosphor aging: residue is derived from raw server values
              // (persistentField.ageMs, clutterReset + clutterSignature), so moving the view
              // only triggers new radar-frame requests from the new platform pose.
              const pose = captureRadarViewPose();
              if (!radarDisplayPose) {
                radarDisplayPose = pose;
                return;
              }
              if (radarDisplayPose.world !== pose.world) {
                radarDisplayPose = pose;
                clearRadarPersistence();
              }
              radarDisplayPose = pose;
            }

            function clearRadarPersistence() {
              logRadarPaint({ layer: 'clear', cam: radarPaintCamera() });
              authoritativeClutterByRadar.clear();
            }

            function refreshRadarRequestGeneration() {
              const pose = captureRadarViewPose();
              if (!radarViewAnchor) {
                radarViewAnchor = pose;
                return;
              }
              if (!radarRequestPoseInvalid(radarViewAnchor, pose)) return;
              radarViewAnchor = pose;
              radarViewGeneration++;
              lastRadarFetchTime = Number.NEGATIVE_INFINITY;
              if (radarFrameController) radarFrameController.abort();
            }

            function expireStaleRadarFrame() {
              if (!lastRadarFrame || performance.now() - lastRadarFrameReceivedAt <= RADAR_FRAME_STALE_MS) return;
              lastRadarFrame = null;
              lastRadarFrameReceivedAt = 0;
              clearRadarPersistence();
            }

            async function pollRadarFrame() {
              const now = performance.now();
              // Radar frames are server-computed too; skip the 20 Hz polling while no
              // consumer is active (radar window closed, radar tab closed, no lock,
              // no weapon in flight, no camera-bound fire control).
              if (!radarPollingActive()) return;
              if (radarFrameInFlight || now - lastRadarFetchTime < RADAR_FRAME_INTERVAL_MS) return;
              radarFrameInFlight = true;
              lastRadarFetchTime = now;
              const requestSeq = ++radarRequestSeq;
              const requestGeneration = radarViewGeneration;
              const requestPose = captureRadarViewPose();
              radarViewAnchor = requestPose;
              const controller = new AbortController();
              radarFrameController = controller;
              let timedOut = false;
              const timeoutId = setTimeout(() => {
                timedOut = true;
                controller.abort();
              }, RADAR_REQUEST_TIMEOUT_MS);
              try {
                const forward = requestPose.forward;
                const up = requestPose.up;
                const origin = requestPose.origin.map(formatQueryNumber).join(',');
                // The radar platform is mounted on the observer: its bearing and elevation follow
                // the camera, so rotating/pitching the view swings the beam and the PPI shows the
                // sector in front of the observer. The PPI rendering stays anchored to the radar's
                // own frame (no camera compensation), so returns never detach from the radar.
                const response = await fetch('/api/radar/frame?world=' + encodeURIComponent(requestPose.world)
                  + '&origin=' + encodeURIComponent(origin)
                  + '&forward=' + encodeURIComponent(forward.map(formatQueryNumber).join(','))
                  + '&up=' + encodeURIComponent(up.map(formatQueryNumber).join(','))
                  + '&fovDegrees=' + encodeURIComponent(requestPose.fovDegrees.toFixed(6))
                  + '&maxRange=4800&maxTargets=16&radarMaxOcclusionRays=256'
                  + '&mode=' + encodeURIComponent(radarScopeMode)
                  + '&pattern=' + encodeURIComponent(radarPatternMode)
                  + radarProcessingQuery()
                  + (Number.isFinite(radarSectorDegrees)
                    ? '&sectorAzimuthDegrees=' + encodeURIComponent(radarSectorDegrees)
                    : '')
                  + (Number.isFinite(debugSweepAzimuth)
                    ? '&sweepAzimuth=' + encodeURIComponent(debugSweepAzimuth.toFixed(9))
                    : ''),
                  { cache: 'no-store', signal: controller.signal });
                const frame = await response.json();
                if (requestSeq === radarRequestSeq
                  && requestGeneration === radarViewGeneration
                  && !radarRequestPoseInvalid(requestPose, captureRadarViewPose())
                  && frame && frame.ok !== false && Array.isArray(frame.echoes)) {
                  frame.viewPose = requestPose;
                  lastRadarFrame = frame;
                  lastRadarFrameReceivedAt = performance.now();
                  pollRadarLockTrack();
                  pollRadarPanels();
                  guideRadarWeapon();
                }
              } catch (err) {
                if (requestGeneration === radarViewGeneration
                    && (timedOut || performance.now() - lastRadarFrameReceivedAt > RADAR_FRAME_STALE_MS)) {
                  lastRadarFrame = null;
                  lastRadarFrameReceivedAt = 0;
                  clearRadarPersistence();
                }
              } finally {
                clearTimeout(timeoutId);
                if (radarFrameController === controller) radarFrameController = null;
                radarFrameInFlight = false;
              }
            }

            // One-shot capture of everything the radar display consumed and painted:
            // the paint-layer log, the newest full backend frame, the drained backend
            // frame history, and the phosphor scope canvas itself as PNG.
            async function exportRadarDebugDump() {
              let recentFrames = null;
              try {
                const resp = await fetch('/api/debug/recent/radar-frames', { cache: 'no-store' });
                recentFrames = await resp.json();
              } catch (err) {
                recentFrames = { error: String(err) };
              }
              const dump = {
                exportedAt: new Date().toISOString(),
                note: 'radar panel draws backend instantaneousField, persistentField and clutterField',
                camera: {
                  x: camera.x, y: camera.y, z: camera.z,
                  yaw: camera.yaw, pitch: camera.pitch, zoom: camera.zoom
                },
                radarScopeMode: radarScopeMode,
                radarPatternMode: radarPatternMode,
                radarSectorDegrees: radarSectorDegrees,
                paintLog: radarPaintLog.slice(),
                lastRadarFrame: lastRadarFrame || null,
                recentBackendFrames: recentFrames,
                scopeCanvasPng: null
              };
              const blob = new Blob([JSON.stringify(dump)], { type: 'application/json' });
              const url = URL.createObjectURL(blob);
              const a = document.createElement('a');
              a.href = url;
              a.download = 'radar-dump-' + dump.exportedAt.replace(/[:.]/g, '-') + '.json';
              document.body.appendChild(a);
              a.click();
              document.body.removeChild(a);
              URL.revokeObjectURL(url);
            }
            const radarDumpBtn = document.getElementById('radar-dump-btn');
            if (radarDumpBtn) radarDumpBtn.addEventListener('click', exportRadarDebugDump);
            const radarModeEl = document.getElementById('radar-mode');
            if (radarModeEl) {
              radarModeEl.addEventListener('change', () => {
                radarScopeMode = radarModeEl.value;
                lastRadarFetchTime = Number.NEGATIVE_INFINITY;
              });
            }
            const radarPatternEl = document.getElementById('radar-pattern');
            if (radarPatternEl) {
              radarPatternEl.addEventListener('change', () => {
                radarPatternMode = radarPatternEl.value;
                lastRadarFetchTime = Number.NEGATIVE_INFINITY;
              });
            }
            const radarSectorEl = document.getElementById('radar-sector');
            if (radarSectorEl) {
              radarSectorEl.addEventListener('change', () => {
                const parsed = Number(radarSectorEl.value);
                radarSectorDegrees = Number.isFinite(parsed) ? parsed : 45;
                lastRadarFetchTime = Number.NEGATIVE_INFINITY;
              });
            }

            const radarPrfEl = document.getElementById('radar-prf');
            if (radarPrfEl) {
              radarPrfEl.addEventListener('change', () => {
                radarPulseMode = radarPrfEl.value;
                lastRadarFetchTime = Number.NEGATIVE_INFINITY;
              });
            }

            const radarCfarEl = document.getElementById('radar-cfar');
            if (radarCfarEl) {
              radarCfarEnabled = radarCfarEl.checked;
              radarCfarEl.addEventListener('change', () => {
                radarCfarEnabled = radarCfarEl.checked;
                lastRadarFetchTime = Number.NEGATIVE_INFINITY;
              });
            }

            const radarIffEl = document.getElementById('radar-iff');
            if (radarIffEl) {
              radarIffEl.addEventListener('change', () => {
                radarIffFaction = radarIffEl.value;
                applyRadarIff();
              });
            }

            const radarJammerBtn = document.getElementById('radar-jammer-btn');
            if (radarJammerBtn) {
              radarJammerBtn.addEventListener('click', () => {
                toggleRadarJammer();
                radarJammerBtn.textContent = radarJammerActive ? 'jammer on' : 'jammer';
              });
            }

            const radarLaunchBtn = document.getElementById('radar-launch-btn');
            if (radarLaunchBtn) {
              radarLaunchBtn.addEventListener('click', () => requestRadarLaunch());
            }

            const rwrReceiverBtn = document.getElementById('rwr-receiver-btn');
            if (rwrReceiverBtn) {
              rwrReceiverBtn.addEventListener('click', () => {
                toggleRwrReceiverBlock();
                rwrReceiverBtn.textContent = rwrReceiverActive ? 'rwr block on' : 'rwr block';
              });
            }

            function emptyIrFrame(error, message, requestedSize) {
              const parsed = Math.floor(Number(requestedSize));
              const size = Number.isFinite(parsed) ? Math.max(4, Math.min(1024, parsed)) : 16;
              return {
                ok: false,
                error,
                message,
                width: size,
                height: size,
                radiance: new Array(size * size).fill(0),
                peakRadiance: 0,
                totalRadiance: 0,
                targetsConsidered: 0,
                samplesProjected: 0,
                occlusionRaysUsed: 0,
                targetCandidates: 0,
                targetRejectedSource: 0,
                targetRejectedView: 0,
                targetAccepted: 0,
                physicalTargets: 0,
                physicalPositiveTexels: 0,
                physicalSampleBuckets: 0,
                physicalRejectedFacing: 0,
                physicalRejectedProjection: 0,
                physicalRejectedOcclusion: 0,
                targetMaintenanceRays: 0,
                targetMaintenanceHits: 0
              };
            }

            function cameraForward() {
              return viewVectorToWorld(0, 0, 1);
            }

            function cameraUp() {
              return viewVectorToWorld(0, 1, 0);
            }

            function viewVectorToWorld(x, y, z) {
              const yawSin = Math.sin(camera.yaw);
              const yawCos = Math.cos(camera.yaw);
              const pitchCos = Math.cos(camera.pitch);
              const pitchSin = Math.sin(camera.pitch);
              const dy = y * pitchCos + z * pitchSin;
              const z1 = -y * pitchSin + z * pitchCos;
              return [
                x * yawCos + z1 * yawSin,
                dy,
                -x * yawSin + z1 * yawCos
              ];
            }

            function project(p) {
              const view = cameraTransform(p);
              if (view.z <= NEAR_PLANE) return null;
              return projectView(view);
            }

            function cameraTransform(p) {
              const dx = p[0] - camera.x;
              const dy = p[1] - camera.y;
              const dz = p[2] - camera.z;
              const yawCos = Math.cos(camera.yaw);
              const yawSin = Math.sin(camera.yaw);
              const x1 = dx * yawCos - dz * yawSin;
              const z1 = dx * yawSin + dz * yawCos;
              const pitchCos = Math.cos(camera.pitch);
              const pitchSin = Math.sin(camera.pitch);
              const y2 = dy * pitchCos - z1 * pitchSin;
              const z2 = dy * pitchSin + z1 * pitchCos;
              return { x: x1, y: y2, z: z2 };
            }

            function projectView(view) {
              const sceneWidth = Math.max(320, canvas.clientWidth);
              const focal = sceneFocal(sceneWidth);
              return {
                x: sceneWidth * 0.5 + (view.x / view.z) * focal,
                y: canvas.clientHeight * 0.56 - (view.y / view.z) * focal,
                depth: view.z
              };
            }

            function createWebGlRenderer(glContext) {
              if (!glContext) return null;
              // Entity geometry lives in per-entity persistent VBOs in LOCAL space
              // (corner - boundsCenter); the pose (position + rotation) is applied here
              // on the GPU, so a steady scene costs zero per-frame CPU vertex work.
              const vertexShader = compileShader(glContext, glContext.VERTEX_SHADER, `
                attribute vec3 aPosition;
                attribute vec3 aColor;
                uniform mat3 uModelRot;
                uniform vec3 uModelPos;
                uniform vec3 uCamera;
                uniform vec2 uYaw;
                uniform vec2 uPitch;
                uniform vec2 uScale;
                uniform float uYOffset;
                uniform float uNear;
                uniform float uFar;
                varying vec3 vColor;
                varying float vViewZ;
                void main() {
                  vec3 world = uModelPos + uModelRot * aPosition;
                  vec3 d = world - uCamera;
                  float x1 = d.x * uYaw.x - d.z * uYaw.y;
                  float z1 = d.x * uYaw.y + d.z * uYaw.x;
                  float y2 = d.y * uPitch.x - z1 * uPitch.y;
                  float z2 = d.y * uPitch.y + z1 * uPitch.x;
                  float zc = max(z2, 0.05);
                  // Standard perspective (1/z) depth (see terrain tile shader): the old
                  // linear-z mapping broke screen-space interpolation for oblique quads.
                  float ndcZ = (uFar + uNear) / (uFar - uNear)
                    - (2.0 * uFar * uNear) / ((uFar - uNear) * zc);
                  vViewZ = z2;
                  gl_Position = vec4(
                    uScale.x * x1,
                    uScale.y * y2 - uYOffset * zc,
                    ndcZ * zc,
                    zc
                  );
                  vColor = aColor;
                }
              `);
              const fragmentShader = compileShader(glContext, glContext.FRAGMENT_SHADER, `
                precision mediump float;
                varying vec3 vColor;
                varying float vViewZ;
                void main() {
                  if (vViewZ < 0.05) discard;
                  gl_FragColor = vec4(vColor, 1.0);
                }
              `);
              const program = glContext.createProgram();
              glContext.attachShader(program, vertexShader);
              glContext.attachShader(program, fragmentShader);
              glContext.linkProgram(program);
              if (!glContext.getProgramParameter(program, glContext.LINK_STATUS)) {
                return null;
              }
              const buffer = glContext.createBuffer();
              const lineBuffer = glContext.createBuffer();
              return {
                gl: glContext,
                program,
                buffer,
                lineBuffer,
                vertexCount: 0,
                lineVertexCount: 0,
                positionLoc: glContext.getAttribLocation(program, 'aPosition'),
                colorLoc: glContext.getAttribLocation(program, 'aColor'),
                modelRotLoc: glContext.getUniformLocation(program, 'uModelRot'),
                modelPosLoc: glContext.getUniformLocation(program, 'uModelPos'),
                cameraLoc: glContext.getUniformLocation(program, 'uCamera'),
                yawLoc: glContext.getUniformLocation(program, 'uYaw'),
                pitchLoc: glContext.getUniformLocation(program, 'uPitch'),
                scaleLoc: glContext.getUniformLocation(program, 'uScale'),
                yOffsetLoc: glContext.getUniformLocation(program, 'uYOffset'),
                nearLoc: glContext.getUniformLocation(program, 'uNear'),
                farLoc: glContext.getUniformLocation(program, 'uFar')
              };
            }

            function compileShader(glContext, type, source) {
              const shader = glContext.createShader(type);
              glContext.shaderSource(shader, source);
              glContext.compileShader(shader);
              if (!glContext.getShaderParameter(shader, glContext.COMPILE_STATUS)) {
                throw new Error(glContext.getShaderInfoLog(shader) || 'shader compile failed');
              }
              return shader;
            }

            function uploadTerrainMeshFromBinary(slmbBuffer) {
              if (!glRenderer) return;
              const glContext = glRenderer.gl;
              if (!slmbBuffer || slmbBuffer.byteLength === 0) {
                glContext.bindBuffer(glContext.ARRAY_BUFFER, glRenderer.buffer);
                glContext.bufferData(glContext.ARRAY_BUFFER, new Float32Array(0), glContext.STATIC_DRAW);
                glRenderer.vertexCount = 0;
                return;
              }
              const data = new Float32Array(slmbBuffer);
              glContext.bindBuffer(glContext.ARRAY_BUFFER, glRenderer.buffer);
              glContext.bufferData(glContext.ARRAY_BUFFER, data, glContext.STATIC_DRAW);
              glRenderer.vertexCount = data.length / 6;
            }

            function renderTerrainWebGl() {
              if (!glRenderer) return;
              const glContext = glRenderer.gl;
              const dpr = window.devicePixelRatio || 1;
              const sceneWidth = Math.max(320, canvas.clientWidth);
              const sceneHeight = canvas.clientHeight;
              glContext.viewport(0, 0, Math.floor(sceneWidth * dpr), Math.floor(sceneHeight * dpr));
              glContext.disable(glContext.CULL_FACE);
              glContext.enable(glContext.DEPTH_TEST);
              glContext.depthFunc(glContext.LEQUAL);
              glContext.clearColor(0.031, 0.043, 0.063, 1.0);
              glContext.clear(glContext.COLOR_BUFFER_BIT | glContext.DEPTH_BUFFER_BIT);
              if (glRenderer.vertexCount <= 0) return;

              const focal = sceneFocal(sceneWidth);
              glContext.useProgram(glRenderer.program);
              glContext.bindBuffer(glContext.ARRAY_BUFFER, glRenderer.buffer);
              glContext.enableVertexAttribArray(glRenderer.positionLoc);
              glContext.vertexAttribPointer(glRenderer.positionLoc, 3, glContext.FLOAT, false, 24, 0);
              glContext.enableVertexAttribArray(glRenderer.colorLoc);
              glContext.vertexAttribPointer(glRenderer.colorLoc, 3, glContext.FLOAT, false, 24, 12);
              // The legacy monolithic mesh is already world-space: identity model.
              glContext.uniformMatrix3fv(glRenderer.modelRotLoc, false, [1, 0, 0, 0, 1, 0, 0, 0, 1]);
              glContext.uniform3f(glRenderer.modelPosLoc, 0, 0, 0);
              glContext.uniform3f(glRenderer.cameraLoc, camera.x, camera.y, camera.z);
              glContext.uniform2f(glRenderer.yawLoc, Math.cos(camera.yaw), Math.sin(camera.yaw));
              glContext.uniform2f(glRenderer.pitchLoc, Math.cos(camera.pitch), Math.sin(camera.pitch));
              glContext.uniform2f(glRenderer.scaleLoc, 2.0 * focal / sceneWidth, 2.0 * focal / sceneHeight);
              glContext.uniform1f(glRenderer.yOffsetLoc, 0.12);
              glContext.uniform1f(glRenderer.nearLoc, NEAR_PLANE);
              glContext.uniform1f(glRenderer.farLoc, 200000.0);
              glContext.drawArrays(glContext.TRIANGLES, 0, glRenderer.vertexCount);
            }

            // ---- Entity rendering: persistent per-entity VBOs + GPU pose transform ----
            // Vertices are built once per entity in LOCAL space (corner - boundsCenter)
            // and uploaded to STATIC_DRAW buffers; the per-frame pose (position +
            // rotation, incl. angular extrapolation) is applied by the vertex shader.
            // Geometry rebuilds only when the entity object or its static content
            // changes (a full snapshot replaces entity objects; pose-only dynamic
            // deltas mutate position/bounds in place and reuse the buffers), so a
            // steady scene costs zero per-frame CPU vertex generation and zero buffer
            // uploads — previously every frame rebuilt all vertices on the CPU and
            // re-uploaded them twice (solid + lines) with DYNAMIC_DRAW.
            const entityGeomCache = new Map();

            function entityGeomStamp(entity) {
              const b = entity && entity.bounds ? entity.bounds : {};
              return (entity.boundsOnly ? '1' : '0')
                + '|' + (b.min ? b.min.join(',') : '')
                + '|' + (b.max ? b.max.join(',') : '')
                + '|' + (entity.rawFaces ? entity.rawFaces.length : -1)
                + '|' + (entity.faces ? 'f' : '-');
            }

            function entityBoundsCenterLocal(entity) {
              const min = entity.bounds.min || [0, 0, 0];
              const max = entity.bounds.max || [0, 0, 0];
              return [
                (min[0] + max[0]) * 0.5,
                (min[1] + max[1]) * 0.5,
                (min[2] + max[2]) * 0.5
              ];
            }

            function deleteEntityGeom(entry) {
              if (!entry || !glRenderer) return;
              const glContext = glRenderer.gl;
              if (entry.solidBuf) glContext.deleteBuffer(entry.solidBuf);
              if (entry.lineBuf) glContext.deleteBuffer(entry.lineBuf);
            }

            function clearEntityGeomCache() {
              for (const entry of entityGeomCache.values()) deleteEntityGeom(entry);
              entityGeomCache.clear();
            }

            function uploadEntityBuffer(glContext, vertices) {
              const buffer = glContext.createBuffer();
              glContext.bindBuffer(glContext.ARRAY_BUFFER, buffer);
              glContext.bufferData(glContext.ARRAY_BUFFER, new Float32Array(vertices), glContext.STATIC_DRAW);
              return buffer;
            }

            function buildEntityGeom(glContext, entity, stamp) {
              const center = entityBoundsCenterLocal(entity);
              const solid = [];
              const lines = [];
              if (entity.boundsOnly || !entity.faces) {
                appendLocalBoundsLines(lines, entity, center, [1.0, 0.82, 0.46]);
              } else {
                if (entity.rawFaces && entity.rawFaces.length > 0) {
                  appendLocalRawFaceShape(solid, entity, center);
                } else {
                  appendLocalBoxFaces(solid, entity, center);
                }
                appendLocalBoundsLines(lines, entity, center, [0.86, 0.94, 1.0]);
              }
              return {
                owner: entity,
                stamp: stamp,
                solidBuf: solid.length > 0 ? uploadEntityBuffer(glContext, solid) : null,
                solidCount: solid.length / 6,
                lineBuf: lines.length > 0 ? uploadEntityBuffer(glContext, lines) : null,
                lineCount: lines.length / 6
              };
            }

            function entityFrustumVisible(worldCenter, radius, tanX, tanY) {
              const view = cameraTransform(worldCenter);
              return view.z + radius >= NEAR_PLANE
                && Math.abs(view.x) <= Math.max(0, view.z) * tanX + radius
                && Math.abs(view.y) <= Math.max(0, view.z) * tanY + radius;
            }

            function renderEntitiesWebGl(entities) {
              const stats = {
                webgl: !!glRenderer,
                entityInputCount: entities ? entities.length : 0,
                solidVertexCount: 0,
                lineVertexCount: 0,
                solidTriangleCount: 0,
                lineSegmentCount: 0
              };
              if (!glRenderer) return stats;
              const glContext = glRenderer.gl;
              const dpr = window.devicePixelRatio || 1;
              const sceneWidth = Math.max(320, canvas.clientWidth);
              const sceneHeight = canvas.clientHeight;
              const focal = sceneFocal(sceneWidth);
              const tanX = sceneWidth / (2 * focal);
              const tanY = sceneHeight / (2 * focal);

              glContext.viewport(0, 0, Math.floor(sceneWidth * dpr), Math.floor(sceneHeight * dpr));
              glContext.enable(glContext.DEPTH_TEST);
              glContext.depthFunc(glContext.LEQUAL);
              // Terrain tiles use per-LOD polygon offset; entities draw without it.
              glContext.disable(glContext.POLYGON_OFFSET_FILL);
              glContext.useProgram(glRenderer.program);
              glContext.enableVertexAttribArray(glRenderer.positionLoc);
              glContext.enableVertexAttribArray(glRenderer.colorLoc);
              glContext.uniform3f(glRenderer.cameraLoc, camera.x, camera.y, camera.z);
              glContext.uniform2f(glRenderer.yawLoc, Math.cos(camera.yaw), Math.sin(camera.yaw));
              glContext.uniform2f(glRenderer.pitchLoc, Math.cos(camera.pitch), Math.sin(camera.pitch));
              glContext.uniform2f(glRenderer.scaleLoc, 2.0 * focal / sceneWidth, 2.0 * focal / sceneHeight);
              glContext.uniform1f(glRenderer.yOffsetLoc, 0.12);
              glContext.uniform1f(glRenderer.nearLoc, NEAR_PLANE);
              glContext.uniform1f(glRenderer.farLoc, 200000.0);

              const seen = new Set();
              if (entities) {
                for (const entity of entities) {
                  if (!entity || !entity.bounds) continue;
                  const entityKey = entity.id || '';
                  seen.add(entityKey);
                  let entry = entityGeomCache.get(entityKey);
                  const stamp = entityGeomStamp(entity);
                  if (!entry || entry.owner !== entity || entry.stamp !== stamp) {
                    if (entry) deleteEntityGeom(entry);
                    entry = buildEntityGeom(glContext, entity, stamp);
                    entityGeomCache.set(entityKey, entry);
                  }
                  if (!entry.solidBuf && !entry.lineBuf) continue;
                  // Bounding-sphere frustum cull (same shape as the terrain tile test).
                  const worldCenter = entityWorldCenter(entity);
                  const bmin = entity.bounds.min, bmax = entity.bounds.max;
                  const radius = 0.5 * Math.hypot(bmax[0] - bmin[0], bmax[1] - bmin[1], bmax[2] - bmin[2]);
                  if (!entityFrustumVisible(worldCenter, radius, tanX, tanY)) continue;
                  const r = effectiveRotationMatrix(entity);
                  const p = entity.position || entityBoundsCenterLocal(entity);
                  // JS rotation matrices are row-major; GLSL consumes column-major.
                  glContext.uniformMatrix3fv(glRenderer.modelRotLoc, false, [
                    r[0], r[3], r[6],
                    r[1], r[4], r[7],
                    r[2], r[5], r[8]
                  ]);
                  glContext.uniform3f(glRenderer.modelPosLoc, p[0], p[1], p[2]);
                  if (entry.solidBuf && entry.solidCount > 0) {
                    glContext.bindBuffer(glContext.ARRAY_BUFFER, entry.solidBuf);
                    glContext.vertexAttribPointer(glRenderer.positionLoc, 3, glContext.FLOAT, false, 24, 0);
                    glContext.vertexAttribPointer(glRenderer.colorLoc, 3, glContext.FLOAT, false, 24, 12);
                    glContext.drawArrays(glContext.TRIANGLES, 0, entry.solidCount);
                    stats.solidVertexCount += entry.solidCount;
                  }
                  if (entry.lineBuf && entry.lineCount > 0) {
                    glContext.bindBuffer(glContext.ARRAY_BUFFER, entry.lineBuf);
                    glContext.vertexAttribPointer(glRenderer.positionLoc, 3, glContext.FLOAT, false, 24, 0);
                    glContext.vertexAttribPointer(glRenderer.colorLoc, 3, glContext.FLOAT, false, 24, 12);
                    glContext.drawArrays(glContext.LINES, 0, entry.lineCount);
                    stats.lineVertexCount += entry.lineCount;
                  }
                }
              }
              // Reclaim GL buffers of entities that left the snapshot.
              for (const [id, entry] of entityGeomCache) {
                if (!seen.has(id)) {
                  deleteEntityGeom(entry);
                  entityGeomCache.delete(id);
                }
              }
              stats.solidTriangleCount = stats.solidVertexCount / 3;
              stats.lineSegmentCount = stats.lineVertexCount / 2;
              return stats;
            }

            function localToWorld(entity, point) {
              if (!entity || !entity.bounds || !point) return point || [0, 0, 0];
              const min = entity.bounds.min || [0, 0, 0];
              const max = entity.bounds.max || [0, 0, 0];
              const center = [
                (min[0] + max[0]) * 0.5,
                (min[1] + max[1]) * 0.5,
                (min[2] + max[2]) * 0.5
              ];
              const p = entity.position || center;
              const r = effectiveRotationMatrix(entity);
              const x = point[0] - center[0];
              const y = point[1] - center[1];
              const z = point[2] - center[2];
              return [
                p[0] + r[0] * x + r[1] * y + r[2] * z,
                p[1] + r[3] * x + r[4] * y + r[5] * z,
                p[2] + r[6] * x + r[7] * y + r[8] * z
              ];
            }

            function effectiveRotationMatrix(entity) {
              const base = entity.rotationMatrix || [1, 0, 0, 0, 1, 0, 0, 0, 1];
              const angularVelocity = entity.angularVelocity || [0, 0, 0];
              const elapsed = Math.max(0, sceneTimeSeconds - (entity.poseClientTimeSeconds || sceneTimeSeconds));
              const yaw = (angularVelocity[1] || 0) * elapsed;
              if (Math.abs(yaw) < 1.0e-9) return base;
              const c = Math.cos(yaw);
              const s = Math.sin(yaw);
              return [
                c * base[0] + s * base[6],
                c * base[1] + s * base[7],
                c * base[2] + s * base[8],
                base[3],
                base[4],
                base[5],
                -s * base[0] + c * base[6],
                -s * base[1] + c * base[7],
                -s * base[2] + c * base[8]
              ];
            }

            function entityWorldCenter(entity) {
              const min = entity.bounds.min;
              const max = entity.bounds.max;
              return localToWorld(entity, [
                (min[0] + max[0]) * 0.5,
                (min[1] + max[1]) * 0.5,
                (min[2] + max[2]) * 0.5
              ]);
            }

            // Local-space geometry builders for the persistent entity VBOs: every
            // emitted vertex is (corner - boundsCenter); the entity pose is applied
            // later by the vertex shader (uModelPos + uModelRot).
            function appendLocalQuad(vertices, corners, center, rgb) {
              const order = [0, 1, 2, 0, 2, 3];
              for (const index of order) {
                const p = corners[index];
                if (!p || p.length < 3) continue;
                vertices.push(
                  p[0] - center[0], p[1] - center[1], p[2] - center[2],
                  rgb[0], rgb[1], rgb[2]
                );
              }
            }

            function appendLocalBoxFaces(vertices, entity, center) {
              const faceNames = ['UP', 'DOWN', 'EAST', 'WEST', 'SOUTH', 'NORTH'];
              for (const faceName of faceNames) {
                const polygons = textureFacePolygons(entity, faceName);
                for (const polygon of polygons) {
                  const rgb = thermalSignalColorRgb(polygon.thermalSignal, polygon.depth);
                  appendLocalQuad(vertices, polygon.corners, center, rgb);
                }
              }
            }

            function appendLocalRawFaceShape(vertices, entity, center) {
              const rectangles = rawFaceRectPolygons(entity);
              for (const rectangle of rectangles) {
                const corners = rawFaceRectCorners(rectangle);
                if (corners.length < 4) continue;
                const rgb = temperatureColorRgb(
                    rectangle.temperatureKelvin, rectangle.depth
                );
                appendLocalQuad(vertices, corners, center, rgb);
              }
            }

            function appendLocalBoundsLines(vertices, entity, center, rgb) {
              const bounds = entity && entity.bounds;
              if (!bounds || !bounds.min || !bounds.max) return;
              const min = bounds.min;
              const max = bounds.max;
              const corners = [
                [min[0] - center[0], min[1] - center[1], min[2] - center[2]],
                [max[0] - center[0], min[1] - center[1], min[2] - center[2]],
                [min[0] - center[0], max[1] - center[1], min[2] - center[2]],
                [max[0] - center[0], max[1] - center[1], min[2] - center[2]],
                [min[0] - center[0], min[1] - center[1], max[2] - center[2]],
                [max[0] - center[0], min[1] - center[1], max[2] - center[2]],
                [min[0] - center[0], max[1] - center[1], max[2] - center[2]],
                [max[0] - center[0], max[1] - center[1], max[2] - center[2]]
              ];
              const edges = [
                [0, 1], [1, 3], [3, 2], [2, 0],
                [4, 5], [5, 7], [7, 6], [6, 4],
                [0, 4], [1, 5], [2, 6], [3, 7]
              ];
              for (const edge of edges) {
                const a = corners[edge[0]];
                const b = corners[edge[1]];
                vertices.push(a[0], a[1], a[2], rgb[0], rgb[1], rgb[2]);
                vertices.push(b[0], b[1], b[2], rgb[0], rgb[1], rgb[2]);
              }
            }

            function rawFacePatch(raw, axisSize) {
              const x = raw.x, y = raw.y, z = raw.z;
              const depth = Math.max(0, Math.min(1, raw.depth || 0));
              let n, s, corners;
              switch (raw.face) {
                case 'EAST':
                  n = [1, 0, 0]; s = axisSize.x;
                  corners = [[x + 1, y, z], [x + 1, y + 1, z], [x + 1, y + 1, z + 1], [x + 1, y, z + 1]];
                  break;
                case 'WEST':
                  n = [-1, 0, 0]; s = axisSize.x;
                  corners = [[x, y, z], [x, y, z + 1], [x, y + 1, z + 1], [x, y + 1, z]];
                  break;
                case 'UP':
                  n = [0, 1, 0]; s = axisSize.y;
                  corners = [[x, y + 1, z], [x + 1, y + 1, z], [x + 1, y + 1, z + 1], [x, y + 1, z + 1]];
                  break;
                case 'DOWN':
                  n = [0, -1, 0]; s = axisSize.y;
                  corners = [[x, y, z], [x, y, z + 1], [x + 1, y, z + 1], [x + 1, y, z]];
                  break;
                case 'SOUTH':
                  n = [0, 0, 1]; s = axisSize.z;
                  corners = [[x, y, z + 1], [x + 1, y, z + 1], [x + 1, y + 1, z + 1], [x, y + 1, z + 1]];
                  break;
                case 'NORTH':
                  n = [0, 0, -1]; s = axisSize.z;
                  corners = [[x, y, z], [x, y + 1, z], [x + 1, y + 1, z], [x + 1, y, z]];
                  break;
                default:
                  return null;
              }
              const inward = [-n[0] * depth * s, -n[1] * depth * s, -n[2] * depth * s];
              return corners.map(p => [p[0] + inward[0], p[1] + inward[1], p[2] + inward[2]]);
            }

            function updateCamera() {
              const now = performance.now();
              const dt = Math.min(0.05, (now - lastFrame) / 1000);
              lastFrame = now;
              const speed = cameraMoveSpeed() * (keys.has('shift') ? 2.333333 : 1.0) / camera.zoom;
              const forwardX = Math.sin(camera.yaw);
              const forwardZ = Math.cos(camera.yaw);
              const rightX = Math.cos(camera.yaw);
              const rightZ = -Math.sin(camera.yaw);
              if (keys.has('w')) {
                camera.x += forwardX * speed * dt;
                camera.z += forwardZ * speed * dt;
              }
              if (keys.has('s')) {
                camera.x -= forwardX * speed * dt;
                camera.z -= forwardZ * speed * dt;
              }
              if (keys.has('d')) {
                camera.x += rightX * speed * dt;
                camera.z += rightZ * speed * dt;
              }
              if (keys.has('a')) {
                camera.x -= rightX * speed * dt;
                camera.z -= rightZ * speed * dt;
              }
              if (keys.has('e') || keys.has(' ')) {
                camera.y += speed * dt;
              }
              if (keys.has('q')) {
                camera.y -= speed * dt;
              }
            }

            function cameraMoveSpeed() {
              const parsed = Number(speedEl.value);
              return Number.isFinite(parsed) && parsed > 0 ? parsed : 12;
            }

            function clamp(value, min, max) {
              return Math.max(min, Math.min(max, value));
            }

            function thermalSignalColor(thermalSignal, depth) {
              const h = Math.max(0, Math.min(1, Math.log1p(Math.max(0, thermalSignal) * 20) / Math.log1p(20)));
              const d = Math.max(0, Math.min(1, depth));
              const r = Math.floor(35 + h * 220);
              const g = Math.floor(55 + Math.pow(h, 0.7) * 150 - d * 40);
              const b = Math.floor(95 + (1 - h) * 90 + d * 55);
              return 'rgb(' + r + ',' + Math.max(0, g) + ',' + Math.max(0, b) + ')';
            }

            function thermalSignalColorRgb(thermalSignal, depth) {
              const h = Math.max(0, Math.min(1, Math.log1p(Math.max(0, thermalSignal) * 20) / Math.log1p(20)));
              const d = Math.max(0, Math.min(1, depth));
              const r = Math.floor(35 + h * 220);
              const g = Math.floor(55 + Math.pow(h, 0.7) * 150 - d * 40);
              const b = Math.floor(95 + (1 - h) * 90 + d * 55);
              return [r / 255, Math.max(0, g) / 255, Math.max(0, b) / 255];
            }

            function temperatureColorRgb(temperatureKelvin, depth) {
              const normalized = Math.max(0, Math.min(1, (temperatureKelvin - 250) / 1000));
              return thermalSignalColorRgb(normalized, depth);
            }

            function avgFace(face) {
              if (!face || !face.thermalSignal || face.thermalSignal.length === 0) {
                return { thermalSignal: 0, depth: 0, lwirRadiance: 0 };
              }
              let thermalSignal = 0, depth = 0, lwirRadiance = 0;
              const lwir = face.lwirRadiance || [];
              for (let i = 0; i < face.thermalSignal.length; i++) {
                thermalSignal += face.thermalSignal[i];
                depth += face.depth[i] || 0;
                if (i < lwir.length) lwirRadiance += lwir[i] || 0;
              }
              return {
                thermalSignal: thermalSignal / face.thermalSignal.length,
                depth: depth / face.thermalSignal.length,
                lwirRadiance: lwirRadiance / Math.max(1, lwir.length)
              };
            }

            function drawPoly(points, fill) {
              if (points.some(point => point === null)) return;
              ctx.beginPath();
              ctx.moveTo(points[0].x, points[0].y);
              for (let i = 1; i < points.length; i++) ctx.lineTo(points[i].x, points[i].y);
              ctx.closePath();
              ctx.fillStyle = fill;
              ctx.fill();
              ctx.strokeStyle = 'rgba(210,230,255,0.18)';
              ctx.stroke();
            }

            function temperatureColor(temperatureKelvin, depth) {
              const normalized = Math.max(0, Math.min(1, (temperatureKelvin - 250) / 1000));
              return thermalSignalColor(normalized, depth);
            }

            function drawEntityRawFaces2D(entity) {
              const faces = [];
              const rectangles = rawFaceRectPolygons(entity);
              for (const rectangle of rectangles) {
                const corners = rawFaceRectCorners(rectangle);
                if (corners.length < 4) continue;
                faces.push({
                  corners: corners.map(p => localToWorld(entity, p)),
                  color: temperatureColor(
                      rectangle.temperatureKelvin, rectangle.depth
                  )
                });
              }
              faces.sort((a, b) => polygonDepth(b.corners) - polygonDepth(a.corners));
              for (const face of faces) {
                drawPoly(face.corners.map(project), face.color);
              }
              const center = project(entityWorldCenter(entity));
              if (center !== null) {
                ctx.fillStyle = '#dcecff';
                ctx.font = '11px Segoe UI, Arial';
                ctx.fillText(entity.id, center.x + 4, center.y - 4);
              }
            }

            function drawCube(entity) {
              if (entity.boundsOnly || !entity.faces) {
                drawCollisionBox(entity, 'rgba(255,210,120,0.84)');
                return;
              }
              const faceNames = ['UP', 'DOWN', 'EAST', 'WEST', 'SOUTH', 'NORTH'];
              const faces = [];
              for (const faceName of faceNames) {
                const polygons = textureFacePolygons(entity, faceName);
                for (const polygon of polygons) {
                  faces.push({
                    corners: polygon.corners.map(p => localToWorld(entity, p)),
                    color: thermalSignalColor(polygon.thermalSignal, polygon.depth)
                  });
                }
              }
              faces.sort((a, b) => polygonDepth(b.corners) - polygonDepth(a.corners));
              for (const face of faces) {
                drawPoly(face.corners.map(project), face.color);
              }
              const min = entity.bounds.min;
              const max = entity.bounds.max;
              const topCorner = project(localToWorld(entity, [min[0], max[1], min[2]]));
              if (topCorner !== null) {
                ctx.fillStyle = '#dcecff';
                ctx.font = '11px Segoe UI, Arial';
                ctx.fillText(entity.id, topCorner.x + 4, topCorner.y - 4);
              }
            }

            function polygonDepth(corners) {
              let depth = 0;
              for (const corner of corners) {
                depth += cameraTransform(corner).z;
              }
              return depth / Math.max(1, corners.length);
            }

            function drawCollisionBox(boundsOrEntity, strokeStyle) {
              const entity = boundsOrEntity && boundsOrEntity.bounds ? boundsOrEntity : null;
              const bounds = entity ? entity.bounds : boundsOrEntity;
              if (!bounds || !bounds.min || !bounds.max) return;
              const min = bounds.min;
              const max = bounds.max;
              const localCorners = [
                [min[0], min[1], min[2]], [max[0], min[1], min[2]],
                [min[0], max[1], min[2]], [max[0], max[1], min[2]],
                [min[0], min[1], max[2]], [max[0], min[1], max[2]],
                [min[0], max[1], max[2]], [max[0], max[1], max[2]]
              ];
              const worldCorners = entity
                ? localCorners.map(point => localToWorld(entity, point))
                : localCorners;
              const viewCorners = worldCorners.map(cameraTransform);
              const edges = [
                [0, 1], [1, 3], [3, 2], [2, 0],
                [4, 5], [5, 7], [7, 6], [6, 4],
                [0, 4], [1, 5], [2, 6], [3, 7]
              ];
              ctx.strokeStyle = strokeStyle || 'rgba(210,230,255,0.76)';
              ctx.lineWidth = 1.5;
              ctx.beginPath();
              for (const edge of edges) {
                const clipped = clipViewLineNear(viewCorners[edge[0]], viewCorners[edge[1]]);
                if (!clipped) continue;
                const a = projectView(clipped[0]);
                const b = projectView(clipped[1]);
                if (!a || !b) continue;
                ctx.moveTo(a.x, a.y);
                ctx.lineTo(b.x, b.y);
              }
              ctx.stroke();
              ctx.lineWidth = 1;
            }

            function clipViewLineNear(a, b) {
              const aInside = a.z >= NEAR_PLANE;
              const bInside = b.z >= NEAR_PLANE;
              if (!aInside && !bInside) return null;
              if (aInside && bInside) return [a, b];
              const t = (NEAR_PLANE - a.z) / (b.z - a.z);
              const hit = {
                x: a.x + (b.x - a.x) * t,
                y: a.y + (b.y - a.y) * t,
                z: NEAR_PLANE
              };
              return aInside ? [a, hit] : [hit, b];
            }



            """;

    private static final String VIEWER_HTML_SCRIPT_B = """

            function drawTerrainFace(face) {
              const clipped = clipViewPolygonNear(face.corners.map(cameraTransform));
              if (clipped.length < 3) return;
              const points = clipped.map(projectView);
              ctx.beginPath();
              ctx.moveTo(points[0].x, points[0].y);
              for (let i = 1; i < points.length; i++) ctx.lineTo(points[i].x, points[i].y);
              ctx.closePath();
              ctx.fillStyle = face.color;
              ctx.fill();
              if (face.subdivisions > 1 || face.area < 96) {
                ctx.strokeStyle = face.subdivisions > 1 ? 'rgba(8,12,18,0.42)' : 'rgba(18,24,30,0.22)';
                ctx.stroke();
              }
            }

            function clipViewPolygonNear(points) {
              const clipped = [];
              for (let i = 0; i < points.length; i++) {
                const current = points[i];
                const previous = points[(i + points.length - 1) % points.length];
                const currentInside = current.z >= NEAR_PLANE;
                const previousInside = previous.z >= NEAR_PLANE;
                if (currentInside !== previousInside) {
                  clipped.push(intersectNear(previous, current));
                }
                if (currentInside) {
                  clipped.push(current);
                }
              }
              return clipped;
            }

            function intersectNear(a, b) {
              const t = (NEAR_PLANE - a.z) / (b.z - a.z);
              return {
                x: a.x + (b.x - a.x) * t,
                y: a.y + (b.y - a.y) * t,
                z: NEAR_PLANE
              };
            }

            function terrainFaceDepth(face) {
              return cameraTransform(face.center).z;
            }

            function drawPlayer(player) {
              const pos = player.position || [0, 0, 0];
              let head;
              if (player.bounds && player.bounds.min && player.bounds.max) {
                drawCollisionBox(player.bounds, 'rgba(120,205,255,0.72)');
                const min = player.bounds.min;
                const max = player.bounds.max;
                head = project([
                  (min[0] + max[0]) * 0.5,
                  max[1],
                  (min[2] + max[2]) * 0.5
                ]);
              } else {
                head = project([pos[0], player.headY || pos[1] + 2.2, pos[2]]);
              }
              if (!head) return;
              drawNameTag(
                formatPosition(pos),
                player.name || player.id || 'player',
                head.x,
                head.y - 8
              );
            }

            function drawNameTag(primaryText, secondaryText, x, y) {
              ctx.font = '12px Segoe UI, Arial';
              const primaryWidth = ctx.measureText(primaryText).width;
              ctx.font = '11px Segoe UI, Arial';
              const secondaryWidth = ctx.measureText(secondaryText).width;
              const width = Math.ceil(Math.max(primaryWidth, secondaryWidth)) + 14;
              const height = 32;
              const left = x - width * 0.5;
              const top = y - height;
              ctx.fillStyle = 'rgba(4,8,13,0.78)';
              ctx.fillRect(left, top, width, height);
              ctx.strokeStyle = 'rgba(120,205,255,0.55)';
              ctx.strokeRect(left + 0.5, top + 0.5, width - 1, height - 1);
              ctx.font = '12px Segoe UI, Arial';
              ctx.fillStyle = '#e8f7ff';
              ctx.textAlign = 'center';
              ctx.textBaseline = 'middle';
              ctx.fillText(primaryText, x, top + 10);
              ctx.font = '11px Segoe UI, Arial';
              ctx.fillStyle = '#9fc9e7';
              ctx.fillText(secondaryText, x, top + 23);
              ctx.textAlign = 'start';
              ctx.textBaseline = 'alphabetic';
            }

            function formatPosition(pos) {
              return 'x=' + pos[0].toFixed(1) + ' y=' + pos[1].toFixed(1) + ' z=' + pos[2].toFixed(1);
            }


            function drawIrFrame(x, y, w, h) {
              const frame = lastIrFrame;
              ctx.fillStyle = '#05070b';
              ctx.fillRect(x, y, w, h);
              if (!frame || !frame.radiance || !frame.width || !frame.height) {
                ctx.strokeStyle = 'rgba(220,235,255,0.24)';
                ctx.strokeRect(x, y, w, h);
                ctx.fillStyle = '#708499';
                ctx.fillText('no frame', x + 8, y + 18);
                return;
              }
              if (frame.ok === false) {
                ctx.fillStyle = '#cf6b6b';
                ctx.fillText('ir error: ' + (frame.error || 'unknown'), x + 8, y + 18);
                if (frame.message) {
                  ctx.fillStyle = '#9fb0c2';
                  ctx.fillText(String(frame.message).slice(0, 32), x + 8, y + 34);
                }
              }
              const raster = irRaster(frame);
              ctx.save();
              ctx.imageSmoothingEnabled = frame.width > 32;
              ctx.drawImage(raster, x, y, w, h);
              ctx.restore();
              ctx.strokeStyle = 'rgba(220,235,255,0.28)';
              ctx.strokeRect(x, y, w, h);
              ctx.strokeStyle = 'rgba(230,245,255,0.36)';
              ctx.beginPath();
              ctx.moveTo(x + w * 0.5, y);
              ctx.lineTo(x + w * 0.5, y + h);
              ctx.moveTo(x, y + h * 0.5);
              ctx.lineTo(x + w, y + h * 0.5);
              ctx.stroke();
              // 追踪标记：世界锚定的菱形，随相机逐渲染帧平滑移动（原始逐帧质心以小红点
              // 保留作对照）。跟踪=绿，惯性外推=黄。
              const dotU = frame.centroidU;
              const dotV = frame.centroidV;
              if (frame.hasCentroid && Number.isFinite(dotU) && Number.isFinite(dotV)) {
                const rx = x + Math.max(0, Math.min(1, dotU)) * w;
                const ry = y + Math.max(0, Math.min(1, dotV)) * h;
                ctx.fillStyle = 'rgba(255,42,42,0.55)';
                ctx.beginPath();
                ctx.arc(rx, ry, 2, 0, Math.PI * 2);
                ctx.fill();
              }
              if (irTrackDir && irTrackPose) {
                const uv = irWorldDirToUv(irTrackDir, irTrackPose);
                if (uv && uv[0] >= -0.05 && uv[0] <= 1.05 && uv[1] >= -0.05 && uv[1] <= 1.05) {
                  const cx = x + uv[0] * w;
                  const cy = y + uv[1] * h;
                  const coasting = irTrackCoast > 0;
                  ctx.strokeStyle = coasting ? '#ffd24a' : '#39ff6a';
                  ctx.fillStyle = coasting ? 'rgba(255,210,74,0.25)' : 'rgba(57,255,106,0.25)';
                  ctx.lineWidth = 1.5;
                  ctx.beginPath();
                  ctx.moveTo(cx, cy - 6);
                  ctx.lineTo(cx + 6, cy);
                  ctx.lineTo(cx, cy + 6);
                  ctx.lineTo(cx - 6, cy);
                  ctx.closePath();
                  ctx.fill();
                  ctx.stroke();
                  ctx.lineWidth = 1;
                }
              }
              ctx.fillStyle = '#b9cbe0';
              ctx.font = '11px Segoe UI, Arial';
              ctx.fillText('peak=' + (frame.peakRadiance || 0).toExponential(2)
                + ' scale=' + (irLastAgcScale > 0
                  ? irLastAgcScale.toExponential(1)
                  : IR_DISPLAY_RADIANCE_SCALE.toExponential(1))
                + ' targets=' + (frame.targetsConsidered || 0)
                + ' rays=' + (frame.occlusionRaysUsed || 0)
                + ' samples=' + (frame.samplesProjected || 0), x, y + h + 14);
              ctx.fillText('radiance=' + (frame.totalRadiance || 0).toExponential(2)
                + ' world=' + (frame.worldVersion || 0)
                + ' dyn=' + (frame.dynamicVersion || 0), x, y + h + 28);
              ctx.fillText('cand=' + (frame.targetCandidates || 0)
                + ' src=' + (frame.targetRejectedSource || 0)
                + ' view=' + (frame.targetRejectedView || 0)
                + ' acc=' + (frame.targetAccepted || 0), x, y + h + 42);
              ctx.fillText('phys=' + (frame.physicalTargets || 0)
                + ' tex=' + (frame.physicalPositiveTexels || 0)
                + ' buckets=' + (frame.physicalSampleBuckets || 0), x, y + h + 56);
              ctx.fillText('reject f=' + (frame.physicalRejectedFacing || 0)
                + ' p=' + (frame.physicalRejectedProjection || 0)
                + ' o=' + (frame.physicalRejectedOcclusion || 0), x, y + h + 70);
              ctx.fillText('maint=' + (frame.targetMaintenanceHits || 0)
                + '/' + (frame.targetMaintenanceRays || 0), x, y + h + 84);
              if (frame.hasCentroid) {
                ctx.fillText('centroid d=' + (frame.centroidCenterDistancePixels || 0).toFixed(2)
                  + 'px angle=' + (frame.centroidOffAxisAngleDegrees || 0).toFixed(2) + 'deg', x, y + h + 98);
              }
            }

            // n×n CPU 导引头面板显示增益：场景层(绝对辐射)只作低增益背景，目标形状来自
            // 对比层 radiance-background（引擎对两通道加同一份噪声，相减后噪声抵消）。
            // 船体 293K 壳板对 288K 背景的对比只有 1e-8 量级，而热排气峰值为 1e-7 量级，
            // 绝对辐射显示(下限 2.5e-3)会把船体形状压到不可见，只剩热点——看起来就像
            // "面偏移丢失、形状出不来"。对比层按正对比像素的 p70 归一，壳板/上层建筑/
            // 桅杆随面偏移位置一起显影，热点饱和即可。空场景对比低于 1e-9 时只画场景层，
            // 不会把残余放大成虚影。只改显示增益，不改导引头物理(1/d²、对比度、噪声原样保留)。
            function irRaster(frame) {
              if (irRasterFrame === frame && irRasterCanvas) return irRasterCanvas;
              const fw = Math.max(1, frame.width || 1);
              const fh = Math.max(1, frame.height || 1);
              const raster = document.createElement('canvas');
              raster.width = fw;
              raster.height = fh;
              const rasterContext = raster.getContext('2d');
              const image = rasterContext.createImageData(fw, fh);
              const pixelCount = fw * fh;
              const background = Array.isArray(frame.background) && frame.background.length === pixelCount
                ? frame.background : null;
              const sorted = new Float64Array(pixelCount);
              const excess = new Float64Array(pixelCount);
              let peakExcess = 0;
              for (let index = 0; index < pixelCount; index++) {
                const value = frame.radiance[index] || 0;
                const backgroundValue = background ? (background[index] || 0) : 0;
                const target = background ? Math.max(0, value - backgroundValue) : 0;
                // Opaque cold surfaces remain visible at their own absolute radiance.
                // Substituting backgroundValue for non-positive contrast made terrain
                // appear to pass through the lower hull whenever it was warmer than the
                // ship. Positive contrast is still retained as a separate hot-target boost.
                sorted[index] = value;
                excess[index] = target;
                if (target > peakExcess) peakExcess = target;
              }
              sorted.sort();
              const p95 = sorted[Math.min(pixelCount - 1, Math.floor(pixelCount * 0.95))];
              const sceneScale = Math.max(p95, IR_DISPLAY_RADIANCE_SCALE, 1.0e-12);
              // 固定拐点压缩曲线（与导引头 signalStrength 同语义）：不再用任何逐帧统计
              // 做归一化。旧的正对比 p70 尺度随像素群体构成跳变（目标 1px↔3px 迁移时尺度
              // 跟着跳，显示成快速闪烁），且在强目标同帧时把弱热源归一到不可见。固定
              // 拐点下亮度只随辐亮度本身连续变化：大目标饱和、小热源保留微弱但稳定的
              // 光度。目标层按 scene+target×(1-scene) 叠加到场景层上（而不是取 max），
              // 任何正对比都严格亮过自身背景——小热源在海面上不再被场景层淹没。
              // 纯显示层映射，后端矩阵不动。
              const targetKnee = 8.0e-6;
              const targetInFrame = peakExcess > 1.0e-9;
              for (let index = 0; index < pixelCount; index++) {
                const value = frame.radiance[index] || 0;
                const backgroundValue = background ? (background[index] || 0) : 0;
                const contrast = background ? value - backgroundValue : 0;
                const targetSurface = !background || Math.abs(contrast) > 1.0e-12;
                const offset = index * 4;
                if (irWhiteBackgroundDebug && !targetSurface) {
                  // Display-only diagnostic: whiten pixels whose radiance is identical to
                  // the background matrix. Negative-contrast/cold target faces are real
                  // surfaces and must retain their own absolute radiance.
                  image.data[offset] = 255;
                  image.data[offset + 1] = 255;
                  image.data[offset + 2] = 255;
                  image.data[offset + 3] = 255;
                  continue;
                }
                const scene = Math.max(0, Math.min(1, value / sceneScale)) * 0.35;
                const target = targetInFrame && excess[index] > 1.0e-9
                  ? 1.0 - Math.exp(-excess[index] / targetKnee) : 0;
                const rgb = irColorRgb(scene + target * (1.0 - scene));
                image.data[offset] = rgb[0];
                image.data[offset + 1] = rgb[1];
                image.data[offset + 2] = rgb[2];
                image.data[offset + 3] = 255;
              }
              rasterContext.putImageData(image, 0, 0);
              irRasterCanvas = raster;
              irRasterFrame = frame;
              irLastAgcScale = targetInFrame ? targetKnee : sceneScale;
              return raster;
            }

            // Doppler gating mirrors the backend's mode thresholds (PD 5 m/s, HDN 15 m/s). The
            // authoritative mode comes from the frame, so the display never diverges from the
            // server's own gate after a mode switch.
            function radarModeVelocityGate(frame) {
              const mode = frame && frame.operatingMode ? frame.operatingMode : 'SRC';
              return mode === 'PD' ? 5.0 : mode === 'HDN' ? 15.0 : 0.0;
            }

            function radarModeRejectsVelocity(frame, radialVelocity) {
              const gate = radarModeVelocityGate(frame);
              return gate > 0 && Math.abs(radialVelocity || 0) <= gate;
            }

            function radarModeSuppressesClutter(frame) {
              const mode = frame && frame.operatingMode ? frame.operatingMode : 'SRC';
              return mode === 'PD' || mode === 'HDN';
            }

            // Backend jamming state for the current frame: any echo/detection carrying ECM.
            function radarJammingSummary(frame) {
              if (!frame) return null;
              let power = 0;
              let jammed = false;
              let rangePull = 0;
              let velocityPull = 0;
              for (const list of [frame.echoes, frame.detections]) {
                if (!Array.isArray(list)) continue;
                for (const entry of list) {
                  if (!entry) continue;
                  if (Number.isFinite(entry.jammingPower)) {
                    power = Math.max(power, entry.jammingPower);
                  }
                  if (entry.jammed) jammed = true;
                  if (Number.isFinite(entry.rangeGatePullMeters)) {
                    rangePull = Math.max(rangePull, Math.abs(entry.rangeGatePullMeters));
                  }
                  if (Number.isFinite(entry.velocityGatePullMetersPerSecond)) {
                    velocityPull = Math.max(
                      velocityPull, Math.abs(entry.velocityGatePullMetersPerSecond));
                  }
                }
              }
              return power > 0 || jammed
                ? { power, jammed, rangePull, velocityPull }
                : null;
            }

            // Processing parameters are backend-owned; the client only forwards the requested
            // pulse mode and CFAR switch so the server stays the single source of truth.
            function radarProcessingQuery() {
              return (radarPulseMode ? '&pulseMode=' + encodeURIComponent(radarPulseMode) : '')
                + '&cfar=' + (radarCfarEnabled ? 'true' : 'false');
            }

            function cameraPoseQuery() {
              const forward = cameraForward();
              const up = cameraUp();
              return 'origin=' + encodeURIComponent(
                  [camera.x, camera.y, camera.z].map(formatQueryNumber).join(','))
                + '&forward=' + encodeURIComponent(forward.map(formatQueryNumber).join(','))
                + '&up=' + encodeURIComponent(up.map(formatQueryNumber).join(','));
            }

            // Polls the authoritative side panels: fused world track files, RWR threat list and
            // weapon-chain status. All three are computed by the backend from live emissions.
            async function pollRadarPanels() {
              if (radarPanelInFlight) return;
              const now = performance.now();
              if (now - radarPanelLastFetch < 500) return;
              radarPanelInFlight = true;
              radarPanelLastFetch = now;
              const world = encodeURIComponent(worldEl.value || 'main');
              try {
                const [tracks, rwr, weapons, rwrAlerts] = await Promise.all([
                  fetch('/api/radar/world-tracks?world=' + world, { cache: 'no-store' })
                    .then(r => r.json()).catch(() => null),
                  fetch('/api/radar/rwr?world=' + world + '&' + cameraPoseQuery()
                    + '&includeOwn=true', { cache: 'no-store' })
                    .then(r => r.json()).catch(() => null),
                  fetch('/api/radar/weapons?world=' + world, { cache: 'no-store' })
                    .then(r => r.json()).catch(() => null),
                  fetch('/api/radar/rwr-alerts?world=' + world, { cache: 'no-store' })
                    .then(r => r.json()).catch(() => null)
                ]);
                radarWorldTracks = tracks && Array.isArray(tracks.worldTracks)
                  ? tracks.worldTracks : [];
                radarRwrWarnings = rwr && Array.isArray(rwr.warnings) ? rwr.warnings : [];
                radarWeapons = weapons && Array.isArray(weapons.weapons) ? weapons.weapons : [];
                rwrReceiverAlerts = rwrAlerts && Array.isArray(rwrAlerts.alerts)
                  ? rwrAlerts.alerts : [];
                rwrReceiverCount = rwrAlerts ? (rwrAlerts.receiverCount || 0) : 0;
                rwrReceiverAlertedCount = rwrAlerts ? (rwrAlerts.alertedCount || 0) : 0;
              } finally {
                radarPanelInFlight = false;
              }
            }

            // Places or removes an ECM source 900 m ahead of the camera so range/velocity gate
            // pull and the raised noise floor become observable in the returned echoes.
            function toggleRadarJammer() {
              const world = encodeURIComponent(worldEl.value || 'main');
              if (radarJammerActive) {
                fetch('/api/remove/radar-jammer?world=' + world + '&id=viewer-jammer',
                  { cache: 'no-store' }).catch(() => {});
                radarJammerActive = false;
                return;
              }
              const forward = cameraForward();
              const position = [
                camera.x + forward[0] * 900,
                camera.y + forward[1] * 900,
                camera.z + forward[2] * 900
              ];
              fetch('/api/put/radar-jammer?world=' + world + '&id=viewer-jammer'
                + '&position=' + encodeURIComponent(position.map(formatQueryNumber).join(','))
                + '&effectivePower=1e10&jammerRadius=60&rangeGatePull=18&velocityGatePull=2.5',
                { cache: 'no-store' }).catch(() => {});
              radarJammerActive = true;
            }

            // Marks the camera cell as a world-anchored RWR receiver block. The backend decides
            // whether a sweep alerts it: beam hit, line of sight, IFF, power, then band.
            function toggleRwrReceiverBlock() {
              const world = encodeURIComponent(worldEl.value || 'main');
              if (rwrReceiverActive) {
                fetch('/api/remove/rwr-receiver?world=' + world + '&id=viewer-rwr-block',
                  { cache: 'no-store' }).catch(() => {});
                rwrReceiverActive = false;
                rwrReceiverAlerts = [];
                rwrReceiverCount = 0;
                rwrReceiverAlertedCount = 0;
                return;
              }
              const forward = cameraForward();
              const up = cameraUp();
              fetch('/api/put/rwr-receiver?world=' + world + '&id=viewer-rwr-block'
                + '&position=' + encodeURIComponent(
                    [camera.x, camera.y, camera.z].map(formatQueryNumber).join(','))
                + '&forward=' + encodeURIComponent(forward.map(formatQueryNumber).join(','))
                + '&up=' + encodeURIComponent(up.map(formatQueryNumber).join(','))
                + '&faction=FRIEND',
                { cache: 'no-store' }).catch(() => {});
              rwrReceiverActive = true;
            }

            // Tags the currently locked target with the selected faction. The backend applies the
            // IFF rule, so a FRIEND tag makes fire control refuse the lock server-side.
            function applyRadarIff() {
              const targetId = radarLockTargetId
                || (radarWorldTracks.length > 0 ? radarWorldTracks[0].targetId : null);
              if (!targetId) return;
              fetch('/api/put/radar-target-attributes?world='
                + encodeURIComponent(worldEl.value || 'main')
                + '&id=' + encodeURIComponent(targetId)
                + '&faction=' + encodeURIComponent(radarIffFaction)
                + '&targetType=SHIP&threatLevel=0.7'
                + '&displayName=' + encodeURIComponent(targetId),
                { cache: 'no-store' }).catch(() => {});
            }

            // Requests launch permission for the locked target, then keeps the data link alive.
            // The backend decides authorization, mid-course state and terminal handoff.
            function requestRadarLaunch() {
              if (!radarLockTargetId) return;
              const world = encodeURIComponent(worldEl.value || 'main');
              const weaponId = 'viewer-weapon-' + Date.now();
              fetch('/api/radar/weapon/launch?world=' + world
                + '&weaponId=' + encodeURIComponent(weaponId)
                + '&targetId=' + encodeURIComponent(radarLockTargetId)
                + '&' + cameraPoseQuery() + radarProcessingQuery(),
                { cache: 'no-store' })
                .then(response => response.json())
                .then(result => {
                  if (result && result.allowed) {
                    radarWeaponId = weaponId;
                  }
                })
                .catch(() => {});
            }

            function guideRadarWeapon() {
              if (!radarWeaponId || !radarLockTargetId) return;
              fetch('/api/radar/weapon/guide?world='
                + encodeURIComponent(worldEl.value || 'main')
                + '&weaponId=' + encodeURIComponent(radarWeaponId)
                + '&targetId=' + encodeURIComponent(radarLockTargetId)
                + '&' + cameraPoseQuery(),
                { cache: 'no-store' })
                .then(response => response.json())
                .then(result => {
                  const state = result && result.weapon ? result.weapon.state : null;
                  if (state === 'IMPACT' || state === 'MISS'
                      || state === 'FUEL_EXHAUSTED' || state === 'IDLE') {
                    radarWeaponId = null;
                  }
                })
                .catch(() => {});
            }

            function toggleRadarLock() {
              const frame = lastRadarFrame;
              if (!frame || !Array.isArray(frame.tracks)) {
                radarLockTargetId = null;
                radarLockTrack = null;
                return;
              }
              let best = null;
              for (const track of frame.tracks) {
                if (track.coasting) {
                  continue;
                }
                if (track.faction === 'FRIEND') {
                  continue;
                }
                if (!best || (track.snr || 0) > (best.snr || 0)) {
                  best = track;
                }
              }
              const picked = best ? best.targetId : null;
              radarLockTargetId = radarLockTargetId === picked ? null : picked;
              radarLockTrack = radarLockTargetId ? best : null;
              radarLockMode = radarLockTargetId ? 'ACQUIRE' : 'LOST';
            }

            function pollRadarLockTrack() {
              if (!radarLockTargetId) {
                radarLockTrack = null;
                radarLockMode = 'LOST';
                return;
              }
              if (radarLockTrackInFlight) return;
              radarLockTrackInFlight = true;
              const requestedTarget = radarLockTargetId;
              const forward = cameraForward();
              const up = cameraUp();
              const origin = [camera.x, camera.y, camera.z].map(formatQueryNumber).join(',');
              fetch('/api/radar/fire-control?world=' + encodeURIComponent(worldEl.value || 'main')
                + '&targetId=' + encodeURIComponent(requestedTarget)
                + '&origin=' + encodeURIComponent(origin)
                + '&forward=' + encodeURIComponent(forward.map(formatQueryNumber).join(','))
                + '&up=' + encodeURIComponent(up.map(formatQueryNumber).join(','))
                + '&mode=' + encodeURIComponent(radarScopeMode)
                + radarProcessingQuery()
                + '&projectileSpeed=700&maximumLeadSeconds=30',
                { cache: 'no-store' })
                .then(response => response.json())
                .then(result => {
                  if (radarLockTargetId !== requestedTarget) return;
                  radarLockTrack = result && result.track ? result.track : null;
                  radarLockMode = result && result.mode ? result.mode : 'LOST';
                })
                .catch(() => {
                  radarLockMode = 'LOST';
                })
                .finally(() => {
                  radarLockTrackInFlight = false;
                });
            }

            // Digest of the exact decoded server raster. This checks transport/decoding only;
            // JavaScript no longer reproduces clutter physics or persistence.
            function radarClutterSignature(cells) {
              let nonZero = 0;
              let max = 0;
              let sum = 0;
              let crc = 0xffffffff;
              for (let i = 0; i < cells.length; i++) {
                const value = cells[i];
                if (value > 0) nonZero++;
                if (value > max) max = value;
                sum += value;
                crc ^= value;
                for (let bit = 0; bit < 8; bit++) {
                  crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
                }
              }
              return { nonZero, max, sum, crc: (crc ^ 0xffffffff) >>> 0 };
            }

            function authoritativeClutterCanvas(frame) {
              if (!frame || !frame.clutterField) return null;
              const field = frame.clutterField;
              if (field.encoding !== 'u8-base64-column-major-near-to-far'
                  || !(field.columns > 0) || !(field.rows > 0)
                  || typeof field.dataBase64 !== 'string') {
                return null;
              }
              const radarId = frame.radarId || 'radar';
              const cached = authoritativeClutterByRadar.get(radarId);
              if (cached && cached.encoded === field.dataBase64
                  && cached.columns === field.columns && cached.rows === field.rows
                  && cached.encoding === field.encoding) {
                frame.clutterDisplaySignature = cached.signature;
                return cached.canvas;
              }
              let binary;
              try {
                binary = atob(field.dataBase64);
              } catch (err) {
                return null;
              }
              const expected = field.columns * field.rows;
              if (binary.length !== expected) return null;
              const cells = new Uint8Array(expected);
              for (let index = 0; index < expected; index++) {
                cells[index] = binary.charCodeAt(index) & 0xff;
              }
              const canvas = document.createElement('canvas');
              canvas.width = field.columns;
              canvas.height = field.rows;
              const image = canvas.getContext('2d')
                .createImageData(field.columns, field.rows);
              const data = image.data;
              for (let row = 0; row < field.rows; row++) {
                for (let column = 0; column < field.columns; column++) {
                  const value = cells[column * field.rows + row] || 0;
                  const displayRow = field.rows - 1 - row;
                  radarGreenRamp(value / 255,
                    data, (displayRow * field.columns + column) * 4);
                }
              }
              canvas.getContext('2d').putImageData(image, 0, 0);
              const signature = radarClutterSignature(cells);
              authoritativeClutterByRadar.set(radarId, {
                encoded: field.dataBase64,
                columns: field.columns,
                rows: field.rows,
                encoding: field.encoding,
                canvas,
                signature
              });
              frame.clutterDisplaySignature = signature;
              return canvas;
            }

            function authoritativeInstantaneousField(frame) {
              if (!frame) return [];
              if (Array.isArray(frame.instantaneousField)) return frame.instantaneousField;
              // Compatibility only for captures from an older backend. Current servers always
              // provide instantaneousField, so the browser never rebuilds extended targets.
              const sector = Number.isFinite(frame.sectorAzimuth) ? frame.sectorAzimuth : 0;
              return Array.isArray(frame.detections) ? frame.detections
                .filter(detection => detection && detection.kind !== 'CLUTTER')
                .map(detection => ({
                  sourceId: detection.sourceId,
                  kind: detection.kind,
                  azimuthRadians: sector + (detection.signedAzimuthRadians || 0),
                  elevationRadians: detection.signedElevationRadians || 0,
                  rangeMeters: detection.measuredRange,
                  power: detection.receivedPower,
                  snr: detection.snr,
                  radialVelocity: detection.radialVelocity,
                  confidence: detection.confidence
                })) : [];
            }

            function authoritativeTargetField(frame) {
              if (!frame) return [];
              if (Array.isArray(frame.targetField)) return frame.targetField;
              // Compatibility fallback: group older per-cell authoritative returns into
              // point spans so the same draw path stays stable across backend versions.
              const spans = new Map();
              for (const cell of authoritativeInstantaneousField(frame)) {
                if (!cell || (cell.kind !== 'DIRECT'
                    && cell.kind !== 'DECOY' && cell.kind !== 'MULTIPATH')) {
                  continue;
                }
                const key = (cell.sourceId || '') + ':' + (cell.kind || '');
                const existing = spans.get(key);
                if (!existing) {
                  spans.set(key, {
                    sourceId: cell.sourceId,
                    kind: cell.kind,
                    azimuthRadians: cell.azimuthRadians,
                    elevationRadians: cell.elevationRadians,
                    rangeMeters: cell.rangeMeters,
                    azimuthMinRadians: cell.azimuthRadians,
                    azimuthMaxRadians: cell.azimuthRadians,
                    elevationMinRadians: cell.elevationRadians,
                    elevationMaxRadians: cell.elevationRadians,
                    rangeMinMeters: cell.rangeMeters,
                    rangeMaxMeters: cell.rangeMeters,
                    power: cell.power,
                    snr: cell.snr,
                    radialVelocity: cell.radialVelocity,
                    confidence: cell.confidence,
                    cellCount: 1
                  });
                  continue;
                }
                existing.azimuthMinRadians = Math.min(
                  existing.azimuthMinRadians, cell.azimuthRadians);
                existing.azimuthMaxRadians = Math.max(
                  existing.azimuthMaxRadians, cell.azimuthRadians);
                existing.elevationMinRadians = Math.min(
                  existing.elevationMinRadians, cell.elevationRadians);
                existing.elevationMaxRadians = Math.max(
                  existing.elevationMaxRadians, cell.elevationRadians);
                existing.rangeMinMeters = Math.min(
                  existing.rangeMinMeters, cell.rangeMeters);
                existing.rangeMaxMeters = Math.max(
                  existing.rangeMaxMeters, cell.rangeMeters);
                existing.power += cell.power;
                existing.snr = Math.max(existing.snr, cell.snr);
                existing.cellCount++;
              }
              return Array.from(spans.values());
            }

            function radarSignalStrength(snr, floorDb, spanDb) {
              if (!(snr > 0) || !Number.isFinite(snr)) return 0;
              return Math.max(0, Math.min(1,
                (10 * Math.log10(snr) - floorDb) / spanDb));
            }

            function radarGreenRamp(t, data, offset) {
              data[offset] = Math.round(6 + 40 * t);
              data[offset + 1] = Math.round(26 + 200 * t);
              data[offset + 2] = Math.round(18 + 120 * t);
              data[offset + 3] = Math.round(40 + 190 * t);
            }


            // Independent ship/target vector layer. Deliberately not part of the phosphor
            // (clutter/PPI) rendering: each backend span is one whole-hull vector line drawn
            // at full brightness. The span already covers the complete hull outline, so the
            // line appears at its final length as soon as the ship is detected instead of
            // unfolding while the beam sweeps across it, and its hold time is server side
            // (RadarTargetSpanRetention) so the browser never accumulates or decays it.
            function drawRadarTargetVectorLayer(
              frame, x, y, w, plotH, maxAngle, maxRange, frameAgeMs
            ) {
              const targetSpans = authoritativeTargetField(frame);
              if (!targetSpans.length) return;
              const previousCap = ctx.lineCap;
              const previousJoin = ctx.lineJoin;
              ctx.lineCap = 'butt';
              ctx.lineJoin = 'miter';
              for (const target of targetSpans) {
                if (!target || (target.kind !== 'DIRECT'
                    && target.kind !== 'DECOY' && target.kind !== 'MULTIPATH')) {
                  continue;
                }
                if (radarModeRejectsVelocity(frame, target.radialVelocity)) continue;
                const spanAzMin = Number.isFinite(target.azimuthMinRadians)
                  ? target.azimuthMinRadians : target.azimuthRadians;
                const spanAzMax = Number.isFinite(target.azimuthMaxRadians)
                  ? target.azimuthMaxRadians : target.azimuthRadians;
                const range = Number.isFinite(target.rangeMeters) && target.rangeMeters > 0
                  ? target.rangeMeters
                  : (Number.isFinite(target.rangeMinMeters) ? target.rangeMinMeters : 0);
                if (!(range > 0) || range > maxRange) continue;
                const clampedAzMin = Math.max(-maxAngle, Math.min(maxAngle, spanAzMin || 0));
                const clampedAzMax = Math.max(-maxAngle, Math.min(maxAngle, spanAzMax || 0));
                const pxMin = x + (clampedAzMin / maxAngle * 0.5 + 0.5) * w;
                const pxMax = x + (clampedAzMax / maxAngle * 0.5 + 0.5) * w;
                const py = y + plotH - (range / maxRange) * plotH;
                // The span is the whole-hull outline, so this is the ship's full drawn
                // length; an unresolved point target collapses to a minimum-length tick so
                // it still stays visible as a line element.
                const halfLength = Math.max(3, (pxMax - pxMin) * 0.5);
                const centerX = (pxMin + pxMax) * 0.5;
                const snr = Number.isFinite(target.snr) && target.snr > 0 ? target.snr : 1;
                const strength = radarSignalStrength(snr, 6, 40);
                const faction = target.faction || 'UNKNOWN';
                // Targets are green by default; decoy/multipath and IFF keep their own hue so
                // the operator can still tell a real hull from a false return.
                const color = target.kind === 'DECOY'
                  ? 'rgba(122,208,255,0.95)'
                  : target.kind === 'MULTIPATH' ? 'rgba(255,204,118,0.95)'
                    : faction === 'FRIEND' ? 'rgba(120,220,255,0.95)'
                      : faction === 'NEUTRAL' ? 'rgba(210,210,170,0.95)'
                        : 'rgba(120,255,170,0.98)';
                ctx.strokeStyle = color;
                ctx.lineWidth = 1.5 + 2.0 * strength;
                ctx.setLineDash(target.kind === 'DECOY' ? [4, 3]
                  : target.kind === 'MULTIPATH' ? [2, 2] : []);
                ctx.beginPath();
                ctx.moveTo(centerX - halfLength, py);
                ctx.lineTo(centerX + halfLength, py);
                ctx.stroke();
                ctx.setLineDash([]);
                logRadarPaint({
                  layer: 'target-vector-line', kind: target.kind,
                  sourceId: target.sourceId || null,
                  px: +(centerX - halfLength - x).toFixed(1), py: +(py - y).toFixed(1),
                  length: +(halfLength * 2).toFixed(1),
                  angleDeg: +(((clampedAzMin + clampedAzMax) * 0.5) * 180 / Math.PI).toFixed(2),
                  range: +range.toFixed(1),
                  snr: +snr.toFixed(2), strength: +strength.toFixed(3),
                  cellCount: target.cellCount || 1,
                  frameAgeMs: Math.round(frameAgeMs),
                  cam: radarPaintCamera()
                });
              }
              ctx.lineCap = previousCap;
              ctx.lineJoin = previousJoin;
            }

            """;

    private static final String VIEWER_HTML_SCRIPT_B2 = """
            function mergeGridRects(cellSet) {
              const cells = [];
              cellSet.forEach(key => {
                const split = key.indexOf(',');
                if (split <= 0) return;
                const u = Number(key.slice(0, split));
                const v = Number(key.slice(split + 1));
                if (Number.isFinite(u) && Number.isFinite(v)) cells.push([u, v]);
              });
              if (cells.length === 0) return [];
              cells.sort((a, b) => a[1] - b[1] || a[0] - b[0]);
              const used = new Set();
              const rectangles = [];
              for (const [startU, startV] of cells) {
                if (used.has(startU + ',' + startV)) continue;
                let endU = startU;
                while (cellSet.has((endU + 1) + ',' + startV)
                    && !used.has((endU + 1) + ',' + startV)) {
                  endU++;
                }
                let endV = startV;
                while (true) {
                  let fullRow = true;
                  for (let u = startU; u <= endU; u++) {
                    const key = u + ',' + (endV + 1);
                    if (!cellSet.has(key) || used.has(key)) {
                      fullRow = false;
                      break;
                    }
                  }
                  if (!fullRow) break;
                  endV++;
                }
                for (let u = startU; u <= endU; u++) {
                  for (let v = startV; v <= endV; v++) used.add(u + ',' + v);
                }
                rectangles.push({u0: startU, v0: startV, u1: endU, v1: endV});
              }
              return rectangles;
            }

            function entityAxisSize(entity) {
              const min = entity.bounds.min;
              const max = entity.bounds.max;
              return {
                x: Math.max(1, max[0] - min[0]),
                y: Math.max(1, max[1] - min[1]),
                z: Math.max(1, max[2] - min[2])
              };
            }

            function faceTexturePoint(entity, faceName, u, v, depth) {
              const min = entity.bounds.min;
              const max = entity.bounds.max;
              const sx = Math.max(1.0e-9, max[0] - min[0]);
              const sy = Math.max(1.0e-9, max[1] - min[1]);
              const sz = Math.max(1.0e-9, max[2] - min[2]);
              const d = Math.max(0, Math.min(1, depth));
              const px = min[0] + u * sx;
              const py = min[1] + v * sy;
              const pz = min[2] + v * sz;
              switch (faceName) {
                case 'EAST':
                  return [max[0] - d * sx, py, min[2] + u * sz];
                case 'WEST':
                  return [min[0] + d * sx, py, min[2] + u * sz];
                case 'UP':
                  return [px, max[1] - d * sy, pz];
                case 'DOWN':
                  return [px, min[1] + d * sy, pz];
                case 'SOUTH':
                  return [px, py, max[2] - d * sz];
                case 'NORTH':
                  return [px, py, min[2] + d * sz];
                default:
                  return [px, py, pz];
              }
            }

            function textureFacePolygons(entity, faceName) {
              let cache = entity._textureFacePolygons;
              if (!cache) cache = entity._textureFacePolygons = {};
              if (cache[faceName]) return cache[faceName];
              const polygons = [];
              const face = entity.faces && entity.faces[faceName];
              if (face && face.width > 0 && face.height > 0) {
                const width = face.width;
                const height = face.height;
                const thermal = face.thermalSignal || [];
                const lwir = face.lwirRadiance || [];
                const depths = face.depth || [];
                const depthBuckets = new Map();
                for (let v = 0; v < height; v++) {
                  for (let u = 0; u < width; u++) {
                    const index = v * width + u;
                    const absolute = index < lwir.length ? lwir[index] : 0;
                    const contrast = index < thermal.length ? thermal[index] : 0;
                    if (!(absolute > 0 || contrast > 0)) continue;
                    // A texel's depth is its authoritative inward plane offset. Adjacent
                    // texels on different planes must become separate quads; merging them
                    // and drawing one averaged offset would bridge height steps on the
                    // top/bottom faces and turn empty columns into dark phantom faces.
                    const depth = index < depths.length
                      ? Math.round((depths[index] || 0) * 4096) / 4096
                      : 0;
                    let bucket = depthBuckets.get(depth);
                    if (!bucket) {
                      bucket = new Set();
                      depthBuckets.set(depth, bucket);
                    }
                    bucket.add(u + ',' + v);
                  }
                }
                for (const [bucketDepth, active] of depthBuckets.entries()) {
                  for (const rect of mergeGridRects(active)) {
                    let sumSignal = 0;
                    let sumDepth = 0;
                    let count = 0;
                    for (let v = rect.v0; v <= rect.v1; v++) {
                      for (let u = rect.u0; u <= rect.u1; u++) {
                        const index = v * width + u;
                        sumSignal += index < thermal.length ? thermal[index] : 0;
                        sumDepth += index < depths.length ? depths[index] : 0;
                        count++;
                      }
                    }
                    if (count <= 0) continue;
                    const averageSignal = sumSignal / count;
                    const averageDepth = sumDepth / count;
                    const u0 = rect.u0 / width;
                    const v0 = rect.v0 / height;
                    const u1 = (rect.u1 + 1) / width;
                    const v1 = (rect.v1 + 1) / height;
                    const corners = [
                      faceTexturePoint(entity, faceName, u0, v0, averageDepth),
                      faceTexturePoint(entity, faceName, u1, v0, averageDepth),
                      faceTexturePoint(entity, faceName, u1, v1, averageDepth),
                      faceTexturePoint(entity, faceName, u0, v1, averageDepth)
                    ];
                    polygons.push({
                      corners,
                      thermalSignal: averageSignal,
                      depth: averageDepth
                    });
                  }
                }
              }
              cache[faceName] = polygons;
              return polygons;
            }

            function rawFacePlaneCell(raw, axisSize) {
              const x = Number(raw.x);
              const y = Number(raw.y);
              const z = Number(raw.z);
              if (!Number.isFinite(x) || !Number.isFinite(y) || !Number.isFinite(z)) {
                return null;
              }
              const depth = Math.max(0, Math.min(1, raw.depth || 0));
              let plane = Number(raw.plane);
              if (!Number.isFinite(plane)) {
                // Fallback for older snapshots; current server output carries the
                // canonical plane so the client never applies a second offset.
                switch (raw.face) {
                  case 'EAST': plane = x + 1 - depth * axisSize.x; break;
                  case 'WEST': plane = x + depth * axisSize.x; break;
                  case 'UP': plane = y + 1 - depth * axisSize.y; break;
                  case 'DOWN': plane = y + depth * axisSize.y; break;
                  case 'SOUTH': plane = z + 1 - depth * axisSize.z; break;
                  case 'NORTH': plane = z + depth * axisSize.z; break;
                  default: return null;
                }
              }
              switch (raw.face) {
                case 'EAST':
                case 'WEST':
                  return {plane, u: y, v: z};
                case 'UP':
                case 'DOWN':
                  return {plane, u: x, v: z};
                case 'SOUTH':
                case 'NORTH':
                  return {plane, u: x, v: y};
                default:
                  return null;
              }
            }

            function rawFaceRectPolygons(entity) {
              if (entity._rawFaceRectPolygons) return entity._rawFaceRectPolygons;
              const rectangles = [];
              const rawFaces = entity.rawFaces || [];
              const axisSize = entityAxisSize(entity);
              const groups = new Map();
              for (const raw of rawFaces) {
                if (!raw || raw.temperatureKelvin <= 0 || raw.exposed === false) continue;
                // Blank faces with zero absolute radiance stay invisible (same rule as
                // the old world-raw-face path): they must never render as dark quads.
                if (Number.isFinite(raw.lwirRadiance) && raw.lwirRadiance <= 0) continue;
                const cell = rawFacePlaneCell(raw, axisSize);
                if (!cell) continue;
                const depth = Math.max(0, Math.min(1, raw.depth || 0));
                const temperature = Number(raw.temperatureKelvin);
                if (!Number.isFinite(temperature) || temperature <= 0) continue;
                const key = raw.face
                    + '|' + Math.round(cell.plane * 4096) / 4096
                    + '|' + temperature.toFixed(3)
                    + '|' + depth;
                let group = groups.get(key);
                if (!group) {
                  group = {
                    face: raw.face,
                    plane: cell.plane,
                    temperatureKelvin: temperature,
                    depth,
                    cells: new Set()
                  };
                  groups.set(key, group);
                }
                group.cells.add(cell.u + ',' + cell.v);
              }
              for (const group of groups.values()) {
                for (const rect of mergeGridRects(group.cells)) {
                  rectangles.push({
                    face: group.face,
                    plane: group.plane,
                    depth: group.depth,
                    temperatureKelvin: group.temperatureKelvin,
                    u0: rect.u0,
                    v0: rect.v0,
                    u1: rect.u1,
                    v1: rect.v1
                  });
                }
              }
              entity._rawFaceRectPolygons = rectangles;
              return rectangles;
            }

            function rawFaceRectCorners(rectangle) {
              const u0 = rectangle.u0;
              const v0 = rectangle.v0;
              const u1 = rectangle.u1 + 1;
              const v1 = rectangle.v1 + 1;
              const plane = rectangle.plane;
              switch (rectangle.face) {
                case 'EAST':
                  return [[plane, u0, v0], [plane, u1, v0], [plane, u1, v1], [plane, u0, v1]];
                case 'WEST':
                  return [[plane, u0, v0], [plane, u0, v1], [plane, u1, v1], [plane, u1, v0]];
                case 'UP':
                  return [[u0, plane, v0], [u1, plane, v0], [u1, plane, v1], [u0, plane, v1]];
                case 'DOWN':
                  return [[u0, plane, v0], [u0, plane, v1], [u1, plane, v1], [u1, plane, v0]];
                case 'SOUTH':
                  return [[u0, v0, plane], [u1, v0, plane], [u1, v1, plane], [u0, v1, plane]];
                case 'NORTH':
                  return [[u0, v0, plane], [u0, v1, plane], [u1, v1, plane], [u1, v0, plane]];
                default:
                  return [];
              }
            }

            function drawRadarFrame(x, y, w, h, entities) {
              const frame = lastRadarFrame;
              const plotH = h - 8;
              const maxAngle = RADAR_SCOPE_HALF_ANGLE;
              const maxRange = frame && frame.clutterField
                  && Number.isFinite(frame.clutterField.maxRangeMeters)
                  && frame.clutterField.maxRangeMeters > 0
                ? frame.clutterField.maxRangeMeters : 4800;
              const now = performance.now();
              const frameAgeMs = Math.max(0, now - lastRadarFrameReceivedAt);
              const noisePower = frame && Number.isFinite(frame.receiverNoisePower)
                  && frame.receiverNoisePower > 0 ? frame.receiverNoisePower : 1e-12;
              const displayGrid = frame && frame.displayGrid ? frame.displayGrid : {};
              const azimuthCellWidth = Number.isFinite(displayGrid.azimuthCellWidthRadians)
                  && displayGrid.azimuthCellWidthRadians > 0
                ? displayGrid.azimuthCellWidthRadians
                : (frame && Number.isFinite(frame.beamAzimuthHalfWidthRadians)
                    ? frame.beamAzimuthHalfWidthRadians * 0.5 : Math.PI / 120);
              const rangeCellWidth = Number.isFinite(displayGrid.rangeCellWidthMeters)
                  && displayGrid.rangeCellWidthMeters > 0
                ? displayGrid.rangeCellWidthMeters
                : (frame && Number.isFinite(frame.rangeResolutionMeters)
                    && frame.rangeResolutionMeters > 0 ? frame.rangeResolutionMeters : 1);
              const targetCellWidth = Math.max(2.5,
                w * azimuthCellWidth / (2 * maxAngle));
              const targetCellHeight = Math.max(2.0,
                plotH * rangeCellWidth / maxRange);
              const clutterCanvas = authoritativeClutterCanvas(frame);
              const serverSig = frame && frame.clutterSignature;
              if (frame && serverSig && frame.clutterDisplaySignature
                  && (serverSig.crc !== frame.clutterDisplaySignature.crc
                      || serverSig.nonZero !== frame.clutterDisplaySignature.nonZero
                      || serverSig.max !== frame.clutterDisplaySignature.max
                      || serverSig.sum !== frame.clutterDisplaySignature.sum)) {
                frame.clutterSignatureMismatch = true;
              }
              ctx.fillStyle = '#03100d';
              ctx.fillRect(x, y, w, h);
              // The terrain clutter raster only contains cells the beam has actually returned
              // from; it builds up behind the sweep line and fades after it passes.
              if (clutterCanvas) {
                ctx.globalAlpha = radarModeSuppressesClutter(frame) ? 0.18 : 0.85;
                ctx.drawImage(clutterCanvas, x, y, w, plotH);
                ctx.globalAlpha = 1;
              }
              // PPI residue is already decayed and spatially resolved by the backend. The
              // browser maps the exact authoritative power to light without a second decay.
              if (frame && Array.isArray(frame.persistentField)) {
                let ppiLogBudget = 64;
                for (const cell of frame.persistentField) {
                  if (!cell || !(cell.power > 0) || !Number.isFinite(cell.rangeMeters)
                      || cell.rangeMeters <= 0 || cell.rangeMeters > maxRange) {
                    continue;
                  }
                  const age = Number.isFinite(cell.ageMs) ? cell.ageMs : 0;
                  const clampedAngle = Math.max(-maxAngle, Math.min(maxAngle, cell.azimuthRadians || 0));
                  const px = x + (clampedAngle / maxAngle * 0.5 + 0.5) * w;
                  const py = y + plotH - (cell.rangeMeters / maxRange) * plotH;
                  const effectiveSnr = cell.power / noisePower;
                  const strength = radarSignalStrength(effectiveSnr, -12, 42);
                  if (!(strength > 0)) continue;
                  const alpha = 0.12 + 0.58 * strength;
                  ctx.fillStyle = 'rgba(160,240,205,' + alpha.toFixed(3) + ')';
                  ctx.fillRect(px - targetCellWidth * 0.5, py - targetCellHeight * 0.5,
                    targetCellWidth, targetCellHeight);
                  if (alpha > 0.3 && ppiLogBudget-- > 0) {
                    logRadarPaint({
                      layer: 'ppi',
                      px: +(px - x).toFixed(1), py: +(py - y).toFixed(1),
                      angleDeg: +((cell.azimuthRadians || 0) * 180 / Math.PI).toFixed(2),
                      range: +cell.rangeMeters.toFixed(1),
                      power: cell.power, ageMs: Math.round(age),
                      alpha: +alpha.toFixed(3),
                      cam: radarPaintCamera()
                    });
                  }
                }
              }
              // Ship layer: an independent vector element, drawn on top of and completely
              // separate from the clutter/PPI phosphor layers. One backend target span becomes
              // exactly one green vector line spanning the span's azimuth extent at its
              // measured range. It has no persistence and no afterglow of its own: it exists
              // only while the backend reports the target in the current frame, so it vanishes
              // immediately when the detection stops instead of fading out slowly.
              drawRadarTargetVectorLayer(frame, x, y, w, plotH, maxAngle, maxRange, frameAgeMs);
              // The sweep line uses the backend position exactly. It is intentionally held
              // between packets instead of synthesizing client-side motion.
              const backendPos = frame && Number.isFinite(frame.sectorAzimuth)
                ? (frame.sectorAzimuth / maxAngle + 1) * 0.5 : null;
              const visualSweepPos = backendPos === null ? 0 : backendPos;
              if (visualSweepPos >= 0 && visualSweepPos <= 1) {
                const sweepX = x + visualSweepPos * w;
                const sweepTrail = ctx.createLinearGradient(sweepX - 24, 0, sweepX, 0);
                sweepTrail.addColorStop(0, 'rgba(70,255,170,0)');
                sweepTrail.addColorStop(1, 'rgba(70,255,170,0.25)');
                ctx.fillStyle = sweepTrail;
                ctx.fillRect(sweepX - 24, y, 24, plotH);
                ctx.fillStyle = 'rgba(150,255,205,0.8)';
                ctx.fillRect(sweepX - 1, y, 2, plotH);
              }
              ctx.lineWidth = 1;
              for (let tick = -3; tick <= 3; tick++) {
                const gx = x + (tick / 3) * 0.5 * w + w * 0.5;
                ctx.strokeStyle = tick === 0 ? 'rgba(120,255,190,0.55)' : 'rgba(85,255,176,0.23)';
                ctx.beginPath();
                ctx.moveTo(gx, y);
                ctx.lineTo(gx, y + plotH);
                ctx.stroke();
              }
              ctx.strokeStyle = 'rgba(85,255,176,0.23)';
              for (let ring = 1; ring <= 4; ring++) {
                const gy = y + plotH - plotH * ring / 4;
                ctx.beginPath();
                ctx.moveTo(x, gy);
                ctx.lineTo(x + w, gy);
                ctx.stroke();
              }
              ctx.fillStyle = '#6c9588';
              ctx.font = '10px Segoe UI, Arial';
              ctx.fillText('-45°', x + 2, y + plotH - 3);
              ctx.fillText('0°', x + w * 0.5 - 6, y + plotH - 3);
              ctx.fillText('+45°', x + w - 26, y + plotH - 3);
              if (frame && Number.isFinite(frame.sweepElevationRadians)) {
                const elDeg = (frame.sweepElevationRadians * 180 / Math.PI).toFixed(1);
                ctx.fillStyle = '#6c9588';
                ctx.fillText('EL ' + elDeg + '°', x + w - 70, y + 14);
              }
              // Elevation scale on the left edge of the radar square: 0° sits at the midpoint
              // of the left border (not at the range-zero line), positive up, negative down.
              // A bright marker shows the beam's elevation extent (±2° around the current
              // scan elevation, i.e. the "cone height" on the elevation axis).
              if (frame && Number.isFinite(frame.sweepElevationRadians)) {
                const axisX = x + 2;
                const zeroY = y + plotH * 0.5;
                const scale = (plotH * 0.5 - 10) / 15;   // px per degree, +15° near the top
                const elToY = elDeg => zeroY - elDeg * scale;
                ctx.strokeStyle = 'rgba(85,255,176,0.4)';
                ctx.lineWidth = 1;
                ctx.beginPath();
                ctx.moveTo(axisX, y + 6);
                ctx.lineTo(axisX, y + plotH - 6);
                ctx.stroke();
                ctx.fillStyle = '#6c9588';
                ctx.font = '9px Segoe UI, Arial';
                for (let elDeg = -5; elDeg <= 15; elDeg += 5) {
                  const py = elToY(elDeg);
                  ctx.beginPath();
                  ctx.moveTo(axisX - 2, py);
                  ctx.lineTo(axisX + 2, py);
                  ctx.stroke();
                  ctx.fillText(elDeg + '°', axisX + 4, py + 3);
                }
                const centerPy = elToY(frame.sweepElevationRadians * 180 / Math.PI);
                const halfPy = 2.0 * scale;
                ctx.strokeStyle = 'rgba(150,255,205,0.95)';
                ctx.lineWidth = 3;
                ctx.beginPath();
                ctx.moveTo(axisX, Math.max(y + 6, centerPy - halfPy));
                ctx.lineTo(axisX, Math.min(y + plotH - 6, centerPy + halfPy));
                ctx.stroke();
              }
              if (!frame || !Array.isArray(frame.tracks)) {
                ctx.fillText('no radar frame', x + 8, y + 18);
                return;
              }
              const lockedTrack = radarLockTargetId
                ? frame.tracks.find(track => track.targetId === radarLockTargetId) : null;
              const lockedSpan = radarLockTargetId && targetSpans.length > 0
                ? targetSpans.find(target => target.sourceId === radarLockTargetId
                    && target.kind !== 'MULTIPATH') : null;
              if (lockedTrack) {
                // Track azimuth already includes the scan offset; it is the target bearing in
                // the radar's own frame, so no camera compensation applies here.
                ctx.strokeStyle = lockedTrack.coasting ? '#b8a868' : '#ffe27a';
                ctx.lineWidth = 1.5;
                if (lockedSpan) {
                  const spanAzMin = Number.isFinite(lockedSpan.azimuthMinRadians)
                    ? lockedSpan.azimuthMinRadians : lockedSpan.azimuthRadians;
                  const spanAzMax = Number.isFinite(lockedSpan.azimuthMaxRadians)
                    ? lockedSpan.azimuthMaxRadians : lockedSpan.azimuthRadians;
                  const spanRangeMin = Number.isFinite(lockedSpan.rangeMinMeters)
                      && lockedSpan.rangeMinMeters > 0
                    ? lockedSpan.rangeMinMeters : lockedSpan.rangeMeters;
                  const spanRangeMax = Number.isFinite(lockedSpan.rangeMaxMeters)
                      && lockedSpan.rangeMaxMeters > 0
                    ? lockedSpan.rangeMaxMeters : lockedSpan.rangeMeters;
                  const clampedAzMin = Math.max(
                    -maxAngle, Math.min(maxAngle, spanAzMin || 0));
                  const clampedAzMax = Math.max(
                    -maxAngle, Math.min(maxAngle, spanAzMax || 0));
                  const clampedRangeMin = Math.max(
                    0, Math.min(maxRange, spanRangeMin));
                  const clampedRangeMax = Math.max(
                    0, Math.min(maxRange, spanRangeMax));
                  const pxMin = x + (clampedAzMin / maxAngle * 0.5 + 0.5) * w;
                  const pxMax = x + (clampedAzMax / maxAngle * 0.5 + 0.5) * w;
                  const pyMax = y + plotH - (clampedRangeMin / maxRange) * plotH;
                  const pyMin = y + plotH - (clampedRangeMax / maxRange) * plotH;
                  const lockX = Math.min(pxMin, pxMax) - 4;
                  const lockY = Math.min(pyMin, pyMax) - 4;
                  const lockWidth = Math.max(6, Math.abs(pxMax - pxMin) + 8);
                  const lockHeight = Math.max(6, Math.abs(pyMax - pyMin) + 8);
                  ctx.strokeRect(lockX, lockY, lockWidth, lockHeight);
                  ctx.fillStyle = '#ffe27a';
                  ctx.font = '10px Segoe UI, Arial';
                  ctx.fillText('LOCK ' + radarLockTargetId, lockX + 4, lockY - 4);
                } else {
                  const angle = lockedTrack.signedAzimuthRadians || 0;
                  const range = Number.isFinite(lockedTrack.measuredRange)
                    ? lockedTrack.measuredRange : 0;
                  const clampedAngle = Math.max(-maxAngle, Math.min(maxAngle, angle));
                  const px = x + (clampedAngle / maxAngle * 0.5 + 0.5) * w;
                  const py = y + plotH
                    - Math.max(0, Math.min(1, range / maxRange)) * plotH;
                  ctx.beginPath();
                  ctx.moveTo(px, py - 10);
                  ctx.lineTo(px + 10, py);
                  ctx.lineTo(px, py + 10);
                  ctx.lineTo(px - 10, py);
                  ctx.closePath();
                  ctx.stroke();
                  ctx.fillStyle = '#ffe27a';
                  ctx.font = '10px Segoe UI, Arial';
                  ctx.fillText('LOCK ' + radarLockTargetId, px + 12, py - 8);
                }
              }
              ctx.fillStyle = '#a9e9cf';
              ctx.font = 'bold 11px Segoe UI, Arial';
              // Mode/pattern/PRF come from the backend frame, not the local selector, so the
              // scope always reports what the server actually processed.
              const shownPulse = frame.pulseMode ? '/' + frame.pulseMode : '';
              const modeLabel = (frame.operatingMode || radarScopeMode)
                + '/' + (frame.scanPattern || radarPatternMode) + shownPulse;
              ctx.textAlign = 'right';
              ctx.fillText(modeLabel, x + w - 6, y + 12);
              ctx.textAlign = 'left';
              ctx.strokeStyle = 'rgba(130,255,195,0.45)';
              ctx.strokeRect(x, y, w, h);
              ctx.fillStyle = frame.ok === false ? '#cf6b6b' : '#a9e9cf';
              ctx.font = '11px Segoe UI, Arial';
              ctx.fillText('echoes=' + frame.echoes.length
                + ' detections=' + (Array.isArray(frame.detections) ? frame.detections.length : 0)
                + ' cells=' + authoritativeInstantaneousField(frame).length,
                x + 4, y + h + 14);
              ctx.fillText('rays=' + (frame.occlusionRaysUsed || 0)
                + ' cache=' + (frame.visibilityCacheHits || 0)
                + ' max=4.8km', x + 4, y + h + 28);
              if (radarLockTargetId) {
                const contact = radarLockTrack;
                ctx.fillStyle = '#ffe27a';
                ctx.fillText(radarLockMode + ' ' + radarLockTargetId + (contact
                  ? (contact.coasting ? ' COAST' : ' TRACK')
                    + ' snr=' + (contact.snr || 0).toFixed(1)
                    + ' conf=' + (contact.confidence || 0).toFixed(2)
                    + ' d=' + (contact.measuredRange || 0).toFixed(0) + 'm'
                  : ' (no track data)'), x + 4, y + h + 42);
              }
              if (lastSensorTiming) {
                ctx.fillText('index=' + (lastSensorTiming.indexBuildMs || 0).toFixed(2)
                  + ' radar=' + (lastSensorTiming.radarMs || 0).toFixed(2)
                  + ' ir=' + (lastSensorTiming.infraredMs || 0).toFixed(2)
                  + ' total=' + (lastSensorTiming.fullChainMs || 0).toFixed(2) + 'ms', x + 4, y + h + 56);
              }
              // All four lines below are pure renderings of backend fields: ECM state, the
              // fused world track file, the RWR threat list and weapon-chain status.
              let extraLine = y + h + 70;
              const jamming = radarJammingSummary(frame);
              if (jamming) {
                ctx.fillStyle = jamming.jammed ? '#ff9d6b' : '#ffd08a';
                ctx.fillText('ECM ' + (jamming.jammed ? 'JAMMED' : 'active')
                  + ' pwr=' + jamming.power.toExponential(1)
                  + ' rgp=' + jamming.rangePull.toFixed(0) + 'm'
                  + ' vgp=' + jamming.velocityPull.toFixed(1) + 'm/s',
                  x + 4, extraLine);
                extraLine += 14;
              }
              if (radarWorldTracks.length > 0) {
                ctx.fillStyle = '#9fd8ff';
                const fused = radarWorldTracks[0];
                ctx.fillText('fused=' + radarWorldTracks.length
                  + ' ' + (fused.displayName || fused.targetId)
                  + ' ' + (fused.faction || 'UNKNOWN')
                  + '/' + (fused.targetType || 'UNKNOWN')
                  + ' thr=' + ((fused.threatLevel || 0) * 100).toFixed(0) + '%'
                  + ' via=' + (fused.lastRadarId || '-')
                  + (fused.coasting ? ' COAST' : ''),
                  x + 4, extraLine);
                extraLine += 14;
              }
              if (radarRwrWarnings.length > 0) {
                const top = radarRwrWarnings[0];
                ctx.fillStyle = top.lockSignal ? '#ff7a7a' : '#ffbe6b';
                ctx.fillText('RWR ' + radarRwrWarnings.length + ' '
                  + top.radarId + ' ' + top.operatingMode
                  + (top.lockSignal ? ' LOCK' : ' scan')
                  + ' brg=' + ((top.azimuthRadians || 0) * 180 / Math.PI).toFixed(0) + '\u00b0'
                  + ' d=' + (top.estimatedRangeMeters || 0).toFixed(0) + 'm'
                  + ' thr=' + ((top.threatLevel || 0) * 100).toFixed(0) + '%',
                  x + 4, extraLine);
                extraLine += 14;
              }
              if (rwrReceiverCount > 0 || rwrReceiverAlerts.length > 0) {
                const alerted = rwrReceiverAlerts.find(alert => alert && alert.alerted);
                const shown = alerted || rwrReceiverAlerts[0];
                ctx.fillStyle = alerted ? '#ff6b6b' : '#8fb7d6';
                let line = 'RWR-BLK ant=' + rwrReceiverCount
                  + ' hit=' + rwrReceiverAlertedCount
                  + '/' + rwrReceiverAlerts.length;
                if (shown) {
                  line += ' ' + shown.receiverId + ' <- ' + shown.radarId
                    + ' ' + shown.verdict
                    + ' p=' + (shown.receivedPower || 0).toExponential(1)
                    + ' lam=' + (shown.wavelength || 0).toExponential(1) + 'm';
                  if (shown.warning) {
                    line += ' brg='
                      + ((shown.warning.azimuthRadians || 0) * 180 / Math.PI).toFixed(0)
                      + '\u00b0 thr='
                      + ((shown.warning.threatLevel || 0) * 100).toFixed(0) + '%';
                  }
                }
                ctx.fillText(line, x + 4, extraLine);
                extraLine += 14;
              }
              if (radarWeapons.length > 0) {
                const weapon = radarWeapons[0];
                ctx.fillStyle = '#ffe27a';
                ctx.fillText('WPN ' + radarWeapons.length + ' ' + weapon.state
                  + ' -> ' + (weapon.targetId || '-')
                  + (weapon.handoff ? ' handoff=' + weapon.handoff.status : ''),
                  x + 4, extraLine);
                extraLine += 14;
              }
            }

            function irColorRgb(t) {
              const v = Math.max(0, Math.min(1, t));
              const r = Math.round(12 + 243 * Math.min(1, v * 1.45));
              const g = Math.round(18 + 210 * Math.max(0, Math.min(1, (v - 0.18) * 1.55)));
              const b = Math.round(28 + 90 * Math.max(0, Math.min(1, (v - 0.65) * 2.8)));
              return [r, g, b];
            }

            function draw() {
              sceneTimeSeconds = performance.now() / 1000;
              refreshSensorFrame(false);
              updateRadarDisplayForViewMotion();
              refreshRadarRequestGeneration();
              expireStaleRadarFrame();
              pollRadarFrame();
              renderTerrainWebGl();
              ctx.clearRect(0, 0, canvas.clientWidth, canvas.clientHeight);
              if (!glRenderer) {
                ctx.fillStyle = '#080b10';
                ctx.fillRect(0, 0, canvas.clientWidth, canvas.clientHeight);
              }
              if (!lastSnapshot) return;
              if (!glRenderer) {
                const terrainFaces = terrainMeshFaces.slice();
                terrainFaces.sort((a, b) => terrainFaceDepth(b) - terrainFaceDepth(a));
                for (const face of terrainFaces) drawTerrainFace(face);
              }
              // Painter sorting is only needed by the 2D canvas fallback; the WebGL
              // path depth-tests, so it skips the per-frame O(N log N) sort entirely.
              const entities = glRenderer
                ? lastSnapshot.entities
                : lastSnapshot.entities.slice().sort((a, b) => {
                  return centerDepth(b) - centerDepth(a);
                });
              let entityRenderStats = null;
              if (glRenderer) {
                entityRenderStats = renderEntitiesWebGl(entities);
              }
              for (const entity of entities) {
                if (glRenderer) continue;
                if (entity.rawFaces && entity.rawFaces.length > 0) {
                  drawEntityRawFaces2D(entity);
                } else {
                  drawCube(entity);
                }
              }
              const players = (lastSnapshot.players || []).slice().sort((a, b) => {
                return pointDepth(b.position) - pointDepth(a.position);
              });
              for (const player of players) drawPlayer(player);
              drawSensorWindows(entities);
              drawGuidanceReplay();
              drawGuidanceLiveTrails();
              postViewerDebugFrame(entities, entityRenderStats || {
                webgl: false,
                entityInputCount: entities.length,
                solidVertexCount: 0,
                lineVertexCount: 0,
                solidTriangleCount: 0,
                lineSegmentCount: 0
              });
            }

            function centerDepth(entity) {
              const projected = project(entityWorldCenter(entity));
              return projected ? projected.depth : -Infinity;
            }

            function pointDepth(point) {
              const projected = project(point || [0, 0, 0]);
              return projected ? projected.depth : -Infinity;
            }

            function postViewerDebugFrame(entities, renderStats) {
              // Off by default: the per-entity face-level debug payload costs CPU
              // (camera transforms per corner) and a JSON POST every ~95 ms. Enable
              // explicitly with ?viewerDebug=1 when a remote frame dump is needed.
              if (!viewerDebugPostEnabled) return;
              const now = performance.now();
              if (viewerDebugInFlight || now - lastViewerDebugPostMs < 95) return;
              lastViewerDebugPostMs = now;
              viewerDebugInFlight = true;
              const payload = buildViewerDebugFrame(entities, renderStats || {});
              fetch('/api/debug/viewer-frame', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload),
                cache: 'no-store'
              }).catch(() => {
              }).finally(() => {
                viewerDebugInFlight = false;
              });
            }

            function buildViewerDebugFrame(entities, renderStats) {
              const entityList = entities || [];
              let rawFaces = 0;
              let worldRawFaces = 0;
              let totalThermalSignal = 0;
              let projectedThermalEntities = 0;
              const entityDebug = [];
              for (const entity of entityList.slice(0, 256)) {
                const debug = viewerEntityDebug(entity);
                entityDebug.push(debug);
                rawFaces += debug.rawFaces;
                worldRawFaces += debug.worldRawFaces;
                totalThermalSignal += debug.totalThermalSignal;
                if (debug.centerProjected) projectedThermalEntities++;
              }
              return {
                worldId: worldEl.value || 'main',
                epochMillis: Date.now(),
                performanceNowMs: performance.now(),
                statusText: statusEl.textContent || '',
                canvas: {
                  clientWidth: canvas.clientWidth,
                  clientHeight: canvas.clientHeight,
                  width: canvas.width,
                  height: canvas.height,
                  devicePixelRatio: window.devicePixelRatio || 1
                },
                camera: {
                  x: camera.x,
                  y: camera.y,
                  z: camera.z,
                  yaw: camera.yaw,
                  pitch: camera.pitch,
                  zoom: camera.zoom,
                  forward: cameraForward(),
                  up: cameraUp()
                },
                snapshot: lastSnapshot ? {
                  version: lastSnapshot.version || 0,
                  terrainVersion: lastSnapshot.terrainVersion || 0,
                  entityCount: (lastSnapshot.entities || []).length,
                  playerCount: (lastSnapshot.players || []).length,
                  lodBlockCount: lastSnapshot.lodBlockCount || 0,
                  physicalEntityCount: lastSnapshot.physicalEntityCount || 0,
                  volumetricThermalSourceCount: lastSnapshot.volumetricThermalSourceCount || 0,
                  terrainCellCount: lastSnapshot.terrainCellCount || 0,
                  truncated: !!lastSnapshot.truncated
                } : null,
                terrain: {
                  mode: terrainMode(),
                  meshFaces: terrainMeshFaces.length
                },
                render: renderStats || {},
                totals: {
                  rawFaces,
                  worldRawFaces,
                  totalThermalSignal,
                  projectedThermalEntities
                },
                entities: entityDebug
              };
            }

            function viewerEntityDebug(entity) {
              const center = entity && entity.bounds ? entityWorldCenter(entity) : [0, 0, 0];
              const centerView = cameraTransform(center);
              const centerProjected = centerView.z > NEAR_PLANE;
              const raw = entity && entity.rawFaces ? entity.rawFaces : [];
              const worldRaw = entity && entity.worldRawFaces ? entity.worldRawFaces : [];
              let finiteWorldCorners = 0;
              let projectedWorldFaces = 0;
              let frontWorldFaces = 0;
              for (const face of worldRaw) {
                if (!face || !face.corners || face.corners.length < 4) continue;
                let finite = 0;
                let projected = 0;
                let inFront = 0;
                for (const corner of face.corners) {
                  if (!corner || corner.length < 3) continue;
                  if (Number.isFinite(corner[0]) && Number.isFinite(corner[1]) && Number.isFinite(corner[2])) {
                    finite++;
                    const view = cameraTransform(corner);
                    if (view.z > NEAR_PLANE) inFront++;
                    if (project(corner)) projected++;
                  }
                }
                finiteWorldCorners += finite;
                if (inFront > 0) frontWorldFaces++;
                if (projected >= 3) projectedWorldFaces++;
              }
              return {
                id: entity && entity.id || '',
                type: entity && entity.type || '',
                boundsOnly: !!(entity && entity.boundsOnly),
                hasFaces: !!(entity && entity.faces),
                totalThermalSignal: Number(entity && entity.totalThermalSignal || 0),
                peakThermalSignal: Number(entity && entity.peakThermalSignal || 0),
                rawFaces: raw.length,
                worldRawFaces: worldRaw.length,
                finiteWorldCorners,
                frontWorldFaces,
                projectedWorldFaces,
                center,
                centerViewZ: centerView.z,
                centerProjected,
                position: entity && entity.position || null,
                bounds: entity && entity.bounds || null
              };
            }

            // ---- 3D 导引回放平台 ----
            // 复用 /api/guidance/runs 与 /api/guidance/run，在三维地形上叠加导弹轨迹与船只航迹。
            const guidanceRunsDirEl = document.getElementById('guidance-runs-dir');
            const guidanceRunSelectEl = document.getElementById('guidance-run-select');
            const guidanceFrameSliderEl = document.getElementById('guidance-frame-slider');
            const guidanceFrameLabelEl = document.getElementById('guidance-frame-label');
            const guidancePlayBtnEl = document.getElementById('guidance-play-btn');
            let guidanceRun = null;
            let guidancePlaying = false;
            let guidancePlayTimer = null;

            function guidanceRunsDir() {
              return guidanceRunsDirEl.value || '.tmp/guidance-runs';
            }

            async function guidanceLoadRuns() {
              const dir = encodeURIComponent(guidanceRunsDir());
              const data = await (await fetch('/api/guidance/runs?dir=' + dir, { cache: 'no-store' })).json();
              guidanceRunSelectEl.innerHTML = '';
              (data.runs || []).forEach((entry) => {
                const option = document.createElement('option');
                option.value = entry.id;
                option.textContent = entry.id
                  + ' [' + (entry.seekerKind || '?') + '] '
                  + (entry.hit ? 'HIT' : 'MISS ' + (entry.missReason || ''))
                  + (entry.minApproach ? ' ' + Number(entry.minApproach).toFixed(1) + 'm' : '');
                guidanceRunSelectEl.appendChild(option);
              });
              if (guidanceRunSelectEl.options.length > 0) {
                guidanceRunSelectEl.selectedIndex = guidanceRunSelectEl.options.length - 1;
                await guidanceLoadRun();
              } else {
                guidanceRun = null;
                guidanceFrameLabelEl.textContent = 'no runs in ' + guidanceRunsDir();
              }
            }

            async function guidanceLoadRun() {
              if (!guidanceRunSelectEl.value) {
                guidanceRun = null;
                return;
              }
              const dir = encodeURIComponent(guidanceRunsDir());
              const id = encodeURIComponent(guidanceRunSelectEl.value);
              guidanceRun = await (await fetch(
                '/api/guidance/run?dir=' + dir + '&id=' + id, { cache: 'no-store' })).json();
              guidanceFrameSliderEl.max = Math.max(0, (guidanceRun.frames || []).length - 1);
              guidanceFrameSliderEl.value = 0;
              guidanceUpdateFrameLabel();
            }

            function guidanceCurrentFrameIndex() {
              if (!guidanceRun || !(guidanceRun.frames || []).length) return -1;
              const raw = Number(guidanceFrameSliderEl.value);
              const parsed = Number.isFinite(raw) ? raw : 0;
              return Math.min(guidanceRun.frames.length - 1, Math.max(0, parsed));
            }

            function guidanceUpdateFrameLabel() {
              const index = guidanceCurrentFrameIndex();
              if (index < 0 || !guidanceRun) {
                guidanceFrameLabelEl.textContent = 'no run loaded';
                return;
              }
              const frame = guidanceRun.frames[index];
              const outcome = guidanceRun.outcome || {};
              guidanceFrameLabelEl.textContent = 'frame ' + index + '/' + (guidanceRun.frames.length - 1)
                + ' t=' + (frame ? (frame.t / 1e9).toFixed(2) + 's' : '-')
                + (outcome.hit ? ' HIT ' + (outcome.hitVesselId || '') : ' MISS ' + (outcome.missReason || ''));
            }

            function guidanceTogglePlay() {
              guidancePlaying = !guidancePlaying;
              if (guidancePlayTimer) {
                clearInterval(guidancePlayTimer);
                guidancePlayTimer = null;
              }
              guidancePlayBtnEl.textContent = guidancePlaying ? 'pause' : 'play';
              if (guidancePlaying) {
                guidancePlayTimer = setInterval(() => {
                  const max = Number(guidanceFrameSliderEl.max) || 0;
                  let next = Number(guidanceFrameSliderEl.value) || 0;
                  next = next >= max ? 0 : next + 1;
                  guidanceFrameSliderEl.value = next;
                  guidanceUpdateFrameLabel();
                }, 60);
              }
            }

            function guidanceWorldPoint(p) {
              if (!p || p.length < 3) return null;
              const projected = project([Number(p[0]), Number(p[1]), Number(p[2])]);
              if (!projected) return null;
              if (!Number.isFinite(projected.x) || !Number.isFinite(projected.y)) return null;
              // 钳制投影坐标：轨迹点掠过相机近平面时 view.z 趋近 0.2，
              // 未钳制的坐标会爆炸到数十万像素，canvas 逐帧描边会直接卡死标签页。
              const limit = Math.max(canvas.clientWidth, canvas.clientHeight) * 4 + 1024;
              projected.x = Math.max(-limit, Math.min(limit, projected.x));
              projected.y = Math.max(-limit, Math.min(limit, projected.y));
              return projected;
            }

            function drawGuidanceReplay() {
              if (!guidanceRun || !(guidanceRun.frames || []).length) return;
              const frames = guidanceRun.frames;
              const current = guidanceCurrentFrameIndex();
              if (current < 0) return;

              // 船只真值航迹（灰线 + 端点标记）
              const tracks = new Map();
              for (let i = 0; i <= current; i++) {
                const truth = frames[i].truth || {};
                for (const id of Object.keys(truth)) {
                  if (!tracks.has(id)) tracks.set(id, []);
                  tracks.get(id).push(truth[id]);
                }
              }
              for (const [id, points] of tracks) {
                if (!points || points.length < 2) continue;
                ctx.strokeStyle = 'rgba(150,170,190,0.85)';
                ctx.lineWidth = 1;
                ctx.beginPath();
                let started = false;
                for (const v of points) {
                  const p = guidanceWorldPoint(v);
                  if (!p) { started = false; continue; }
                  if (!started) { ctx.moveTo(p.x, p.y); started = true; } else { ctx.lineTo(p.x, p.y); }
                }
                ctx.stroke();
                const last = guidanceWorldPoint(points[points.length - 1]);
                if (last) {
                  ctx.fillStyle = '#9fb4c5';
                  ctx.fillRect(last.x - 3, last.y - 3, 6, 6);
                  ctx.fillStyle = '#cfd8e3';
                  ctx.font = '11px Segoe UI, Arial';
                  ctx.textAlign = 'start';
                  ctx.textBaseline = 'alphabetic';
                  ctx.fillText(id, last.x + 6, last.y - 6);
                }
              }

              // 导弹轨迹：锁定绿 / 失明黄
              for (let i = 1; i <= current; i++) {
                const a = guidanceWorldPoint(frames[i - 1].pos);
                const b = guidanceWorldPoint(frames[i].pos);
                if (!a || !b) continue;
                const seeker = frames[i].seeker || {};
                ctx.strokeStyle = seeker.hasTarget ? 'rgba(95,211,95,0.9)' : 'rgba(211,185,95,0.9)';
                ctx.lineWidth = 1.5;
                ctx.beginPath();
                ctx.moveTo(a.x, a.y);
                ctx.lineTo(b.x, b.y);
                ctx.stroke();
              }

              // 事件标记（命中/脱靶/锁定等）
              const frameTime = frames[current].t;
              ctx.font = '10px Segoe UI, Arial';
              ctx.textAlign = 'start';
              ctx.textBaseline = 'alphabetic';
              for (const event of (guidanceRun.events || [])) {
                if (event.t > frameTime) continue;
                const p = guidanceWorldPoint(event.pos);
                if (!p) continue;
                ctx.fillStyle = event.type === 'HIT' ? '#5fd35f'
                  : (event.type === 'TIMEOUT' || event.type === 'TERRAIN_CRASH') ? '#e05a5a' : '#6fa8dc';
                ctx.beginPath();
                ctx.arc(p.x, p.y, event.type === 'HIT' ? 6 : 4, 0, Math.PI * 2);
                ctx.fill();
                ctx.fillStyle = '#cfd8e3';
                ctx.fillText(event.type + (event.detail ? ' ' + event.detail : ''), p.x + 8, p.y + 4);
              }

              // 当前导弹位置
              const here = guidanceWorldPoint(frames[current].pos);
              if (here) {
                ctx.fillStyle = '#ffffff';
                ctx.beginPath();
                ctx.arc(here.x, here.y, 3, 0, Math.PI * 2);
                ctx.fill();
              }
            }

            document.getElementById('guidance-load-runs').addEventListener('click', () => {
              guidanceLoadRuns().catch((e) => {
                guidanceFrameLabelEl.textContent = 'load failed: ' + e;
              });
            });
            guidanceRunSelectEl.addEventListener('change', () => {
              guidanceLoadRun().catch(() => {});
            });
            guidanceFrameSliderEl.addEventListener('input', guidanceUpdateFrameLabel);
            guidancePlayBtnEl.addEventListener('click', guidanceTogglePlay);

            // ---- 仿真世界开关 ----
            // off = 正常世界逻辑；on = 服务端烘焙/加载噪声地形 + 启动导弹/船只场景，viewer 切换 world。
            const guidanceModeBtnEl = document.getElementById('guidance-mode-btn');
            let guidanceModeOn = false;
            let guidancePreviousWorld = 'main';

            function guidanceSetModeButton(running) {
              guidanceModeOn = !!running;
              guidanceModeBtnEl.textContent = 'guidance: ' + (running ? 'on' : 'off');
              guidanceModeBtnEl.style.background = running ? '#2a3d2f' : '';
            }

            async function guidanceFetchMode() {
              try {
                const data = await (await fetch('/api/guidance/mode', { cache: 'no-store' })).json();
                if (data.available) {
                  guidanceSetModeButton(!!data.running);
                  if (data.running && data.world && worldEl.value === 'main') {
                    worldEl.value = data.world;
                    resetWorldCache(data.world);
                    loadWorld().then(() => scheduleTerrainSync(true)).catch(() => updateStatus('disconnected'));
                  }
                }
              } catch (e) { /* scene not configured */ }
            }

            async function guidanceToggleMode() {
              try {
                if (!guidanceModeOn) {
                  guidanceModeBtnEl.textContent = 'guidance: starting...';
                  const data = await (await fetch('/api/guidance/mode?action=on', { cache: 'no-store' })).json();
                  if (data.ok && data.world) {
                    guidancePreviousWorld = worldEl.value || 'main';
                    worldEl.value = data.world;
                    guidanceSetModeButton(true);
                    resetWorldCache(data.world);
                    loadWorld().then(() => scheduleTerrainSync(true)).catch(() => updateStatus('disconnected'));
                  } else {
                    guidanceSetModeButton(false);
                    guidanceModeBtnEl.textContent = 'guidance: failed';
                  }
                } else {
                  guidanceModeBtnEl.textContent = 'guidance: stopping...';
                  await fetch('/api/guidance/mode?action=off', { cache: 'no-store' });
                  worldEl.value = guidancePreviousWorld || 'main';
                  guidanceSetModeButton(false);
                  resetWorldCache(worldEl.value);
                  loadWorld().then(() => scheduleTerrainSync(true)).catch(() => updateStatus('disconnected'));
                }
              } catch (e) {
                guidanceSetModeButton(false);
                guidanceModeBtnEl.textContent = 'guidance: error';
              }
            }
            guidanceModeBtnEl.addEventListener('click', guidanceToggleMode);


            guidanceFetchMode();

            // ---- 实时轨迹折线（与回放同一套画线逻辑，不再落幽灵盒实体）----
            // 测试平台轨迹仅在 guidance 模式拉取；真实有导引头实体的轨迹在所有世界
            // 始终从 /api/guidance/entity-trails 拉取，二者复用同一套绿/黄分段样式。
            let guidanceLiveTrails = null;
            let guidedEntityTrails = null;

            async function refreshGuidanceLiveTrails() {
              if (!guidanceModeOn) {
                guidanceLiveTrails = null;
                return;
              }
              try {
                const data = await (await fetch('/api/guidance/live/trails', { cache: 'no-store' })).json();
                guidanceLiveTrails = data && data.ok ? data : null;
              } catch (e) {
                guidanceLiveTrails = null;
              }
            }
            setInterval(refreshGuidanceLiveTrails, 100);

            async function refreshGuidedEntityTrails() {
              const worldId = worldEl.value || 'main';
              try {
                const data = await (await fetch('/api/guidance/entity-trails?world='
                  + encodeURIComponent(worldId), { cache: 'no-store' })).json();
                if (worldId === (worldEl.value || 'main')) {
                  guidedEntityTrails = data && data.ok ? data : null;
                }
              } catch (e) {
                guidedEntityTrails = null;
              }
            }
            setInterval(refreshGuidedEntityTrails, 100);
            refreshGuidedEntityTrails();

            function drawGuidanceLiveTrails() {
              if (!guidanceLiveTrails && !guidedEntityTrails) return;
              // 船只历史轨迹（灰线 + 船名）
              const vesselTracks = (guidanceLiveTrails && guidanceLiveTrails.vesselTracks) || {};
              for (const id of Object.keys(vesselTracks)) {
                const points = vesselTracks[id];
                if (!points || points.length < 2) continue;
                ctx.strokeStyle = 'rgba(150,170,190,0.55)';
                ctx.lineWidth = 1;
                ctx.beginPath();
                let started = false;
                for (const v of points) {
                  const p = guidanceWorldPoint(v);
                  if (!p) { started = false; continue; }
                  if (!started) { ctx.moveTo(p.x, p.y); started = true; } else { ctx.lineTo(p.x, p.y); }
                }
                ctx.stroke();
                const last = guidanceWorldPoint(points[points.length - 1]);
                if (last) {
                  ctx.fillStyle = '#9fb4c5';
                  ctx.font = '11px Segoe UI, Arial';
                  ctx.textAlign = 'start';
                  ctx.textBaseline = 'alphabetic';
                  ctx.fillText(id, last.x + 6, last.y - 6);
                }
              }
              // 导弹轨迹：锁定绿 / 失明黄（在飞的亮一些，已完成的淡出）
              const drawTrail = (trail, alpha) => {
                const pts = trail.points || [];
                for (let i = 1; i < pts.length; i++) {
                  const a = guidanceWorldPoint(pts[i - 1]);
                  const b = guidanceWorldPoint(pts[i]);
                  if (!a || !b) continue;
                  ctx.strokeStyle = pts[i][3]
                    ? 'rgba(95,211,95,' + alpha + ')'
                    : 'rgba(211,185,95,' + alpha + ')';
                  ctx.lineWidth = 1.5;
                  ctx.beginPath();
                  ctx.moveTo(a.x, a.y);
                  ctx.lineTo(b.x, b.y);
                  ctx.stroke();
                }
                return pts;
              };
              const finishedTrails = []
                .concat((guidanceLiveTrails && guidanceLiveTrails.finished) || [])
                .concat((guidedEntityTrails && guidedEntityTrails.finished) || []);
              for (const trail of finishedTrails) {
                const pts = drawTrail(trail, 0.45);
                // 事件标记（命中/超时自毁/锁定等）
                ctx.font = '10px Segoe UI, Arial';
                ctx.textAlign = 'start';
                ctx.textBaseline = 'alphabetic';
                for (const event of (trail.events || [])) {
                  const p = guidanceWorldPoint(event.pos);
                  if (!p) continue;
                  ctx.fillStyle = event.type === 'HIT' ? '#5fd35f'
                    : (event.type === 'TIMEOUT' || event.type === 'TERRAIN_CRASH') ? '#e05a5a' : '#6fa8dc';
                  ctx.beginPath();
                  ctx.arc(p.x, p.y, event.type === 'HIT' ? 6 : 4, 0, Math.PI * 2);
                  ctx.fill();
                  ctx.fillStyle = '#cfd8e3';
                  ctx.fillText(event.type + (event.detail ? ' ' + event.detail : ''), p.x + 8, p.y + 4);
                }
                if (pts.length > 0) {
                  const end = guidanceWorldPoint(pts[pts.length - 1]);
                  if (end) {
                    ctx.fillStyle = trail.hit ? '#5fd35f' : '#e05a5a';
                    ctx.font = '10px Segoe UI, Arial';
                    ctx.fillText(trail.id + (trail.hit ? ' HIT' : ' ' + (trail.missReason || 'MISS')), end.x + 8, end.y - 8);
                  }
                }
              }
              const activeTrails = []
                .concat((guidanceLiveTrails && guidanceLiveTrails.active) || [])
                .concat((guidedEntityTrails && guidedEntityTrails.active) || []);
              for (const trail of activeTrails) {
                const pts = drawTrail(trail, 0.95);
                // 轨迹头延伸：trails 轮询/记录为 10Hz，而导弹实体位姿经增量快照 ~15Hz 更新；
                // 把最后一段接到实体当前位置，使轨迹头跟上导弹亮框。
                let head = pts.length > 0 ? pts[pts.length - 1] : null;
                const body = lastSnapshot && (lastSnapshot.entities || [])
                  .find(e => e && e.id === trail.id + ':body');
                if (body && body.position) {
                  if (head) {
                    const a = guidanceWorldPoint(head);
                    const b = guidanceWorldPoint(body.position);
                    if (a && b) {
                      ctx.strokeStyle = pts[pts.length - 1][3]
                        ? 'rgba(95,211,95,0.95)' : 'rgba(211,185,95,0.95)';
                      ctx.lineWidth = 1.5;
                      ctx.beginPath();
                      ctx.moveTo(a.x, a.y);
                      ctx.lineTo(b.x, b.y);
                      ctx.stroke();
                    }
                  }
                  head = body.position;
                }
                if (head) {
                  const here = guidanceWorldPoint(head);
                  if (here) {
                    ctx.fillStyle = '#ffffff';
                    ctx.beginPath();
                    ctx.arc(here.x, here.y, 3, 0, Math.PI * 2);
                    ctx.fill();
                    ctx.font = '10px Segoe UI, Arial';
                    ctx.fillStyle = '#cfd8e3';
                    ctx.fillText(trail.id, here.x + 6, here.y - 6);
                  }
                }
              }
            }

            function boundsDepth(bounds) {
              const min = bounds.min;
              const max = bounds.max;
              const center = [
                (min[0] + max[0]) * 0.5,
                (min[1] + max[1]) * 0.5,
                (min[2] + max[2]) * 0.5
              ];
              const projected = project(center);
              return projected ? projected.depth : -Infinity;
            }
            """;

    private static final String VIEWER_HTML_SCRIPT_C = """
            // ---- 摄像头手动发射：沿相机视线发射 IR/雷达导弹，全程记录，结束后自动存为测试用例 ----
            const guidanceLaunchStatusEl = document.getElementById('guidance-launch-status');
            function cameraLookDirection() {
              const pitchCos = Math.cos(camera.pitch);
              return {
                dx: pitchCos * Math.sin(camera.yaw),
                dy: Math.sin(camera.pitch),
                dz: pitchCos * Math.cos(camera.yaw)
              };
            }
            async function guidanceLaunchFromCamera(kind) {
              guidanceLaunchStatusEl.textContent = 'launching ' + kind + '...';
              try {
                const look = cameraLookDirection();
                const params = new URLSearchParams({
                  seeker: kind,
                  x: camera.x.toFixed(2), y: camera.y.toFixed(2), z: camera.z.toFixed(2),
                  dx: look.dx.toFixed(4), dy: look.dy.toFixed(4), dz: look.dz.toFixed(4),
                  flightSeconds: '45',
                  // IR 导引头 FOV 与分辨率跟随当前相机 IR 窗口（含 zoom）：
                  // 窗口里看到的热斑即可锁定。
                  fovDegrees: sensorFovDegrees().toFixed(6),
                  n: seekerResolutionNN()
                });
                const data = await (await fetch('/api/guidance/live/launch-camera?' + params.toString(), { cache: 'no-store' })).json();
                guidanceLaunchStatusEl.textContent = data.ok
                  ? kind + ' away: ' + data.missileId + (data.preferredTarget ? ' -> ' + data.preferredTarget : '')
                  : 'launch failed: ' + (data.error || 'unknown');
              } catch (e) {
                guidanceLaunchStatusEl.textContent = 'launch failed: ' + e;
              }
            }
            document.getElementById('guidance-launch-ir').addEventListener('click', () => guidanceLaunchFromCamera('IR'));
            document.getElementById('guidance-launch-radar').addEventListener('click', () => guidanceLaunchFromCamera('RADAR'));
            document.getElementById('guidance-launch-datalink').addEventListener('click', () => guidanceLaunchFromCamera('DATALINK'));
            document.getElementById('guidance-launch-sarh').addEventListener('click', () => guidanceLaunchFromCamera('SARH'));
            document.getElementById('guidance-launch-passive').addEventListener('click', () => guidanceLaunchFromCamera('PASSIVE'));

            // ---- 相机绑定火控雷达：开启后持续向共享数据链上行锁定目标航迹 ----
            const fcBtn = document.getElementById('guidance-fc-btn');
            const fcStatusEl = document.getElementById('guidance-fc-status');
            let fcEnabled = false;
            function fcParams(action) {
              const look = cameraLookDirection();
              const params = new URLSearchParams({
                action: action,
                x: camera.x.toFixed(2), y: camera.y.toFixed(2), z: camera.z.toFixed(2),
                dx: look.dx.toFixed(4), dy: look.dy.toFixed(4), dz: look.dz.toFixed(4)
              });
              return params;
            }
            async function fcCall(action) {
              try {
                const data = await (await fetch('/api/guidance/live/fire-control?' + fcParams(action).toString(), { cache: 'no-store' })).json();
                if (data && data.ok) {
                  fcEnabled = data.enabled;
                  fcBtn.textContent = fcEnabled ? 'fc: on' : 'fc: off';
                  fcStatusEl.textContent = fcEnabled
                    ? (data.mode || 'SEARCH') + (data.targetId ? ' ' + data.targetId : '')
                    : '';
                }
              } catch (e) {
                fcStatusEl.textContent = 'fc error: ' + e;
              }
            }
            fcBtn.addEventListener('click', () => fcCall(fcEnabled ? 'off' : 'on'));
            // While on, re-post the camera pose every 0.5 s so the radar follows the view.
            setInterval(() => { if (fcEnabled) fcCall('on'); }, 500);

            // ---- 载舰运动控制：预设 + 手动三轴速度/姿态角输入 ----
            const carrierStatusEl = document.getElementById('carrier-status');
            function carrierNumber(id, fallback) {
              const value = parseFloat(document.getElementById(id).value);
              return Number.isFinite(value) ? value : fallback;
            }
            function carrierDescribe(data) {
              if (!data || !data.ok) return (data && data.error) || 'unavailable';
              if (!data.carrier) return 'no carrier';
              const m = data.carrier.motion;
              const p = data.carrier.position;
              return 'v=(' + m.vx.toFixed(1) + ',' + m.vy.toFixed(1) + ',' + m.vz.toFixed(1)
                + ') yaw=' + m.yaw.toFixed(0) + '° rate=' + m.yawRate.toFixed(1)
                + '°/s pos=(' + p.map(n => n.toFixed(0)).join(',') + ')';
            }
            async function carrierCall(url) {
              try {
                const data = await (await fetch(url, { cache: 'no-store' })).json();
                carrierStatusEl.textContent = carrierDescribe(data);
              } catch (e) {
                carrierStatusEl.textContent = 'carrier error: ' + e;
              }
            }
            document.getElementById('carrier-static').addEventListener('click', () => {
              document.getElementById('carrier-vx').value = 0;
              document.getElementById('carrier-vy').value = 0;
              document.getElementById('carrier-vz').value = 0;
              document.getElementById('carrier-yawrate').value = 0;
              carrierCall('/api/guidance/live/carrier?action=preset&preset=static');
            });
            document.getElementById('carrier-straight').addEventListener('click', () => carrierCall(
              '/api/guidance/live/carrier?action=preset&preset=straight'
              + '&speed=' + carrierNumber('carrier-speed', 12)
              + '&yaw=' + carrierNumber('carrier-yaw', 0)));
            document.getElementById('carrier-turning').addEventListener('click', () => carrierCall(
              '/api/guidance/live/carrier?action=preset&preset=turning'
              + '&speed=' + carrierNumber('carrier-speed', 12)
              + '&yaw=' + carrierNumber('carrier-yaw', 0)
              + '&yawRate=' + carrierNumber('carrier-yawrate', 8)));
            document.getElementById('carrier-apply').addEventListener('click', () => carrierCall(
              '/api/guidance/live/carrier?action=set'
              + '&vx=' + carrierNumber('carrier-vx', 0)
              + '&vy=' + carrierNumber('carrier-vy', 0)
              + '&vz=' + carrierNumber('carrier-vz', 0)
              + '&yaw=' + carrierNumber('carrier-yaw', 0)
              + '&pitch=' + carrierNumber('carrier-pitch', 0)
              + '&roll=' + carrierNumber('carrier-roll', 0)
              + '&yawRate=' + carrierNumber('carrier-yawrate', 0)));
            """;

    /**
     * Frontend layout framework: categorized control tabs plus movable/resizable/closable
     * floating windows. Rendering and data links are unchanged: the IR and radar pictures
     * are still painted by {@code drawIrFrame}/{@code drawRadarFrame} on the overlay canvas,
     * only their position follows the floating window bodies, and the ship list is a DOM
     * table fed by the /api/world snapshot (replacing the old six-face texture atlas).
     */
    private static final String VIEWER_HTML_SCRIPT_D = """
            // ---- 选项卡框架：调试控件按类别分页，顶栏只保留页签与窗口开关 ----
            let activeTab = null;
            function setActiveTab(name) {
              activeTab = activeTab === name ? null : name;
              document.querySelectorAll('.tab-btn').forEach(btn => {
                btn.classList.toggle('active', btn.dataset.tab === activeTab);
              });
              document.querySelectorAll('.tab-page').forEach(page => {
                page.classList.toggle('active', page.id === 'tab-' + activeTab);
              });
              document.getElementById('tab-panel').classList.toggle('open', !!activeTab);
              resize();
            }
            document.querySelectorAll('.tab-btn').forEach(btn => {
              btn.addEventListener('click', () => setActiveTab(btn.dataset.tab));
            });

            // ---- 浮动窗口框架：标题栏拖动、右下角缩放、关闭按钮，顶栏开关重新打开 ----
            const floatWins = {};
            let winZCounter = 50;

            function setupFloatWin(id) {
              const el = document.getElementById(id);
              if (!el) return null;
              const win = {
                el,
                body: el.querySelector('.float-body'),
                titleText: el.querySelector('.float-title-text'),
                open: true
              };
              floatWins[id] = win;
              el.querySelector('.float-title').addEventListener('pointerdown', event => {
                if (event.target.classList.contains('float-close')) return;
                startWinDrag(event, win);
              });
              el.querySelector('.float-resize').addEventListener('pointerdown', event => {
                startWinResize(event, win);
              });
              el.querySelector('.float-close').addEventListener('click', () => setWinOpen(id, false));
              el.addEventListener('pointerdown', () => bringWinToFront(win));
              return win;
            }

            function bringWinToFront(win) {
              win.el.style.zIndex = String(++winZCounter);
            }

            function startWinDrag(event, win) {
              event.preventDefault();
              bringWinToFront(win);
              const rect = win.el.getBoundingClientRect();
              const offX = event.clientX - rect.left;
              const offY = event.clientY - rect.top;
              const onMove = ev => {
                const stageTop = document.getElementById('stage').getBoundingClientRect().top;
                const nx = clamp(ev.clientX - offX, 60 - rect.width, window.innerWidth - 60);
                const ny = clamp(ev.clientY - offY, stageTop, window.innerHeight - 30);
                win.el.style.left = nx + 'px';
                win.el.style.top = ny + 'px';
              };
              const onUp = () => {
                window.removeEventListener('pointermove', onMove);
                window.removeEventListener('pointerup', onUp);
              };
              window.addEventListener('pointermove', onMove);
              window.addEventListener('pointerup', onUp);
            }

            function startWinResize(event, win) {
              event.preventDefault();
              event.stopPropagation();
              bringWinToFront(win);
              const startX = event.clientX;
              const startY = event.clientY;
              const startRect = win.el.getBoundingClientRect();
              const onMove = ev => {
                const w = clamp(startRect.width + ev.clientX - startX, 200, window.innerWidth);
                const h = clamp(startRect.height + ev.clientY - startY, 120, window.innerHeight);
                win.el.style.width = w + 'px';
                win.el.style.height = h + 'px';
              };
              const onUp = () => {
                window.removeEventListener('pointermove', onMove);
                window.removeEventListener('pointerup', onUp);
              };
              window.addEventListener('pointermove', onMove);
              window.addEventListener('pointerup', onUp);
            }

            function setWinOpen(id, open) {
              const win = floatWins[id];
              if (!win) return;
              win.open = open;
              win.el.style.display = open ? '' : 'none';
              document.querySelectorAll('.win-toggle[data-win="' + id + '"]')
                .forEach(btn => btn.classList.toggle('active', open));
            }

            function winCanvasRect(win) {
              const bodyRect = win.body.getBoundingClientRect();
              const canvasRect = canvas.getBoundingClientRect();
              return {
                x: bodyRect.left - canvasRect.left,
                y: bodyRect.top - canvasRect.top,
                w: bodyRect.width,
                h: bodyRect.height
              };
            }

            function setWinRect(id, x, y, w, h) {
              const el = document.getElementById(id);
              if (!el) return;
              el.style.left = x + 'px';
              el.style.top = y + 'px';
              el.style.width = w + 'px';
              el.style.height = h + 'px';
            }

            function placeWindowDefaults() {
              const top = document.getElementById('stage').getBoundingClientRect().top + 12;
              setWinRect('win-ir', 12, top, 300, 312);
              setWinRect('win-radar', Math.max(324, window.innerWidth - 384), top, 360, 452);
              setWinRect('win-ships', 12, top + 324, 520, 260);
            }

            document.querySelectorAll('.win-toggle').forEach(btn => {
              btn.addEventListener('click', () => {
                const win = floatWins[btn.dataset.win];
                if (win) setWinOpen(btn.dataset.win, !win.open);
              });
            });
            setupFloatWin('win-ir');
            setupFloatWin('win-radar');
            setupFloatWin('win-ships');
            placeWindowDefaults();

            // ---- 传感器窗口内容：只改绘制位置与背景，画面仍由既有函数绘制 ----
            function drawSensorWindows(entities) {
              drawIrSensorWindow();
              drawRadarSensorWindow(entities);
              updateShipTable();
              drawSelectedEntityHighlight();
            }

            function drawIrSensorWindow() {
              const win = floatWins['win-ir'];
              if (!win || !win.open) return;
              const rect = winCanvasRect(win);
              if (rect.w < 60 || rect.h < 60) return;
              const below = observerBelowLocalTerrainTop && Number.isFinite(lastObserverTerrainTopY);
              if (win.titleText) {
                win.titleText.textContent = 'IR seeker n=' + seekerResolutionNN()
                  + (below ? ' BELOW terrain top=' + lastObserverTerrainTopY.toFixed(1) : '');
                win.titleText.style.color = below ? '#ff916b' : '';
              }
              ctx.save();
              ctx.beginPath();
              ctx.rect(rect.x, rect.y, rect.w, rect.h);
              ctx.clip();
              ctx.fillStyle = 'rgba(8,12,18,0.88)';
              ctx.fillRect(rect.x, rect.y, rect.w, rect.h);
              const imageHeight = Math.max(48, rect.h - 116);
              drawIrFrame(rect.x, rect.y, rect.w, imageHeight);
              ctx.restore();
            }

            function drawRadarSensorWindow(entities) {
              const win = floatWins['win-radar'];
              if (!win || !win.open) return;
              const rect = winCanvasRect(win);
              if (rect.w < 120 || rect.h < 120) return;
              ctx.save();
              ctx.beginPath();
              ctx.rect(rect.x, rect.y, rect.w, rect.h);
              ctx.clip();
              ctx.fillStyle = 'rgba(8,12,18,0.88)';
              ctx.fillRect(rect.x, rect.y, rect.w, rect.h);
              const plotHeight = Math.max(80, rect.h - 158);
              drawRadarFrame(rect.x, rect.y, rect.w, plotHeight, entities);
              ctx.restore();
            }

            // ---- 船只/实体表：替代旧的六面纹理面板，数据来自 /api/world 快照 ----
            const shipRowById = new Map();
            let shipTableLastUpdate = 0;
            let selectedShipId = null;

            function updateShipTable() {
              const win = floatWins['win-ships'];
              if (!win || !win.open || !lastSnapshot) return;
              const now = performance.now();
              if (now - shipTableLastUpdate < 500) return;
              shipTableLastUpdate = now;
              const entities = (lastSnapshot.entities || []).filter(e => e && e.id);
              if (win.titleText) {
                win.titleText.textContent = 'ships / entities (' + entities.length + ')';
              }
              const tbody = document.getElementById('ship-table-body');
              const seen = new Set();
              for (const entity of entities) {
                seen.add(entity.id);
                let row = shipRowById.get(entity.id);
                if (!row) {
                  row = createShipRow(entity.id);
                  shipRowById.set(entity.id, row);
                }
                fillShipRow(row, entity);
                tbody.appendChild(row.tr);
              }
              for (const [id, row] of shipRowById) {
                if (!seen.has(id)) {
                  row.tr.remove();
                  shipRowById.delete(id);
                }
              }
              if (selectedShipId && !seen.has(selectedShipId)) {
                selectedShipId = null;
              }
            }

            function createShipRow(id) {
              const tr = document.createElement('tr');
              tr.className = 'ship-row';
              const cells = [];
              for (let i = 0; i < 7; i++) {
                const td = document.createElement('td');
                tr.appendChild(td);
                cells.push(td);
              }
              tr.title = id + '：单击选中并在场景中标记，双击把相机移到目标附近';
              tr.addEventListener('click', () => {
                selectedShipId = selectedShipId === id ? null : id;
                refreshShipRowSelection();
              });
              tr.addEventListener('dblclick', () => flyCameraToEntity(id));
              return { tr, cells, id };
            }

            function refreshShipRowSelection() {
              for (const [id, row] of shipRowById) {
                row.tr.classList.toggle('selected', id === selectedShipId);
              }
            }

            function fillShipRow(row, entity) {
              if (!entity.bounds || !entity.bounds.min || !entity.bounds.max) return;
              const min = entity.bounds.min;
              const max = entity.bounds.max;
              const center = entityWorldCenter(entity);
              const velocity = entity.velocity || [0, 0, 0];
              const speed = Math.sqrt(
                velocity[0] * velocity[0] + velocity[1] * velocity[1] + velocity[2] * velocity[2]);
              const faceCount = (entity.rawFaces || entity.worldRawFaces || []).length;
              row.cells[0].textContent = entity.id;
              row.cells[1].textContent = entity.type || '';
              row.cells[2].textContent = center.map(v => v.toFixed(0)).join(',');
              row.cells[3].textContent = [max[0] - min[0], max[1] - min[1], max[2] - min[2]]
                .map(v => v.toFixed(0)).join('×');
              row.cells[4].textContent = speed.toFixed(1);
              row.cells[5].textContent = String(faceCount);
              row.cells[6].textContent = (entity.totalThermalSignal || 0).toExponential(1)
                + ' / ' + (entity.peakThermalSignal || 0).toExponential(1);
            }

            function flyCameraToEntity(id) {
              if (!lastSnapshot) return;
              const entity = (lastSnapshot.entities || []).find(e => e && e.id === id);
              if (!entity || !entity.bounds) return;
              selectedShipId = id;
              refreshShipRowSelection();
              const center = entityWorldCenter(entity);
              const min = entity.bounds.min;
              const max = entity.bounds.max;
              const radius = Math.max(max[0] - min[0], max[1] - min[1], max[2] - min[2]) * 0.5;
              const dist = clamp(radius * 2.6, 24, 900);
              const forward = cameraForward();
              camera.x = center[0] - forward[0] * dist;
              camera.y = center[1] - forward[1] * dist + radius * 0.4;
              camera.z = center[2] - forward[2] * dist;
            }

            function drawSelectedEntityHighlight() {
              if (!selectedShipId || !lastSnapshot) return;
              const entity = (lastSnapshot.entities || []).find(e => e && e.id === selectedShipId);
              if (!entity || !entity.bounds) return;
              drawCollisionBox(entity, 'rgba(255,224,122,0.95)');
              const tag = project(entityWorldCenter(entity));
              if (tag) {
                ctx.fillStyle = '#ffe27a';
                ctx.font = '12px Segoe UI, Arial';
                ctx.fillText(selectedShipId, tag.x + 6, tag.y - 6);
              }
            }
            """;

    private static final String VIEWER_HTML_TAIL = """
            </script>
            <script src="/viewer/terrain-streaming.js"></script>
            </body>
            </html>
            """;
}
