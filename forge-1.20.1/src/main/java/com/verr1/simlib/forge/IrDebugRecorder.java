package com.verr1.simlib.forge;


import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.debug.IrDebugTraceRecorder;
import com.verr1.simlib.core.world.LodPlayerMarker;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodWorldEngine;
import com.verr1.simlib.core.world.LodWorldServer;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.world.RenderedLodWorldSnapshot;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Quaterniond;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class IrDebugRecorder {
    private static final long SAMPLE_INTERVAL_NANOS = 100_000_000L;
    private static final int SNAPSHOT_FACE_RESOLUTION = 64;
    private static final DateTimeFormatter FILE_TIME_FORMAT = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss-SSS")
            .withZone(ZoneOffset.UTC);

    private final String worldId;
    private final List<String> samples = new ArrayList<>();

    private boolean recording;
    private long startedEpochMillis;
    private long startedNanos;
    private long lastSampleNanos;
    private long sampleIndex;
    private long lastTerrainVersion = Long.MIN_VALUE;

    IrDebugRecorder(String worldId) {
        this.worldId = worldId;
    }

    boolean isRecording() {
        return recording;
    }

    String statusLine() {
        if (!recording) {
            return "simlib ir-record: stopped";
        }
        long elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000L;
        return "simlib ir-record: recording samples=" + samples.size()
                + " elapsedMs=" + elapsedMillis
                + " intervalMs=100 world=" + worldId;
    }

    String start(MinecraftServer server) {
        if (recording) {
            return statusLine();
        }
        SimlibCore.start();
        VsShipSurfaceTracker.beginDebugCapture();
        VsShipSurfaceTracker.drainDebugEventsJson();
        SimlibCore.lodDebugWeb().drainRecentIrFrameEventsJson();
        SimlibCore.lodDebugWeb().drainRecentViewerFrameEventsJson();
        SimlibCore.lodDebugWeb().drainRecentWebEventsJson();
        IrDebugTraceRecorder.drainEventsJson();
        samples.clear();
        recording = true;
        startedEpochMillis = System.currentTimeMillis();
        startedNanos = System.nanoTime();
        lastSampleNanos = 0L;
        sampleIndex = 0L;
        lastTerrainVersion = Long.MIN_VALUE;
        recordSample(server, "start", true);
        return "simlib ir-record: started world=" + worldId + " intervalMs=100";
    }

    StopResult stop(MinecraftServer server) throws IOException {
        if (!recording) {
            return new StopResult(false, null, "simlib ir-record: not recording");
        }
        try {
            recordSample(server, "stop", true);
            recording = false;
            long stoppedEpochMillis = System.currentTimeMillis();
            Path output = writeRecording(stoppedEpochMillis);
            return new StopResult(true, output, "simlib ir-record: saved " + samples.size() + " samples to " + output.toAbsolutePath());
        } finally {
            VsShipSurfaceTracker.endDebugCapture();
        }
    }

    void tick(MinecraftServer server) {
        if (!recording) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastSampleNanos >= SAMPLE_INTERVAL_NANOS) {
            recordSample(server, "tick", false);
        }
    }

    private void recordSample(MinecraftServer server, String reason, boolean forceTerrain) {
        long nowNanos = System.nanoTime();
        long terrainVersion = SimlibCore.lodServer().terrainVersion(worldId);
        boolean includeTerrain = forceTerrain || terrainVersion != lastTerrainVersion;
        RenderedLodWorldSnapshot snapshot = SimlibCore.lodServer().renderSnapshot(
                worldId,
                SNAPSHOT_FACE_RESOLUTION,
                includeTerrain
        );
        if (includeTerrain) {
            lastTerrainVersion = terrainVersion;
        }

        StringBuilder builder = new StringBuilder(64 * 1024);
        builder.append('{');
        builder.append("\"sampleIndex\":").append(sampleIndex++).append(',');
        builder.append("\"reason\":\"").append(json(reason)).append("\",");
        builder.append("\"epochMillis\":").append(System.currentTimeMillis()).append(',');
        builder.append("\"elapsedNanos\":").append(nowNanos - startedNanos).append(',');
        builder.append("\"serverTick\":").append(server.getTickCount()).append(',');
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"terrainIncluded\":").append(includeTerrain).append(',');
        builder.append("\"levels\":");
        appendLevels(builder, server);
        builder.append(",\"lodStats\":");
        appendLodStats(builder, SimlibCore.lodServer().stats());
        builder.append(",\"vsTracker\":").append(VsShipSurfaceTracker.debugSnapshotJson());
        builder.append(",\"vsEvents\":").append(VsShipSurfaceTracker.drainDebugEventsJson());
        builder.append(",\"irEvents\":").append(SimlibCore.lodDebugWeb().drainRecentIrFrameEventsJson());
        builder.append(",\"viewerEvents\":").append(SimlibCore.lodDebugWeb().drainRecentViewerFrameEventsJson());
        builder.append(",\"webEvents\":").append(SimlibCore.lodDebugWeb().drainRecentWebEventsJson());
        builder.append(",\"webMirror\":");
        appendWebMirror(builder);
        builder.append(",\"coreIrEvents\":").append(IrDebugTraceRecorder.drainEventsJson());
        builder.append(",\"lodWorld\":");
        appendWorldSnapshot(builder, snapshot);
        builder.append('}');
        samples.add(builder.toString());
        lastSampleNanos = nowNanos;
    }

    private void appendWebMirror(StringBuilder builder) {
        builder.append('{');
        builder.append("\"stats\":").append(SimlibCore.lodDebugWeb().recordingStatsJson()).append(',');
        builder.append("\"world8\":").append(SimlibCore.lodDebugWeb().recordingWorldJson(worldId, 8, 4096)).append(',');
        builder.append("\"world16\":").append(SimlibCore.lodDebugWeb().recordingWorldJson(worldId, 16, 4096)).append(',');
        builder.append("\"world32\":").append(SimlibCore.lodDebugWeb().recordingWorldJson(worldId, 32, 4096));
        builder.append('}');
    }

    private Path writeRecording(long stoppedEpochMillis) throws IOException {
        Path directory = Path.of("simlib-ir-recordings");
        Files.createDirectories(directory);
        Path output = directory.resolve("simlib-ir-recording-" + FILE_TIME_FORMAT.format(Instant.ofEpochMilli(startedEpochMillis)) + ".json");
        StringBuilder builder = new StringBuilder(samples.size() * 4096);
        builder.append('{');
        builder.append("\"schema\":\"simlib-ir-recording-v1\",");
        builder.append("\"replayContract\":\"events rebuild inputs; samples provide authoritative state checkpoints for LOD/VS/IR comparison\",");
        builder.append("\"worldId\":\"").append(json(worldId)).append("\",");
        builder.append("\"sampleIntervalNanos\":").append(SAMPLE_INTERVAL_NANOS).append(',');
        builder.append("\"snapshotFaceResolution\":").append(SNAPSHOT_FACE_RESOLUTION).append(',');
        builder.append("\"startedEpochMillis\":").append(startedEpochMillis).append(',');
        builder.append("\"stoppedEpochMillis\":").append(stoppedEpochMillis).append(',');
        builder.append("\"sampleCount\":").append(samples.size()).append(',');
        builder.append("\"samples\":[");
        for (int i = 0; i < samples.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(samples.get(i));
        }
        builder.append("]}");
        Files.writeString(output, builder.toString(), StandardCharsets.UTF_8);
        return output;
    }

    private static void appendLevels(StringBuilder builder, MinecraftServer server) {
        builder.append('[');
        int index = 0;
        for (ServerLevel level : server.getAllLevels()) {
            if (index++ > 0) {
                builder.append(',');
            }
            builder.append('{');
            builder.append("\"dimension\":\"").append(json(level.dimension().location().toString())).append("\",");
            builder.append("\"gameTime\":").append(level.getGameTime()).append(',');
            builder.append("\"dayTime\":").append(level.getDayTime()).append(',');
            builder.append("\"players\":").append(level.players().size());
            builder.append('}');
        }
        builder.append(']');
    }

    private static void appendLodStats(StringBuilder builder, LodWorldServer.Stats stats) {
        LodWorldEngine.Stats engine = stats.engineStats();
        builder.append('{');
        builder.append("\"running\":").append(stats.running()).append(',');
        builder.append("\"workerAlive\":").append(stats.workerAlive()).append(',');
        builder.append("\"queuedUpdates\":").append(stats.queuedUpdates()).append(',');
        builder.append("\"priorityQueuedUpdates\":").append(stats.priorityQueuedUpdates()).append(',');
        builder.append("\"acceptedUpdates\":").append(stats.acceptedUpdates()).append(',');
        builder.append("\"processedUpdates\":").append(stats.processedUpdates()).append(',');
        builder.append("\"droppedUpdates\":").append(stats.droppedUpdates()).append(',');
        builder.append("\"failedUpdates\":").append(stats.failedUpdates()).append(',');
        builder.append("\"ticks\":").append(stats.ticks()).append(',');
        builder.append("\"engine\":{");
        builder.append("\"worlds\":").append(engine.worlds()).append(',');
        builder.append("\"lodBlocks\":").append(engine.lodBlocks()).append(',');
        builder.append("\"glowingBoxes\":").append(engine.glowingBoxes()).append(',');
        builder.append("\"physicalEntities\":").append(engine.physicalEntities()).append(',');
        builder.append("\"zeroThermalSignalPhysicalEntities\":").append(engine.zeroThermalSignalPhysicalEntities()).append(',');
        builder.append("\"physicalEntityThermalSignal\":").append(jsonNumber(engine.physicalEntityThermalSignal())).append(',');
        builder.append("\"volumetricThermalSources\":").append(engine.volumetricThermalSources()).append(',');
        builder.append("\"playerMarkers\":").append(engine.playerMarkers()).append(',');
        builder.append("\"terrainChunks\":").append(engine.terrainChunks()).append(',');
        builder.append("\"terrainCells\":").append(engine.terrainCells()).append(',');
        builder.append("\"version\":").append(engine.version());
        builder.append("}}");
    }

    private static void appendWorldSnapshot(StringBuilder builder, RenderedLodWorldSnapshot snapshot) {
        builder.append('{');
        builder.append("\"worldId\":\"").append(json(snapshot.worldId())).append("\",");
        builder.append("\"version\":").append(snapshot.version()).append(',');
        builder.append("\"terrainVersion\":").append(SimlibCore.lodServer().terrainVersion(snapshot.worldId())).append(',');
        builder.append("\"lodBlockCount\":").append(snapshot.lodBlockCount()).append(',');
        builder.append("\"terrainCellCount\":").append(snapshot.terrainCellCount()).append(',');
        builder.append("\"glowingBoxCount\":").append(snapshot.glowingBoxCount()).append(',');
        builder.append("\"physicalEntityCount\":").append(snapshot.physicalEntityCount()).append(',');
        builder.append("\"volumetricThermalSourceCount\":").append(snapshot.volumetricThermalSourceCount()).append(',');
        builder.append("\"playerCount\":").append(snapshot.playerCount()).append(',');
        builder.append("\"terrainCells\":[");
        for (int i = 0; i < snapshot.terrainCells().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendTerrainCell(builder, snapshot.terrainCells().get(i));
        }
        builder.append("],\"entities\":[");
        for (int i = 0; i < snapshot.entities().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendEntity(builder, snapshot.entities().get(i));
        }
        builder.append("],\"players\":[");
        for (int i = 0; i < snapshot.players().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendPlayer(builder, snapshot.players().get(i));
        }
        builder.append("]}");
    }

    private static void appendEntity(StringBuilder builder, PhysicalCubeEntity entity) {
        builder.append('{');
        builder.append("\"id\":\"").append(json(entity.entityId())).append("\",");
        builder.append("\"type\":\"").append(entity.type().name()).append("\",");
        builder.append("\"totalThermalSignal\":").append(jsonNumber(entity.totalThermalSignal())).append(',');
        builder.append("\"peakThermalSignal\":").append(jsonNumber(entity.peakThermalSignal())).append(',');
        builder.append("\"boundingRadius\":").append(jsonNumber(entity.boundingRadius())).append(',');
        builder.append("\"bounds\":");
        appendBounds(builder, entity.bounds());
        builder.append(",\"transform\":");
        appendTransform(builder, entity.transform());
        builder.append(",\"rawFaces\":[");
        for (int i = 0; i < entity.rawFaces().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendRawFace(builder, entity.rawFaces().get(i));
        }
        builder.append("],\"worldRawFaces\":[");
        for (int i = 0; i < entity.rawFaces().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendWorldRawFace(builder, entity, entity.rawFaces().get(i));
        }
        builder.append("],\"textureLods\":[");
        for (int i = 0; i < entity.textureLods().size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            appendSixFaceTexture(builder, entity.textureLods().get(i));
        }
        builder.append("]}");
    }

    private static void appendSixFaceTexture(StringBuilder builder, SixFaceSignalTexture texture) {
        builder.append('{');
        builder.append("\"resolution\":").append(texture.resolution()).append(',');
        builder.append("\"totalThermalSignal\":").append(jsonNumber(texture.totalThermalSignal())).append(',');
        builder.append("\"peakThermalSignal\":").append(jsonNumber(texture.peakThermalSignal())).append(',');
        builder.append("\"faces\":{");
        SensorFace[] faces = SensorFace.values();
        for (int i = 0; i < faces.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            SensorFace face = faces[i];
            builder.append('"').append(face.name()).append("\":");
            appendFaceTexture(builder, texture.face(face));
        }
        builder.append("}}");
    }

    private static void appendFaceTexture(StringBuilder builder, FaceSignalTexture texture) {
        builder.append('{');
        builder.append("\"resolution\":").append(texture.resolution()).append(',');
        builder.append("\"width\":").append(texture.width()).append(',');
        builder.append("\"height\":").append(texture.height()).append(',');
        builder.append("\"totalThermalSignal\":").append(jsonNumber(texture.totalThermalSignal())).append(',');
        builder.append("\"peakThermalSignal\":").append(jsonNumber(texture.peakThermalSignal()));
        appendTexelArray(builder, "thermalSignal", texture, TexelField.THERMAL_SIGNAL);
        appendTexelArray(builder, "visibleThermalSignal", texture, TexelField.VISIBLE_THERMAL_SIGNAL);
        appendTexelArray(builder, "weightedDepth", texture, TexelField.WEIGHTED_DEPTH);
        appendTexelArray(builder, "minDepth", texture, TexelField.MIN_DEPTH);
        appendTexelArray(builder, "maxDepth", texture, TexelField.MAX_DEPTH);
        appendTexelArray(builder, "coverage", texture, TexelField.COVERAGE);
        builder.append('}');
    }

    private static void appendTexelArray(StringBuilder builder, String name, FaceSignalTexture texture, TexelField field) {
        builder.append(",\"").append(name).append("\":[");
        for (int v = 0; v < texture.height(); v++) {
            for (int u = 0; u < texture.width(); u++) {
                if (v > 0 || u > 0) {
                    builder.append(',');
                }
                builder.append(jsonNumber(field.value(texture, u, v)));
            }
        }
        builder.append(']');
    }

    private static void appendTerrainCell(StringBuilder builder, LodTerrainCell cell) {
        builder.append('{');
        builder.append("\"chunk\":[").append(cell.chunkX()).append(',').append(cell.chunkZ()).append("],");
        builder.append("\"localCell\":[").append(cell.localCellX()).append(',').append(cell.cellY()).append(',').append(cell.localCellZ()).append("],");
        builder.append("\"type\":\"").append(cell.type().name()).append("\",");
        builder.append("\"solidRatio\":").append(jsonNumber(cell.solidRatio())).append(',');
        builder.append("\"opaqueRatio\":").append(jsonNumber(cell.opaqueRatio())).append(',');
        builder.append("\"surfaceCoverage\":").append(jsonNumber(cell.surfaceCoverage())).append(',');
        builder.append("\"surfaceYMin\":").append(cell.surfaceYMin()).append(',');
        builder.append("\"surfaceYMax\":").append(cell.surfaceYMax()).append(',');
        builder.append("\"skyVisibleRatio\":").append(jsonNumber(cell.skyVisibleRatio())).append(',');
        builder.append("\"subcellMask\":").append(cell.subcellMask()).append(',');
        builder.append("\"bounds\":{");
        builder.append("\"min\":[").append(jsonNumber(cell.minX())).append(',').append(jsonNumber(cell.minY())).append(',').append(jsonNumber(cell.minZ())).append("],");
        builder.append("\"max\":[").append(jsonNumber(cell.maxX())).append(',').append(jsonNumber(cell.maxY())).append(',').append(jsonNumber(cell.maxZ())).append(']');
        builder.append("}}");
    }

    private static void appendPlayer(StringBuilder builder, LodPlayerMarker player) {
        builder.append('{');
        builder.append("\"id\":\"").append(json(player.playerId())).append("\",");
        builder.append("\"name\":\"").append(json(player.name())).append("\",");
        builder.append("\"position\":");
        appendVec(builder, player.position());
        builder.append(",\"headY\":").append(jsonNumber(player.headY())).append(',');
        builder.append("\"bounds\":");
        appendBounds(builder, player.bounds());
        builder.append('}');
    }

    private static void appendTransform(StringBuilder builder, BodyTransformSnapshot transform) {
        builder.append('{');
        builder.append("\"position\":");
        appendVec(builder, transform.position());
        builder.append(",\"rotationMatrix\":");
        appendMatrix(builder, transform.rotationMatrix());
        builder.append(",\"rotation\":");
        appendQuaternion(builder, transform.rotation());
        builder.append(",\"linearVelocity\":");
        appendVec(builder, transform.linearVelocity());
        builder.append(",\"angularVelocity\":");
        appendVec(builder, transform.angularVelocity());
        builder.append('}');
    }

    private static void appendBounds(StringBuilder builder, BodyBounds bounds) {
        builder.append('{');
        builder.append("\"min\":");
        appendVec(builder, bounds.min());
        builder.append(",\"max\":");
        appendVec(builder, bounds.max());
        builder.append('}');
    }

    private static void appendRawFace(StringBuilder builder, ExposedGridFace face) {
        builder.append('{');
        builder.append("\"x\":").append(face.blockX()).append(',');
        builder.append("\"y\":").append(face.blockY()).append(',');
        builder.append("\"z\":").append(face.blockZ()).append(',');
        builder.append("\"face\":\"").append(face.face().name()).append("\",");
        builder.append("\"temperatureKelvin\":").append(jsonNumber(face.temperatureKelvin())).append(',');
        builder.append("\"depth\":").append(jsonNumber(face.depth())).append(',');
        builder.append("\"exposed\":").append(face.exposed());
        builder.append('}');
    }

    private static void appendWorldRawFace(StringBuilder builder, PhysicalCubeEntity entity, ExposedGridFace face) {
        builder.append('{');
        builder.append("\"face\":\"").append(face.face().name()).append("\",");
        builder.append("\"temperatureKelvin\":").append(jsonNumber(face.temperatureKelvin())).append(',');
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
        double depth = Math.max(0.0, Math.min(1.0, face.depth()));
        double sx = Math.max(1.0, bounds.sizeX());
        double sy = Math.max(1.0, bounds.sizeY());
        double sz = Math.max(1.0, bounds.sizeZ());
        double nx;
        double ny;
        double nz;
        double scale;
        double[][] corners;
        switch (face.face()) {
            case EAST -> {
                nx = 1.0; ny = 0.0; nz = 0.0; scale = sx;
                corners = new double[][]{
                        {x + 1.0, y, z},
                        {x + 1.0, y + 1.0, z},
                        {x + 1.0, y + 1.0, z + 1.0},
                        {x + 1.0, y, z + 1.0}
                };
            }
            case WEST -> {
                nx = -1.0; ny = 0.0; nz = 0.0; scale = sx;
                corners = new double[][]{
                        {x, y, z},
                        {x, y, z + 1.0},
                        {x, y + 1.0, z + 1.0},
                        {x, y + 1.0, z}
                };
            }
            case UP -> {
                nx = 0.0; ny = 1.0; nz = 0.0; scale = sy;
                corners = new double[][]{
                        {x, y + 1.0, z},
                        {x + 1.0, y + 1.0, z},
                        {x + 1.0, y + 1.0, z + 1.0},
                        {x, y + 1.0, z + 1.0}
                };
            }
            case DOWN -> {
                nx = 0.0; ny = -1.0; nz = 0.0; scale = sy;
                corners = new double[][]{
                        {x, y, z},
                        {x, y, z + 1.0},
                        {x + 1.0, y, z + 1.0},
                        {x + 1.0, y, z}
                };
            }
            case SOUTH -> {
                nx = 0.0; ny = 0.0; nz = 1.0; scale = sz;
                corners = new double[][]{
                        {x, y, z + 1.0},
                        {x + 1.0, y, z + 1.0},
                        {x + 1.0, y + 1.0, z + 1.0},
                        {x, y + 1.0, z + 1.0}
                };
            }
            case NORTH -> {
                nx = 0.0; ny = 0.0; nz = -1.0; scale = sz;
                corners = new double[][]{
                        {x, y, z},
                        {x, y + 1.0, z},
                        {x + 1.0, y + 1.0, z},
                        {x + 1.0, y, z}
                };
            }
            default -> throw new IllegalStateException("Unexpected face: " + face.face());
        }
        double ox = -nx * depth * scale;
        double oy = -ny * depth * scale;
        double oz = -nz * depth * scale;
        for (double[] corner : corners) {
            corner[0] += ox;
            corner[1] += oy;
            corner[2] += oz;
        }
        return corners;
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

    private static void appendVec(StringBuilder builder, Vec3d vector) {
        builder.append('[')
                .append(jsonNumber(vector.x())).append(',')
                .append(jsonNumber(vector.y())).append(',')
                .append(jsonNumber(vector.z())).append(']');
    }

    private static void appendMatrix(StringBuilder builder, Matrix3d matrix) {
        builder.append('[')
                .append(jsonNumber(matrix.m00())).append(',').append(jsonNumber(matrix.m01())).append(',').append(jsonNumber(matrix.m02())).append(',')
                .append(jsonNumber(matrix.m10())).append(',').append(jsonNumber(matrix.m11())).append(',').append(jsonNumber(matrix.m12())).append(',')
                .append(jsonNumber(matrix.m20())).append(',').append(jsonNumber(matrix.m21())).append(',').append(jsonNumber(matrix.m22())).append(']');
    }

    private static void appendQuaternion(StringBuilder builder, Quaterniond quaternion) {
        builder.append('[')
                .append(jsonNumber(quaternion.x())).append(',')
                .append(jsonNumber(quaternion.y())).append(',')
                .append(jsonNumber(quaternion.z())).append(',')
                .append(jsonNumber(quaternion.w())).append(']');
    }

    private static String json(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String jsonNumber(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "0.0";
    }

    record StopResult(boolean saved, Path path, String message) {
    }

    private enum TexelField {
        THERMAL_SIGNAL {
            @Override
            float value(FaceSignalTexture texture, int u, int v) {
                return texture.thermalSignalAt(u, v);
            }
        },
        VISIBLE_THERMAL_SIGNAL {
            @Override
            float value(FaceSignalTexture texture, int u, int v) {
                return texture.visibleThermalSignalAt(u, v);
            }
        },
        WEIGHTED_DEPTH {
            @Override
            float value(FaceSignalTexture texture, int u, int v) {
                return texture.weightedDepthAt(u, v);
            }
        },
        MIN_DEPTH {
            @Override
            float value(FaceSignalTexture texture, int u, int v) {
                return texture.minDepthAt(u, v);
            }
        },
        MAX_DEPTH {
            @Override
            float value(FaceSignalTexture texture, int u, int v) {
                return texture.maxDepthAt(u, v);
            }
        },
        COVERAGE {
            @Override
            float value(FaceSignalTexture texture, int u, int v) {
                return texture.coverageAt(u, v);
            }
        };

        abstract float value(FaceSignalTexture texture, int u, int v);
    }
}
