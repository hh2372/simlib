package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.radar.RadarEcho;
import com.verr1.simlib.core.radar.RadarQuery;
import com.verr1.simlib.core.radar.RadarQueryResult;
import com.verr1.simlib.core.radar.RadarSensorProfile;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.radar.RadarWaveform;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.sensor.SensorFrameTiming;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import com.verr1.simlib.core.world.FlatHeightField;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Reproducible player-load simulation for radar/IR accuracy and pressure testing.
 * It writes raw CSV plus a machine-readable summary; it is intentionally not part of normal tests.
 */
public final class GameplaySensorSimulationBenchmark {
    private static final BodyBounds SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-40.0, -12.0, -110.0),
            new Vec3d(40.0, 12.0, 110.0)
    );
    private static final BodyBounds SWEEP_SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-20.0, -8.0, -10.0),
            new Vec3d(20.0, 8.0, 10.0)
    );
    private static final BodyBounds BLOCKER_BOUNDS = new BodyBounds(
            new Vec3d(-60.0, -35.0, -18.0),
            new Vec3d(60.0, 35.0, 18.0)
    );
    private static final Vec3d UP = new Vec3d(0.0, 1.0, 0.0);
    private static final double[] OCCLUSIONS = {0.0, 0.25, 0.50, 0.75, 1.0};

    private GameplaySensorSimulationBenchmark() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Config config = Config.parse(args);
        Files.createDirectories(config.outputDirectory());

        System.out.println("Simlib gameplay radar/IR simulation");
        System.out.println(config);
        System.out.println("parallel=" + LodParallelism.summary());

        warmJit(config.seed());
        ScenarioOneSummary scenarioOne = runDistanceOcclusionSweep(config);
        StressSummary stress = runStress(config);
        writeSummary(config, scenarioOne, stress);

        System.out.println("SIMULATION_COMPLETE output=" + config.outputDirectory().toAbsolutePath());
        LodParallelism.shutdown();
    }

    private static ScenarioOneSummary runDistanceOcclusionSweep(Config config) throws IOException {
        System.out.println("SCENARIO1_START");
        StringBuilder csv = new StringBuilder();
        csv.append("distance_m,requested_occlusion,radar_visible_fraction,radar_power_ideal,radar_power_actual,")
                .append("radar_retention,ir_radiance_ideal,ir_radiance_actual,ir_retention,ideal_ms,actual_ms,")
                .append("ideal_rays,actual_rays\n");

        List<Double> radarErrors = new ArrayList<>();
        List<Double> irErrors = new ArrayList<>();
        List<Double> idealTimes = new ArrayList<>();
        List<Double> actualTimes = new ArrayList<>();
        double radarRetentionTotal = 0.0;
        double irRetentionTotal = 0.0;
        int cases = 0;

        for (int distance = 100; distance <= 2500; distance += 100) {
            for (int occlusionIndex = 0; occlusionIndex < OCCLUSIONS.length; occlusionIndex++) {
                double requestedOcclusion = OCCLUSIONS[occlusionIndex];
                String suffix = distance + "-" + occlusionIndex;
                LodWorld ideal = new LodWorld("distance-ideal-" + suffix, 4.0, () -> {});
                LodWorld actual = new LodWorld("distance-actual-" + suffix, 4.0, () -> {});
                ideal.setSensorNoiseSeed(config.seed());
                actual.setSensorNoiseSeed(config.seed());
                PhysicalCubeEntity ship = sweepShipEntity(
                        "ship", new Vec3d(0.0, 64.0, distance), 0.0, Vec3d.ZERO
                );
                ideal.putPhysicalEntity(ship);
                actual.putPhysicalEntity(ship);
                RadarSignature signature = RadarSignature.uniform(80.0);
                ideal.putRadarSignature("ship", signature);
                actual.putRadarSignature("ship", signature);
                actual.loadTerrainChunks(distanceTerrain(
                        actual.worldId(), distance, requestedOcclusion,
                        config.seed() + distance * 31L + occlusionIndex
                ));

                Vec3d origin = new Vec3d(0.0, 64.0, 0.0);
                primeGeometry(ideal, origin, ship.transform().position());
                primeGeometry(actual, origin, ship.transform().position());

                RadarQuery idealRadar = radarQuery("distance-radar-" + suffix, origin, new Vec3d(0.0, 0.0, 1.0), 3000.0, 1);
                RadarQuery actualRadar = radarQuery("distance-radar-" + suffix, origin, new Vec3d(0.0, 0.0, 1.0), 3000.0, 1);
                IrSeekerFrameQuery idealIr = irQuery("distance-ir-" + suffix, origin, new Vec3d(0.0, 0.0, 1.0), 3000.0, 1);
                IrSeekerFrameQuery actualIr = irQuery("distance-ir-" + suffix, origin, new Vec3d(0.0, 0.0, 1.0), 3000.0, 1);

                long idealStarted = System.nanoTime();
                RadarQueryResult idealRadarResult = ideal.queryRadar(idealRadar);
                IrSeekerFrameResult idealIrResult = ideal.queryIrSeekerFrame(idealIr);
                double idealMs = millis(System.nanoTime() - idealStarted);

                long actualStarted = System.nanoTime();
                RadarQueryResult actualRadarResult = actual.queryRadar(actualRadar);
                IrSeekerFrameResult actualIrResult = actual.queryIrSeekerFrame(actualIr);
                double actualMs = millis(System.nanoTime() - actualStarted);

                double idealPower = radarPower(idealRadarResult);
                double actualPower = radarPower(actualRadarResult);
                double radarRetention = ratio(actualPower, idealPower);
                double idealIrSignal = irSignalRadiance(idealIrResult);
                double actualIrSignal = irSignalRadiance(actualIrResult);
                double irRetention = ratio(actualIrSignal, idealIrSignal);
                double visibleFraction = actualRadarResult.echoes().isEmpty()
                        ? 0.0 : actualRadarResult.echoes().get(0).visibleFraction();
                int idealRays = idealRadarResult.occlusionRaysUsed() + idealIrResult.occlusionRaysUsed();
                int actualRays = actualRadarResult.occlusionRaysUsed() + actualIrResult.occlusionRaysUsed();

                radarErrors.add(Math.abs((1.0 - radarRetention) - requestedOcclusion) * 100.0);
                irErrors.add(Math.abs((1.0 - irRetention) - requestedOcclusion) * 100.0);
                idealTimes.add(idealMs);
                actualTimes.add(actualMs);
                radarRetentionTotal += radarRetention;
                irRetentionTotal += irRetention;
                cases++;

                csv.append(distance).append(',')
                        .append(f6(requestedOcclusion)).append(',')
                        .append(f6(visibleFraction)).append(',')
                        .append(f9(idealPower)).append(',')
                        .append(f9(actualPower)).append(',')
                        .append(f6(radarRetention)).append(',')
                        .append(f9(idealIrSignal)).append(',')
                        .append(f9(actualIrSignal)).append(',')
                        .append(f6(irRetention)).append(',')
                        .append(f6(idealMs)).append(',')
                        .append(f6(actualMs)).append(',')
                        .append(idealRays).append(',')
                        .append(actualRays).append('\n');
            }
            System.out.println("SCENARIO1_DISTANCE_DONE distance=" + distance);
        }
        Files.writeString(config.outputDirectory().resolve("scenario1_distance_occlusion.csv"), csv, StandardCharsets.UTF_8);

        ScenarioOneSummary summary = new ScenarioOneSummary(
                cases,
                mean(radarErrors),
                mean(irErrors),
                radarRetentionTotal / cases,
                irRetentionTotal / cases,
                Stats.from(idealTimes),
                Stats.from(actualTimes)
        );
        System.out.println("SCENARIO1_DONE cases=" + cases
                + " radarOcclusionMaePct=" + f3(summary.radarOcclusionMaePct())
                + " irOcclusionMaePct=" + f3(summary.irOcclusionMaePct())
                + " idealP95Ms=" + f3(summary.idealTimes().p95())
                + " actualP95Ms=" + f3(summary.actualTimes().p95()));
        return summary;
    }

    private static StressSummary runStress(Config config) throws IOException {
        System.out.println("SCENARIO2_BUILD_START");
        GcSnapshot gcBefore = GcSnapshot.capture();
        long heapBefore = usedHeapBytes();
        long buildStarted = System.nanoTime();
        StressScenario scenario = StressScenario.build(config);
        double buildSeconds = seconds(System.nanoTime() - buildStarted);
        long heapAfterBuild = usedHeapBytes();
        System.out.println("SCENARIO2_BUILD_DONE seconds=" + f3(buildSeconds)
                + " terrainColumns=" + scenario.terrainColumns
                + " heapDeltaMiB=" + f3(mib(heapAfterBuild - heapBefore)));

        List<Double> pressureActualMs = new ArrayList<>();
        List<Double> pressureIdealMs = new ArrayList<>();
        long pressureStarted = System.nanoTime();
        long pressureDeadline = pressureStarted + config.stressSeconds() * 1_000_000_000L;
        int frame = 0;
        long peakHeap = heapAfterBuild;
        while (System.nanoTime() < pressureDeadline) {
            scenario.step(frame);
            ComparisonFrame result = scenario.runFrame(frame);
            pressureActualMs.add(result.actual().totalMs());
            pressureIdealMs.add(result.ideal().totalMs());
            peakHeap = Math.max(peakHeap, usedHeapBytes());
            frame++;
            if (frame % 20 == 0) {
                System.out.println("SCENARIO2_PRESSURE_PROGRESS frames=" + frame
                        + " elapsedSeconds=" + f1(seconds(System.nanoTime() - pressureStarted)));
            }
        }
        double pressureElapsedSeconds = seconds(System.nanoTime() - pressureStarted);
        System.out.println("SCENARIO2_PRESSURE_DONE frames=" + frame
                + " elapsedSeconds=" + f3(pressureElapsedSeconds));

        StringBuilder csv = new StringBuilder();
        csv.append("frame,update_ms,actual_index_ms,actual_radar_ms,actual_ir_ms,actual_total_ms,")
                .append("actual_ir_compensation_ms,actual_ir_residual_ms,ideal_index_ms,ideal_radar_ms,ideal_ir_ms,")
                .append("ideal_total_ms,actual_radar_detections,ideal_radar_detections,actual_radar_power,")
                .append("ideal_radar_power,actual_ir_radiance,ideal_ir_radiance,actual_rays,ideal_rays,heap_mib\n");
        List<Double> recordedActualMs = new ArrayList<>();
        List<Double> recordedIdealMs = new ArrayList<>();
        List<Double> recordedActualIndexMs = new ArrayList<>();
        List<Double> recordedActualCompensationMs = new ArrayList<>();
        List<Double> recordedActualResidualMs = new ArrayList<>();
        long actualRadarDetections = 0;
        long idealRadarDetections = 0;
        double actualRadarPower = 0.0;
        double idealRadarPower = 0.0;
        double actualIrRadiance = 0.0;
        double idealIrRadiance = 0.0;
        long actualRays = 0;
        long idealRays = 0;
        int firstRecordedFrame = frame;

        for (int recorded = 0; recorded < config.recordFrames(); recorded++, frame++) {
            long updateStarted = System.nanoTime();
            scenario.step(frame);
            double updateMs = millis(System.nanoTime() - updateStarted);
            ComparisonFrame result = scenario.runFrame(frame);
            FrameMetrics actual = result.actual();
            FrameMetrics ideal = result.ideal();
            recordedActualMs.add(actual.totalMs());
            recordedIdealMs.add(ideal.totalMs());
            recordedActualIndexMs.add(actual.indexMs());
            recordedActualCompensationMs.add(actual.compensatedLatencyMs());
            recordedActualResidualMs.add(actual.residualLatencyMs());
            actualRadarDetections += actual.radarDetections();
            idealRadarDetections += ideal.radarDetections();
            actualRadarPower += actual.radarPower();
            idealRadarPower += ideal.radarPower();
            actualIrRadiance += actual.irRadiance();
            idealIrRadiance += ideal.irRadiance();
            actualRays += actual.rays();
            idealRays += ideal.rays();
            peakHeap = Math.max(peakHeap, usedHeapBytes());

            csv.append(frame).append(',')
                    .append(f6(updateMs)).append(',')
                    .append(f6(actual.indexMs())).append(',')
                    .append(f6(actual.radarMs())).append(',')
                    .append(f6(actual.irMs())).append(',')
                    .append(f6(actual.totalMs())).append(',')
                    .append(f6(actual.compensatedLatencyMs())).append(',')
                    .append(f6(actual.residualLatencyMs())).append(',')
                    .append(f6(ideal.indexMs())).append(',')
                    .append(f6(ideal.radarMs())).append(',')
                    .append(f6(ideal.irMs())).append(',')
                    .append(f6(ideal.totalMs())).append(',')
                    .append(actual.radarDetections()).append(',')
                    .append(ideal.radarDetections()).append(',')
                    .append(f9(actual.radarPower())).append(',')
                    .append(f9(ideal.radarPower())).append(',')
                    .append(f9(actual.irRadiance())).append(',')
                    .append(f9(ideal.irRadiance())).append(',')
                    .append(actual.rays()).append(',')
                    .append(ideal.rays()).append(',')
                    .append(f3(mib(usedHeapBytes()))).append('\n');
        }
        Files.writeString(config.outputDirectory().resolve("scenario2_stress_frames.csv"), csv, StandardCharsets.UTF_8);

        GcSnapshot gcAfter = GcSnapshot.capture();
        StressSummary summary = new StressSummary(
                buildSeconds,
                scenario.terrainColumns,
                scenario.terrainBytes,
                frame - firstRecordedFrame,
                pressureElapsedSeconds,
                pressureActualMs.size(),
                pressureActualMs.size() / pressureElapsedSeconds,
                Stats.from(pressureActualMs),
                Stats.from(pressureIdealMs),
                Stats.from(recordedActualMs),
                Stats.from(recordedIdealMs),
                Stats.from(recordedActualIndexMs),
                Stats.from(recordedActualCompensationMs),
                Stats.from(recordedActualResidualMs),
                ratio(actualRadarDetections, idealRadarDetections),
                ratio(actualRadarPower, idealRadarPower),
                ratio(actualIrRadiance, idealIrRadiance),
                actualRays / (double) Math.max(1, config.recordFrames()),
                idealRays / (double) Math.max(1, config.recordFrames()),
                mib(heapAfterBuild - heapBefore),
                mib(peakHeap),
                gcAfter.count() - gcBefore.count(),
                gcAfter.timeMs() - gcBefore.timeMs()
        );
        System.out.println("SCENARIO2_DONE recordedFrames=" + summary.recordedFrames()
                + " actualP95Ms=" + f3(summary.recordedActualTimes().p95())
                + " idealP95Ms=" + f3(summary.recordedIdealTimes().p95())
                + " radarDetectionRetention=" + f3(summary.radarDetectionRetention())
                + " radarPowerRetention=" + f3(summary.radarPowerRetention())
                + " irRadianceRetention=" + f3(summary.irRadianceRetention())
                + " peakHeapMiB=" + f3(summary.peakHeapMiB()));
        return summary;
    }

    private static void writeSummary(Config config, ScenarioOneSummary one, StressSummary two) throws IOException {
        StringBuilder out = new StringBuilder();
        append(out, "seed", config.seed());
        append(out, "scenario1.cases", one.cases());
        append(out, "scenario1.radar_occlusion_mae_pct", one.radarOcclusionMaePct());
        append(out, "scenario1.ir_occlusion_mae_pct", one.irOcclusionMaePct());
        append(out, "scenario1.mean_radar_retention", one.meanRadarRetention());
        append(out, "scenario1.mean_ir_retention", one.meanIrRetention());
        appendStats(out, "scenario1.ideal_ms", one.idealTimes());
        appendStats(out, "scenario1.actual_ms", one.actualTimes());
        append(out, "scenario2.area_m", config.areaMeters());
        append(out, "scenario2.terrain_columns", two.terrainColumns());
        append(out, "scenario2.terrain_bytes", two.terrainBytes());
        append(out, "scenario2.build_seconds", two.buildSeconds());
        append(out, "scenario2.pressure_requested_seconds", config.stressSeconds());
        append(out, "scenario2.pressure_elapsed_seconds", two.pressureElapsedSeconds());
        append(out, "scenario2.pressure_frames", two.pressureFrames());
        append(out, "scenario2.pressure_comparison_fps", two.pressureComparisonFps());
        appendStats(out, "scenario2.pressure_actual_ms", two.pressureActualTimes());
        appendStats(out, "scenario2.pressure_ideal_ms", two.pressureIdealTimes());
        append(out, "scenario2.recorded_frames", two.recordedFrames());
        appendStats(out, "scenario2.recorded_actual_ms", two.recordedActualTimes());
        appendStats(out, "scenario2.recorded_ideal_ms", two.recordedIdealTimes());
        appendStats(out, "scenario2.recorded_actual_index_ms", two.recordedActualIndexTimes());
        appendStats(out, "scenario2.recorded_ir_compensation_ms", two.recordedCompensationTimes());
        appendStats(out, "scenario2.recorded_ir_residual_ms", two.recordedResidualTimes());
        append(out, "scenario2.radar_detection_retention", two.radarDetectionRetention());
        append(out, "scenario2.radar_power_retention", two.radarPowerRetention());
        append(out, "scenario2.ir_radiance_retention", two.irRadianceRetention());
        append(out, "scenario2.actual_rays_per_frame", two.actualRaysPerFrame());
        append(out, "scenario2.ideal_rays_per_frame", two.idealRaysPerFrame());
        append(out, "scenario2.heap_delta_mib", two.heapDeltaMiB());
        append(out, "scenario2.peak_heap_mib", two.peakHeapMiB());
        append(out, "scenario2.gc_count", two.gcCount());
        append(out, "scenario2.gc_time_ms", two.gcTimeMs());
        Files.writeString(config.outputDirectory().resolve("summary.properties"), out, StandardCharsets.UTF_8);
    }

    private static void appendStats(StringBuilder out, String prefix, Stats stats) {
        append(out, prefix + ".avg", stats.avg());
        append(out, prefix + ".p50", stats.p50());
        append(out, prefix + ".p95", stats.p95());
        append(out, prefix + ".p99", stats.p99());
        append(out, prefix + ".max", stats.max());
    }

    private static void append(StringBuilder out, String key, Object value) {
        out.append(key).append('=').append(value).append('\n');
    }

    private static void warmJit(long seed) {
        LodWorld world = new LodWorld("warmup", 4.0, () -> {});
        PhysicalCubeEntity ship = shipEntity("warm-ship", new Vec3d(0.0, 64.0, 500.0), 0.0, Vec3d.ZERO);
        world.putPhysicalEntity(ship);
        world.putRadarSignature(ship.entityId(), RadarSignature.uniform(80.0));
        for (int i = 0; i < 8; i++) {
            Vec3d origin = new Vec3d(i * 0.01, 64.0, 0.0);
            world.queryRadar(radarQuery("warm-radar-" + seed + '-' + i, origin, new Vec3d(0.0, 0.0, 1.0), 1000.0, 2));
            world.queryIrSeekerFrame(irQuery("warm-ir-" + seed + '-' + i, origin, new Vec3d(0.0, 0.0, 1.0), 1000.0, 2));
        }
    }

    private static List<LodTerrainChunk> distanceTerrain(
            String worldId, double targetDistance, double requestedOcclusion, long seed
    ) {
        if (requestedOcclusion <= 0.0) {
            return List.of();
        }
        double targetPlaneZ = targetDistance + SWEEP_SHIP_BOUNDS.min().z();
        double blockerPlaneZ = targetPlaneZ * 0.5;
        double projection = blockerPlaneZ / targetPlaneZ;
        int minSubcellX = (int) Math.floor(SWEEP_SHIP_BOUNDS.min().x() * projection / 2.0);
        int maxSubcellX = (int) Math.ceil(SWEEP_SHIP_BOUNDS.max().x() * projection / 2.0) - 1;
        int minSubcellY = (int) Math.floor((64.0 + SWEEP_SHIP_BOUNDS.min().y() * projection) / 2.0);
        int maxSubcellY = (int) Math.ceil((64.0 + SWEEP_SHIP_BOUNDS.max().y() * projection) / 2.0) - 1;
        int subcellZ = (int) Math.floor(blockerPlaneZ / 2.0);

        List<int[]> projectedSubcells = new ArrayList<>();
        for (int subcellY = minSubcellY; subcellY <= maxSubcellY; subcellY++) {
            for (int subcellX = minSubcellX; subcellX <= maxSubcellX; subcellX++) {
                projectedSubcells.add(new int[]{subcellX, subcellY, subcellZ});
            }
        }
        java.util.Collections.shuffle(projectedSubcells, new Random(seed));
        int selected = (int) Math.round(
                Math.max(0.0, Math.min(1.0, requestedOcclusion)) * projectedSubcells.size()
        );
        Map<String, Integer> masksByCell = new LinkedHashMap<>();
        for (int index = 0; index < selected; index++) {
            int[] subcell = projectedSubcells.get(index);
            int cellX = Math.floorDiv(subcell[0], 2);
            int cellY = Math.floorDiv(subcell[1], 2);
            int cellZ = Math.floorDiv(subcell[2], 2);
            int bit = Math.floorMod(subcell[0], 2)
                    | (Math.floorMod(subcell[1], 2) << 1)
                    | (Math.floorMod(subcell[2], 2) << 2);
            String key = cellX + ":" + cellY + ":" + cellZ;
            masksByCell.merge(key, 1 << bit, (left, right) -> left | right);
        }

        int cellSize = LodTerrainChunk.DEFAULT_CELL_SIZE;
        Map<String, List<LodTerrainCell>> cellsByChunk = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : masksByCell.entrySet()) {
            String[] coordinate = entry.getKey().split(":");
            int cellX = Integer.parseInt(coordinate[0]);
            int cellY = Integer.parseInt(coordinate[1]);
            int cellZ = Integer.parseInt(coordinate[2]);
            int chunkX = Math.floorDiv(cellX, 4);
            int chunkZ = Math.floorDiv(cellZ, 4);
            int mask = entry.getValue();
            float solidRatio = Integer.bitCount(mask) / 8.0f;
            LodTerrainCell cell = new LodTerrainCell(
                    chunkX, chunkZ,
                    Math.floorMod(cellX, 4), cellY, Math.floorMod(cellZ, 4),
                    LodTerrainCell.Type.PARTIAL,
                    solidRatio, solidRatio, solidRatio,
                    cellY * cellSize, (cellY + 1) * cellSize,
                    0.0f, mask
            );
            cellsByChunk.computeIfAbsent(chunkX + ":" + chunkZ, ignored -> new ArrayList<>())
                    .add(cell);
        }
        List<LodTerrainChunk> chunks = new ArrayList<>(cellsByChunk.size());
        for (List<LodTerrainCell> cells : cellsByChunk.values()) {
            LodTerrainCell first = cells.get(0);
            chunks.add(new LodTerrainChunk(
                    worldId, first.chunkX(), first.chunkZ(), cellSize, 1L, cells
            ));
        }
        return chunks;
    }

    private static void primeGeometry(LodWorld world, Vec3d origin, Vec3d target) {
        world.queryOcclusionBatch(new OcclusionBatchInput(
                List.of(new OcclusionRayInput("prime", origin, target, "", "ship")),
                OcclusionBatchInput.DEFAULT_OPAQUE_THRESHOLD
        ));
    }

    private static PhysicalCubeEntity shipEntity(
            String id, Vec3d position, double yaw, Vec3d velocity
    ) {
        return thermalEntity(id, SHIP_BOUNDS, position, yaw, velocity);
    }

    private static PhysicalCubeEntity sweepShipEntity(
            String id, Vec3d position, double yaw, Vec3d velocity
    ) {
        return thermalEntity(id, SWEEP_SHIP_BOUNDS, position, yaw, velocity);
    }

    private static PhysicalCubeEntity thermalEntity(
            String id, BodyBounds bounds, Vec3d position, double yaw, Vec3d velocity
    ) {
        SixFaceSignalTexture texture = SixFaceSignalTexture.dynamic(bounds, 16);
        texture.fillUniformTemperature(408.0, 0.0f, true);
        return new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, bounds,
                BodyTransformSnapshot.fromRotationMatrix(
                        position, yawMatrix(yaw), velocity, Vec3d.ZERO
                ),
                texture
        );
    }

    private static RadarQuery radarQuery(
            String radarId, Vec3d origin, Vec3d forward, double maxRange, int maxTargets
    ) {
        return new RadarQuery(
                radarId, origin, forward, UP, Vec3d.ZERO,
                Math.toRadians(30.0), maxRange,
                100_000_000.0, 1.0, 1.0, 0.03,
                1.0e-12, 0.0, RadarWaveform.FMCW,
                maxTargets, 192, 3, "sensor-platform", 0.5,
                RadarSensorProfile.gameplayBalanced(), 0L
        );
    }

    private static IrSeekerFrameQuery irQuery(
            String seekerId, Vec3d origin, Vec3d forward, double maxRange, int maxTargets
    ) {
        return new IrSeekerFrameQuery(
                seekerId, origin, forward, UP,
                Math.toRadians(30.0), maxRange,
                32, 32, maxTargets, 16, 192,
                "sensor-platform", 0.5,
                IrSensorProfile.gameplayBalancedLwir(), 0L
        );
    }

    private static PhysicalCubeEntity blockerEntity(
            String id, Vec3d position, double yaw
    ) {
        return new PhysicalCubeEntity(
                id, PhysicalCubeEntity.Type.PHYSICAL_BODY, BLOCKER_BOUNDS,
                BodyTransformSnapshot.fromRotationMatrix(position, yawMatrix(yaw)),
                SixFaceSignalTexture.blank(1)
        );
    }

    private static double irSignalRadiance(IrSeekerFrameResult result) {
        double signal = 0.0;
        for (int index = 0; index < result.radiance().length; index++) {
            signal += Math.max(0.0, result.radiance()[index] - result.background()[index]);
        }
        return signal;
    }

    private static double radarPower(RadarQueryResult result) {
        return result.echoes().stream().mapToDouble(RadarEcho::receivedPower).sum();
    }

    private static final class StressScenario {
        private final Config config;
        private final LodWorld actual;
        private final LodWorld ideal;
        private final List<ShipSpec> ships;
        private final long terrainColumns;
        private final long terrainBytes;
        private List<RadarQuery> radarQueries = List.of();
        private List<IrSeekerFrameQuery> irQueries = List.of();

        private StressScenario(
                Config config,
                LodWorld actual,
                LodWorld ideal,
                List<ShipSpec> ships,
                long terrainColumns,
                long terrainBytes
        ) {
            this.config = config;
            this.actual = actual;
            this.ideal = ideal;
            this.ships = ships;
            this.terrainColumns = terrainColumns;
            this.terrainBytes = terrainBytes;
        }

        static StressScenario build(Config config) {
            List<ShipSpec> ships = buildShipSpecs(config.seed());
            LodWorld actual = new LodWorld("stress-actual", 4.0, () -> {});
            LodWorld ideal = new LodWorld("stress-ideal", 4.0, () -> {});
            actual.setSensorNoiseSeed(config.seed());
            ideal.setSensorNoiseSeed(config.seed());
            FlatHeightField field = buildStressTerrain(config, ships);
            actual.replaceTerrainHeightFieldForSimulation(field);

            for (ShipSpec ship : ships) {
                Vec3d position = ship.positionAt(0);
                PhysicalCubeEntity entity = shipEntity(ship.id(), position, ship.yawAt(0), ship.velocityAt(0));
                actual.putPhysicalEntity(entity);
                ideal.putPhysicalEntity(entity);
                RadarSignature signature = RadarSignature.uniform(120.0);
                actual.putRadarSignature(ship.id(), signature);
                ideal.putRadarSignature(ship.id(), signature);
                if (ship.dynamicBlocked()) {
                    actual.putPhysicalEntity(blockerEntity(ship.blockerId(), ship.blockerPositionAt(0), ship.blockerYawAt(0)));
                }
            }
            long columns = (long) field.sizeX * field.sizeZ;
            long bytes = field.estimatedBytes();
            StressScenario scenario = new StressScenario(config, actual, ideal, ships, columns, bytes);
            scenario.step(0);
            return scenario;
        }

        void step(int frame) {
            for (ShipSpec ship : ships) {
                Vec3d position = ship.positionAt(frame);
                Matrix3d rotation = yawMatrix(ship.yawAt(frame));
                PhysicalEntityPoseInput pose = new PhysicalEntityPoseInput(
                        ship.id(), position, rotation, ship.velocityAt(frame), new Vec3d(0.0, ship.yawRate(), 0.0)
                );
                actual.updatePhysicalEntityPose(pose);
                ideal.updatePhysicalEntityPose(pose);
                if (ship.dynamicBlocked()) {
                    actual.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                            ship.blockerId(), ship.blockerPositionAt(frame), yawMatrix(ship.blockerYawAt(frame)),
                            Vec3d.ZERO, new Vec3d(0.0, ship.yawRate() * 1.7, 0.0)
                    ));
                }
            }

            List<RadarQuery> radars = new ArrayList<>(50);
            List<IrSeekerFrameQuery> infrared = new ArrayList<>(50);
            for (int i = 0; i < 100; i++) {
                double phase = i * 0.37 + frame * 0.013;
                double radius = 180.0 + (i % 7) * 18.0;
                Vec3d origin = new Vec3d(
                        Math.sin(phase) * radius,
                        125.0 + Math.sin(phase * 0.7) * 12.0,
                        Math.cos(phase) * radius
                );
                ShipSpec target = ships.get((i * 7 + frame / 12) % ships.size());
                Vec3d forward = subtract(target.positionAt(frame), origin);
                if (i < 50) {
                    radars.add(radarQuery("stress-radar-" + i, origin, forward, 9000.0, 8));
                } else {
                    infrared.add(irQuery("stress-ir-" + (i - 50), origin, forward, 9000.0, 8));
                }
            }
            radarQueries = List.copyOf(radars);
            irQueries = List.copyOf(infrared);
        }

        ComparisonFrame runFrame(int frame) {
            if ((frame & 1) == 0) {
                FrameMetrics actualMetrics = queryWorld(actual);
                FrameMetrics idealMetrics = queryWorld(ideal);
                return new ComparisonFrame(actualMetrics, idealMetrics);
            }
            FrameMetrics idealMetrics = queryWorld(ideal);
            FrameMetrics actualMetrics = queryWorld(actual);
            return new ComparisonFrame(actualMetrics, idealMetrics);
        }

        private FrameMetrics queryWorld(LodWorld world) {
            int detections = 0;
            double power = 0.0;
            long rays = 0;
            SensorFrameBatchResult frame = world.querySensorFrame(radarQueries, irQueries);
            List<RadarQueryResult> radarResults = frame.radarResults();
            for (RadarQueryResult result : radarResults) {
                detections += result.echoes().size();
                power += radarPower(result);
                rays += result.occlusionRaysUsed();
            }
            double radiance = 0.0;
            double compensatedLatencyMs = 0.0;
            double residualLatencyMs = 0.0;
            List<IrSeekerFrameResult> irResults = frame.infraredResults();
            for (IrSeekerFrameResult result : irResults) {
                radiance += result.totalRadiance();
                rays += result.occlusionRaysUsed();
                compensatedLatencyMs += millis(result.timing().compensatedLatencyNanos());
                residualLatencyMs += millis(result.timing().residualLatencyNanos());
            }
            if (!irResults.isEmpty()) {
                compensatedLatencyMs /= irResults.size();
                residualLatencyMs /= irResults.size();
            }
            SensorFrameTiming timing = frame.timing();
            return new FrameMetrics(
                    millis(timing.indexBuildNanos()),
                    millis(timing.radarNanos()),
                    millis(timing.infraredNanos()),
                    millis(timing.fullChainNanos()),
                    compensatedLatencyMs,
                    residualLatencyMs,
                    detections, power, radiance, rays
            );
        }
    }

    private static List<ShipSpec> buildShipSpecs(long seed) {
        Random random = new Random(seed);
        List<ShipSpec> ships = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            double angle = i * (Math.PI * 2.0 / 150.0) + random.nextDouble(-0.012, 0.012);
            double radius = 2200.0 + (i % 11) * 390.0 + random.nextDouble(-120.0, 120.0);
            Vec3d base = new Vec3d(
                    Math.sin(angle) * radius,
                    120.0 + random.nextDouble(-8.0, 18.0),
                    Math.cos(angle) * radius
            );
            boolean dynamic = i >= 100;
            ships.add(new ShipSpec(
                    "stress-ship-" + i,
                    base,
                    random.nextDouble(0.0, Math.PI * 2.0),
                    dynamic,
                    dynamic ? random.nextDouble(18.0, 55.0) : 0.0,
                    dynamic ? random.nextDouble(0.008, 0.024) : 0.0,
                    random.nextDouble(0.006, 0.020),
                    random.nextDouble(35.0, 130.0),
                    random.nextDouble(108.0, 158.0)
            ));
        }
        return List.copyOf(ships);
    }

    private static FlatHeightField buildStressTerrain(Config config, List<ShipSpec> ships) {
        int size = (int) Math.ceil(config.areaMeters() / 2.0);
        int origin = -size / 2;
        long countLong = (long) size * size;
        if (countLong > Integer.MAX_VALUE / 2L) {
            throw new IllegalArgumentException("stress terrain exceeds compact field limit");
        }
        int count = (int) countLong;
        int[] columns = new int[count * 2];
        float[] opacity = new float[count];
        int noOverhang = FlatHeightField.packColumn(
                (short) FlatHeightField.NO_OVERHANG_MIN,
                (short) FlatHeightField.NO_OVERHANG_MAX
        );
        for (int z = 0; z < size; z++) {
            int coarseZ = z >> 4;
            for (int x = 0; x < size; x++) {
                int index = z * size + x;
                long hash = mix(config.seed(), x >> 4, coarseZ);
                int heightMeters = 2 + (int) ((hash >>> 17) & 15L);
                columns[index * 2] = FlatHeightField.packColumn((short) -2, (short) Math.floorDiv(heightMeters, 2));
                columns[index * 2 + 1] = noOverhang;
                opacity[index] = 0.92f;
            }
        }
        for (int i = 0; i < 100; i++) {
            ShipSpec ship = ships.get(i);
            raiseRidge(columns, opacity, origin, size, ship.base(), ship.ridgeWidth(), ship.ridgeHeight());
        }
        return new FlatHeightField(origin, origin, size, size, columns, opacity);
    }

    private static void raiseRidge(
            int[] columns,
            float[] opacity,
            int origin,
            int size,
            Vec3d target,
            double widthMeters,
            double heightMeters
    ) {
        double length = Math.hypot(target.x(), target.z());
        double dx = target.x() / length;
        double dz = target.z() / length;
        double px = -dz;
        double pz = dx;
        double centerX = target.x() * 0.68;
        double centerZ = target.z() * 0.68;
        short maxY = (short) Math.floor(heightMeters / 2.0);
        for (double along = -widthMeters * 0.5; along <= widthMeters * 0.5; along += 2.0) {
            for (double depth = -16.0; depth <= 16.0; depth += 2.0) {
                double wx = centerX + px * along + dx * depth;
                double wz = centerZ + pz * along + dz * depth;
                int x = (int) Math.floor(wx / 2.0) - origin;
                int z = (int) Math.floor(wz / 2.0) - origin;
                if (x < 0 || x >= size || z < 0 || z >= size) {
                    continue;
                }
                int index = z * size + x;
                short oldMin = FlatHeightField.terrainYMin(columns, index * 2);
                short oldMax = FlatHeightField.terrainYMax(columns, index * 2);
                columns[index * 2] = FlatHeightField.packColumn(oldMin, (short) Math.max(oldMax, maxY));
                opacity[index] = 1.0f;
            }
        }
    }

    private static long mix(long seed, int x, int z) {
        long value = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

    private static Matrix3d yawMatrix(double yaw) {
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        return new Matrix3d(cos, 0.0, sin, 0.0, 1.0, 0.0, -sin, 0.0, cos);
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(value.x() * value.x() + value.y() * value.y() + value.z() * value.z());
        if (length <= 1.0e-9) {
            return new Vec3d(0.0, 0.0, 1.0);
        }
        return new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static double ratio(double actual, double ideal) {
        if (!Double.isFinite(actual) || !Double.isFinite(ideal) || ideal <= 1.0e-30) {
            return ideal <= 1.0e-30 && actual <= 1.0e-30 ? 1.0 : 0.0;
        }
        return Math.max(0.0, actual / ideal);
    }

    private static double mean(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
    }

    private static long usedHeapBytes() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double seconds(long nanos) {
        return nanos / 1_000_000_000.0;
    }

    private static double mib(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }

    private static String f1(double value) { return String.format(Locale.ROOT, "%.1f", value); }
    private static String f3(double value) { return String.format(Locale.ROOT, "%.3f", value); }
    private static String f6(double value) { return String.format(Locale.ROOT, "%.6f", value); }
    private static String f9(double value) { return String.format(Locale.ROOT, "%.9g", value); }

    private record ShipSpec(
            String id,
            Vec3d base,
            double phase,
            boolean dynamicBlocked,
            double moveAmplitude,
            double moveRate,
            double yawRate,
            double ridgeWidth,
            double ridgeHeight
    ) {
        String blockerId() {
            return id + "-blocker";
        }

        Vec3d positionAt(int frame) {
            if (!dynamicBlocked) {
                return base;
            }
            double t = phase + frame * moveRate;
            return new Vec3d(
                    base.x() + Math.sin(t) * moveAmplitude,
                    base.y() + Math.sin(t * 0.53) * 5.0,
                    base.z() + Math.cos(t) * moveAmplitude
            );
        }

        Vec3d velocityAt(int frame) {
            if (!dynamicBlocked) {
                return Vec3d.ZERO;
            }
            double t = phase + frame * moveRate;
            return new Vec3d(
                    Math.cos(t) * moveAmplitude * moveRate,
                    Math.cos(t * 0.53) * 5.0 * moveRate * 0.53,
                    -Math.sin(t) * moveAmplitude * moveRate
            );
        }

        double yawAt(int frame) {
            return phase + frame * yawRate;
        }

        Vec3d blockerPositionAt(int frame) {
            Vec3d target = positionAt(frame);
            double t = phase + frame * moveRate * 1.3;
            double length = Math.hypot(target.x(), target.z());
            double px = -target.z() / length;
            double pz = target.x() / length;
            return new Vec3d(
                    target.x() * 0.62 + px * Math.sin(t) * 24.0,
                    target.y() + Math.sin(t * 0.7) * 8.0,
                    target.z() * 0.62 + pz * Math.sin(t) * 24.0
            );
        }

        double blockerYawAt(int frame) {
            return -phase + frame * yawRate * 1.7;
        }
    }

    private record FrameMetrics(
            double indexMs,
            double radarMs,
            double irMs,
            double fullChainMs,
            double compensatedLatencyMs,
            double residualLatencyMs,
            int radarDetections,
            double radarPower,
            double irRadiance,
            long rays
    ) {
        double totalMs() {
            return fullChainMs;
        }
    }

    private record ComparisonFrame(FrameMetrics actual, FrameMetrics ideal) {
    }

    private record ScenarioOneSummary(
            int cases,
            double radarOcclusionMaePct,
            double irOcclusionMaePct,
            double meanRadarRetention,
            double meanIrRetention,
            Stats idealTimes,
            Stats actualTimes
    ) {
    }

    private record StressSummary(
            double buildSeconds,
            long terrainColumns,
            long terrainBytes,
            int recordedFrames,
            double pressureElapsedSeconds,
            int pressureFrames,
            double pressureComparisonFps,
            Stats pressureActualTimes,
            Stats pressureIdealTimes,
            Stats recordedActualTimes,
            Stats recordedIdealTimes,
            Stats recordedActualIndexTimes,
            Stats recordedCompensationTimes,
            Stats recordedResidualTimes,
            double radarDetectionRetention,
            double radarPowerRetention,
            double irRadianceRetention,
            double actualRaysPerFrame,
            double idealRaysPerFrame,
            double heapDeltaMiB,
            double peakHeapMiB,
            long gcCount,
            long gcTimeMs
    ) {
    }

    private record Stats(double avg, double p50, double p95, double p99, double max) {
        static Stats from(List<Double> source) {
            if (source.isEmpty()) {
                return new Stats(0.0, 0.0, 0.0, 0.0, 0.0);
            }
            double[] sorted = source.stream().mapToDouble(Double::doubleValue).sorted().toArray();
            return new Stats(
                    Arrays.stream(sorted).average().orElse(0.0),
                    percentile(sorted, 0.50),
                    percentile(sorted, 0.95),
                    percentile(sorted, 0.99),
                    sorted[sorted.length - 1]
            );
        }

        private static double percentile(double[] sorted, double p) {
            int index = (int) Math.ceil(sorted.length * p) - 1;
            return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
        }
    }

    private record GcSnapshot(long count, long timeMs) {
        static GcSnapshot capture() {
            long count = 0;
            long time = 0;
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                count += Math.max(0L, bean.getCollectionCount());
                time += Math.max(0L, bean.getCollectionTime());
            }
            return new GcSnapshot(count, time);
        }
    }

    private record Config(Path outputDirectory, int areaMeters, int stressSeconds, int recordFrames, long seed) {
        static Config parse(String[] args) {
            Path output = Path.of("build", "reports", "gameplay-simulation");
            int area = 15_000;
            int seconds = 60;
            int frames = 120;
            long seed = 20260718L;
            for (String arg : args) {
                String[] parts = arg.split("=", 2);
                if (parts.length != 2 || !parts[0].startsWith("--")) {
                    throw new IllegalArgumentException("expected --name=value, got " + arg);
                }
                switch (parts[0].substring(2)) {
                    case "output" -> output = Path.of(parts[1]);
                    case "areaMeters" -> area = Integer.parseInt(parts[1]);
                    case "stressSeconds" -> seconds = Integer.parseInt(parts[1]);
                    case "recordFrames" -> frames = Integer.parseInt(parts[1]);
                    case "seed" -> seed = Long.parseLong(parts[1]);
                    default -> throw new IllegalArgumentException("unknown option " + parts[0]);
                }
            }
            if (area < 1000 || area > 30_000 || seconds < 1 || frames < 1) {
                throw new IllegalArgumentException("invalid simulation configuration");
            }
            return new Config(output, area, seconds, frames, seed);
        }
    }
}
