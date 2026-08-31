package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.infrared.IrBand;
import com.verr1.simlib.core.infrared.IrSensorProfile;
import com.verr1.simlib.core.math.Vec3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Automated guidance test matrix: sweeps launch distance, vessel speed, seeker kind and
 * vessel archetype, runs one fresh scenario per combination (so each launch observes a
 * clean world), and writes a JSON report plus console summary. All runs are recorded by
 * {@link MissileRunRecorder} into the configured runs directory.
 */
public final class GuidanceMatrixRunner {
    private GuidanceMatrixRunner() {
    }

    /** One cell of the test matrix. */
    public record MatrixCell(
            double distanceMeters,
            double vesselSpeedMps,
            SeekerKind seeker,
            VesselArchetype archetype
    ) {
    }

    /** Aggregated statistics of one matrix cell (or of an axis slice). */
    public record CellStats(
            String label,
            int runs,
            int hits,
            double hitRate,
            double avgFlightSeconds,
            double avgMinApproachMeters,
            double avgDistanceMeters,
            int totalSeekerLostEvents
    ) {
    }

    /** Full matrix report; also drives the console summary and report.json. */
    public record MatrixReport(
            List<CellStats> cells,
            int totalRuns,
            int totalHits,
            double overallHitRate,
            double avgFlightSeconds,
            double avgMinApproachMeters,
            List<CellStats> byDistance,
            List<CellStats> bySpeed,
            List<CellStats> bySeeker,
            List<CellStats> byArchetype
    ) {
    }

    /** Result of one run for aggregation. */
    private record RunResult(
            MatrixCell cell, boolean hit, long flightNanos,
            double minApproachMeters, int seekerLostEvents
    ) {
    }

    /**
     * Runs the full matrix. For each cell a new scenario is built, three archetype vessels
     * plus the attack target are spawned on paths crossing the firing corridor, and the
     * missile is launched along +Z from {@code distanceMeters} behind the attack target.
     * The attack target keeps moving until the missile hits or times out.
     */
    public static MatrixReport run(
            List<MatrixCell> cells,
            GuidanceRangeConfig baseConfig,
            Path runsDirectory
    ) {
        List<RunResult> results = new ArrayList<>();
        for (MatrixCell cell : cells) {
            RunResult result = runCell(cell, baseConfig, runsDirectory);
            results.add(result);
            System.out.println("  cell " + cell.seeker() + "/" + cell.archetype()
                    + " d=" + format(cell.distanceMeters())
                    + " v=" + format(cell.vesselSpeedMps())
                    + " -> " + (result.hit() ? "HIT" : "MISS")
                    + " approach=" + format(result.minApproachMeters()) + "m"
                    + " lost=" + result.seekerLostEvents());
        }
        MatrixReport report = aggregate(cells, results);
        return report;
    }

    /** Runs one cell and records the flight into runsDirectory. */
    private static RunResult runCell(
            MatrixCell cell,
            GuidanceRangeConfig baseConfig,
            Path runsDirectory
    ) {
        GuidanceRangeConfig config = baseConfig.withTerrainSeed(
                baseConfig.terrainSeed() ^ (long) (cell.distanceMeters() * 31
                        + cell.vesselSpeedMps() * 17 + cell.seeker().ordinal() * 7
                        + cell.archetype().ordinal())).withRunsDirectory(runsDirectory);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            GuidanceHeightModel heightField = scenario.heightModel();
            // Ships must start on water with a validated water corridor (the corridor
            // scan alone can silently fall back and beach the target in a mountain);
            // tanks snap to land, aircraft stay at altitude (corridor shift cosmetic).
            // The flat matrix bakes a fixed-radius patch, so corridor/launch checks are
            // limited to the baked window near the target — beyond it there is no
            // terrain to collide with at all.
            double bakeRadiusMeters = config.terrainRadiusChunks() * 16.0;
            double terrainWindow = Math.max(0.0, bakeRadiusMeters - 64.0);
            Vec3d targetStart = switch (cell.archetype()) {
                case SHIP -> waterCorridorTarget(heightField,
                        Math.min(cell.distanceMeters(), terrainWindow), 0.0);
                case TANK -> spawnPosition(heightField, cell.archetype(), 0.0, 0.0);
                default -> {
                    Vec3d airStart = spawnPosition(heightField, cell.archetype(), 0.0, 0.0);
                    yield add(airStart, new Vec3d(
                            pickWaterCorridor(heightField, airStart,
                                    Math.min(cell.distanceMeters(), terrainWindow)), 0.0, 0.0));
                }
            };
            // Ships/aircraft patrol across the firing corridor; tanks crawl between
            // land points on their island.
            double patrolLength = Math.max(200.0, cell.vesselSpeedMps() * 30.0);
            java.util.List<Vec3d> targetWaypoints = cell.archetype() == VesselArchetype.TANK
                    ? tankPatrol(heightField, targetStart, patrolLength)
                    : java.util.List.of(targetStart,
                            add(targetStart, new Vec3d(0.0, 0.0, patrolLength)));
            scenario.addVessel(new VesselConfig(
                    "target", cell.archetype(), targetStart, targetWaypoints, cell.vesselSpeedMps()
            ));
            // Two decoy vessels off the corridor, so candidate selection is exercised.
            Vec3d decoyTankPos = spawnPosition(
                    heightField, VesselArchetype.TANK, targetStart.x() + 600.0, targetStart.z() + 300.0);
            scenario.addVessel(new VesselConfig(
                    "decoy-a", VesselArchetype.TANK, decoyTankPos,
                    tankPatrol(heightField, decoyTankPos, 300.0),
                    Math.max(2.0, cell.vesselSpeedMps() * 0.5)
            ));
            Vec3d decoyAirPos = new Vec3d(targetStart.x() - 700.0, 160.0, targetStart.z() + 500.0);
            scenario.addVessel(new VesselConfig(
                    "decoy-b", VesselArchetype.AIRCRAFT, decoyAirPos,
                    java.util.List.of(decoyAirPos,
                            add(decoyAirPos, new Vec3d(-200.0, 0.0, 200.0))),
                    Math.max(10.0, cell.vesselSpeedMps())
            ));

            // Corridor water alone does not make the shot flyable: the ±50 m relief can
            // put a ridgeline across every x offset (the corridor scan then silently
            // falls back to 0), so climb/re-aim until the launch->target line is clear.
            Vec3d baseLaunch = add(targetStart, new Vec3d(0.0, 4.0, -cell.distanceMeters()));
            Vec3d[] fly = flyableLaunch(heightField, baseLaunch, targetStart, terrainWindow);
            // Stock guidance configs act as default (nulls resolve to the same gameplay
            // profiles and detector noise the game runs with — no sim-only shortcuts).
            LaunchConfig launch = new LaunchConfig(
                    fly[0],
                    fly[1],
                    cell.seeker(),
                    300.0,
                    Math.max(20.0, cell.distanceMeters() / 300.0 * 3.0),
                    "target",
                    null,
                    null,
                    cell.seeker() + "-" + cell.archetype() + "-d" + (int) cell.distanceMeters()
                            + "-v" + (int) cell.vesselSpeedMps()
            );
            MissileRunRecorder recorder = scenario.launch(launch);
            return new RunResult(
                    cell,
                    recorder.outcome() != null && recorder.outcome().hit(),
                    recorder.outcome() == null ? 0L : recorder.outcome().flightNanos(),
                    recorder.outcome() == null ? 0.0 : recorder.outcome().minApproachMeters(),
                    recorder.outcome() == null ? 0 : recorder.outcome().seekerLostEvents()
            );
        }
    }

    private static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    /**
     * Scans x offsets until the launch point, the target start and the straight segment
     * between them are all on water (terrain below sea level). Guarantees launch-time
     * line of sight; islands elsewhere still occlude mid-flight.
     */
    public static double pickWaterCorridor(
            GuidanceHeightModel heightField, Vec3d targetStart, double distanceMeters
    ) {
        double[] offsets = {0.0, 64.0, -64.0, 128.0, -128.0, 192.0, -192.0,
                256.0, -256.0, 384.0, -384.0, 512.0, -512.0, 768.0, -768.0,
                1024.0, -1024.0};
        for (double offset : offsets) {
            if (corridorOnWater(heightField, targetStart, distanceMeters, offset)) {
                return offset;
            }
        }
        return 0.0;
    }

    private static boolean corridorOnWater(
            GuidanceHeightModel heightField, Vec3d targetStart, double distanceMeters, double xOffset
    ) {
        double x = targetStart.x() + xOffset;
        double z0 = targetStart.z() - distanceMeters; // launch line
        double z1 = targetStart.z();
        // 32 m sampling: islands from the noise field span hundreds of meters, so this
        // catches every landmass the missile could collide with along the corridor.
        int samples = Math.max(2, (int) Math.ceil(distanceMeters / 32.0));
        for (int i = 0; i <= samples; i++) {
            double z = z0 + (z1 - z0) * i / samples;
            if (heightField.isLand(x, z) || heightField.terrainHeight(x, z) >= 64.0) {
                return false;
            }
        }
        return true;
    }

    /** Sea level of the terrain slab top. */
    public static final double SEA_LEVEL = 64.0;

    /**
     * Ship target position with a validity guarantee. The corridor scan alone is not
     * enough: when every x offset is blocked (the ±50 m relief can close all 17 of
     * them) {@link #pickWaterCorridor} silently falls back to 0 and the target used to
     * be placed <em>inside a mountain</em> (ship sailing at y=66 in 114 m terrain).
     * Here the fallback is detected by re-validating the strip, and anchor points are
     * ring-scanned until one offers both a water target and a full water corridor.
     * {@code maxAnchorRadius} keeps the anchor inside the baked terrain radius.
     */
    public static Vec3d waterCorridorTarget(
            GuidanceHeightModel model, double distanceMeters, double maxAnchorRadius
    ) {
        Vec3d origin = new Vec3d(0.0, 66.0, 0.0);
        double corridorX = pickWaterCorridor(model, origin, distanceMeters);
        if (corridorOnWater(model, origin, distanceMeters, corridorX)) {
            return new Vec3d(corridorX, 66.0, 0.0);
        }
        double limit = Math.max(0.0, maxAnchorRadius);
        for (double radius = 256.0; radius <= limit; radius += 256.0) {
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI * 2.0 / 16.0;
                Vec3d anchor = new Vec3d(Math.cos(angle) * radius, 66.0, Math.sin(angle) * radius);
                double cx = pickWaterCorridor(model, anchor, distanceMeters);
                if (corridorOnWater(model, anchor, distanceMeters, cx)) {
                    return new Vec3d(anchor.x() + cx, 66.0, anchor.z());
                }
            }
        }
        // Pathological seed: keep the corridor-scan result; flyableLaunch still applies.
        return new Vec3d(corridorX, 66.0, 0.0);
    }

    /**
     * Picks a launch position and aim direction whose straight initial segment to the
     * target actually clears terrain, the water surface and man-made structures. The
     * corridor scan only guarantees sea-level water at 32 m sampling; the ±50 m relief
     * can still put a ridgeline across the chosen corridor — or across every x offset,
     * in which case the corridor scan silently falls back to offset 0 and the missile
     * used to spawn inside a mountain (crash y ≈ launch y within the first frames).
     * The launch starts at {@code baseLaunch} and climbs in +10 m steps, re-aimed at
     * the target each step, until the segment is clear; the last resort is the highest
     * obstacle along the path plus 30 m. Returns {launchPosition, direction}.
     */
    public static Vec3d[] flyableLaunch(
            GuidanceHeightModel model, Vec3d baseLaunch, Vec3d targetStart
    ) {
        return flyableLaunch(model, baseLaunch, targetStart, Double.POSITIVE_INFINITY);
    }

    /**
     * Same as {@link #flyableLaunch(GuidanceHeightModel, Vec3d, Vec3d)} but only treats
     * the last {@code terrainWindowMeters} before the target as collidable. The flat
     * matrix bakes a fixed-radius terrain patch around the origin, so long shots start
     * over void: climbing for noise mountains that were never baked would just skew the
     * intercept geometry.
     */
    public static Vec3d[] flyableLaunch(
            GuidanceHeightModel model, Vec3d baseLaunch, Vec3d targetStart, double terrainWindowMeters
    ) {
        for (int step = 0; step <= 40; step++) {
            Vec3d launch = new Vec3d(baseLaunch.x(), baseLaunch.y() + step * 10.0, baseLaunch.z());
            if (segmentClear(model, launch, targetStart, terrainWindowMeters)) {
                return new Vec3d[]{launch, aimAt(launch, targetStart)};
            }
        }
        double highest = highestObstacle(model, baseLaunch, targetStart);
        Vec3d launch = new Vec3d(baseLaunch.x(), highest + 30.0, baseLaunch.z());
        return new Vec3d[]{launch, aimAt(launch, targetStart)};
    }

    private static Vec3d aimAt(Vec3d launch, Vec3d target) {
        return GuidanceMath.normalize(
                GuidanceMath.subtract(target, launch), new Vec3d(0.0, 0.0, 1.0));
    }

    /** Effective obstacle height: land and structures report their top, water its surface. */
    private static double obstacleHeight(GuidanceHeightModel model, double x, double z) {
        return Math.max(model.terrainHeight(x, z), model.seaLevel());
    }

    /**
     * Baked-world obstacle height: terrain cells quantize the top up to the next whole
     * metre ({@code yMax = ceil(height)}) and each 4 m column is represented by its
     * centre sample, so the clearance check must compare against the ceil-quantized
     * height rather than the raw model height.
     */
    private static double bakedObstacleHeight(GuidanceHeightModel model, double x, double z) {
        return Math.ceil(obstacleHeight(model, x, z));
    }

    private static boolean segmentClear(
            GuidanceHeightModel model, Vec3d from, Vec3d to, double terrainWindowMeters
    ) {
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double dz = to.z() - from.z();
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1.0e-6) {
            return true;
        }
        // Skip the last 20 m: the target vessel itself sits at the segment end.
        double usable = Math.max(0.0, length - 20.0);
        double voidBefore = Math.max(0.0, length - Math.max(0.0, terrainWindowMeters));
        for (double s = voidBefore; s <= usable; s += 4.0) {
            double t = s / length;
            double x = from.x() + dx * t;
            double y = from.y() + dy * t;
            double z = from.z() + dz * t;
            if (y <= bakedObstacleHeight(model, x, z) + 1.5) {
                return false;
            }
        }
        return true;
    }

    private static double highestObstacle(GuidanceHeightModel model, Vec3d from, Vec3d to) {
        double dx = to.x() - from.x();
        double dz = to.z() - from.z();
        double length = Math.sqrt(dx * dx + dz * dz);
        double highest = model.seaLevel();
        for (double s = 0.0; s <= length; s += 8.0) {
            double t = length < 1.0e-6 ? 0.0 : s / length;
            highest = Math.max(highest,
                    obstacleHeight(model, from.x() + dx * t, from.z() + dz * t));
        }
        return highest;
    }

    /**
     * Spawn position for an archetype near (x, z): aircraft at altitude, ships on water,
     * tanks snapped onto a nearby island top (a tank patrolling in open sea would sit
     * half-submerged and unhittable by a sea-skimming approach).
     */
    public static Vec3d spawnPosition(
            GuidanceHeightModel heightField, VesselArchetype archetype, double x, double z
    ) {
        return switch (archetype) {
            case AIRCRAFT -> new Vec3d(x, 160.0, z);
            case SHIP -> new Vec3d(x, 66.0, z);
            case TANK -> {
                Vec3d land = nearestLand(heightField, x, z, 1_500.0);
                double groundTop = heightField.terrainHeight(land.x(), land.z());
                yield new Vec3d(land.x(), Math.max(groundTop, SEA_LEVEL) + 3.0, land.z());
            }
        };
    }

    /** Spiral search for the nearest land position (terrain above sea level). */
    public static Vec3d nearestLand(
            GuidanceHeightModel heightField, double x, double z, double maxRadius
    ) {
        if (heightField.isLand(x, z)) {
            return new Vec3d(x, 0.0, z);
        }
        for (double radius = 32.0; radius <= maxRadius; radius += 32.0) {
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI * 2.0 / 16.0;
                double px = x + Math.cos(angle) * radius;
                double pz = z + Math.sin(angle) * radius;
                if (heightField.isLand(px, pz)) {
                    return new Vec3d(px, 0.0, pz);
                }
            }
        }
        return new Vec3d(x, 0.0, z);
    }

    /** Tank patrol between land points on the island (falls back to holding position). */
    public static java.util.List<Vec3d> tankPatrol(
            GuidanceHeightModel heightField, Vec3d center, double radius
    ) {
        java.util.List<Vec3d> points = new ArrayList<>();
        points.add(center);
        for (int arm = 0; arm < 4; arm++) {
            double angle = arm * Math.PI * 0.5;
            Vec3d land = nearestLand(
                    heightField,
                    center.x() + Math.cos(angle) * radius,
                    center.z() + Math.sin(angle) * radius,
                    400.0
            );
            double dx = land.x() - center.x();
            double dz = land.z() - center.z();
            if (heightField.isLand(land.x(), land.z()) && dx * dx + dz * dz > 1.0) {
                double groundTop = heightField.terrainHeight(land.x(), land.z());
                points.add(new Vec3d(land.x(), Math.max(groundTop, SEA_LEVEL) + 3.0, land.z()));
            }
        }
        return List.copyOf(points);
    }

    // ---------------------------------------------------------------- aggregation

    private static MatrixReport aggregate(List<MatrixCell> cells, List<RunResult> results) {
        List<CellStats> cellStats = new ArrayList<>();
        Map<String, List<RunResult>> cellGroups = new LinkedHashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            MatrixCell cell = cells.get(i);
            String label = cell.seeker() + "/" + cell.archetype()
                    + " d=" + (int) cell.distanceMeters()
                    + " v=" + (int) cell.vesselSpeedMps();
            cellGroups.computeIfAbsent(label, k -> new ArrayList<>()).add(results.get(i));
        }
        cellGroups.forEach((label, group) -> cellStats.add(summarize(label, group, cellDistance(group))));
        return new MatrixReport(
                cellStats,
                results.size(),
                (int) results.stream().filter(RunResult::hit).count(),
                results.isEmpty() ? 0.0
                        : results.stream().filter(RunResult::hit).count()
                        / (double) results.size(),
                meanFlight(results),
                meanApproach(results),
                groupBy(results, r -> "d=" + (int) r.cell().distanceMeters()),
                groupBy(results, r -> "v=" + (int) r.cell().vesselSpeedMps()),
                groupBy(results, r -> r.cell().seeker().name()),
                groupBy(results, r -> r.cell().archetype().name())
        );
    }

    private static double cellDistance(List<RunResult> group) {
        return group.isEmpty() ? 0.0 : group.get(0).cell().distanceMeters();
    }

    private static List<CellStats> groupBy(
            List<RunResult> results, java.util.function.Function<RunResult, String> keyfn
    ) {
        Map<String, List<RunResult>> groups = new LinkedHashMap<>();
        for (RunResult r : results) {
            groups.computeIfAbsent(keyfn.apply(r), k -> new ArrayList<>()).add(r);
        }
        List<CellStats> out = new ArrayList<>();
        groups.forEach((label, group) -> out.add(summarize(label, group, cellDistance(group))));
        return out;
    }

    private static CellStats summarize(String label, List<RunResult> group, double distanceMeters) {
        int hits = 0;
        double flight = 0.0;
        double approach = 0.0;
        int lost = 0;
        for (RunResult r : group) {
            hits += r.hit() ? 1 : 0;
            flight += r.flightNanos() * 1.0e-9;
            approach += r.minApproachMeters();
            lost += r.seekerLostEvents();
        }
        int n = Math.max(1, group.size());
        return new CellStats(
                label, group.size(), hits, hits / (double) n,
                flight / n, approach / n, distanceMeters, lost
        );
    }

    private static double meanFlight(List<RunResult> results) {
        return results.isEmpty() ? 0.0
                : results.stream().mapToDouble(r -> r.flightNanos() * 1.0e-9).average().orElse(0.0);
    }

    private static double meanApproach(List<RunResult> results) {
        return results.isEmpty() ? 0.0
                : results.stream().mapToDouble(RunResult::minApproachMeters).average().orElse(0.0);
    }

    // ---------------------------------------------------------------- output

    /** Console summary with the requested aggregates. */
    public static String summary(MatrixReport report) {
        StringBuilder builder = new StringBuilder(4096);
        builder.append("guidance matrix report\n");
        builder.append(String.format(Locale.ROOT,
                "total runs=%d hits=%d hitRate=%.1f%% avgFlight=%.2fs avgApproach=%.1fm%n",
                report.totalRuns(), report.totalHits(),
                report.overallHitRate() * 100.0,
                report.avgFlightSeconds(), report.avgMinApproachMeters()));
        builder.append("-- per cell --\n");
        for (CellStats c : report.cells()) {
            builder.append(String.format(Locale.ROOT,
                    "  %-40s runs=%d hits=%d hitRate=%.0f%% flight=%.2fs approach=%.1fm lost=%d%n",
                    c.label(), c.runs(), c.hits(), c.hitRate() * 100.0,
                    c.avgFlightSeconds(), c.avgMinApproachMeters(), c.totalSeekerLostEvents()));
        }
        builder.append("-- by distance --\n");
        for (CellStats c : report.byDistance()) {
            builder.append(String.format(Locale.ROOT, "  %-12s hitRate=%.0f%% hits=%d/%d%n",
                    c.label(), c.hitRate() * 100.0, c.hits(), c.runs()));
        }
        builder.append("-- by speed --\n");
        for (CellStats c : report.bySpeed()) {
            builder.append(String.format(Locale.ROOT, "  %-12s hitRate=%.0f%% hits=%d/%d%n",
                    c.label(), c.hitRate() * 100.0, c.hits(), c.runs()));
        }
        builder.append("-- by seeker --\n");
        for (CellStats c : report.bySeeker()) {
            builder.append(String.format(Locale.ROOT, "  %-12s hitRate=%.0f%% hits=%d/%d%n",
                    c.label(), c.hitRate() * 100.0, c.hits(), c.runs()));
        }
        builder.append("-- by archetype --\n");
        for (CellStats c : report.byArchetype()) {
            builder.append(String.format(Locale.ROOT, "  %-12s hitRate=%.0f%% hits=%d/%d%n",
                    c.label(), c.hitRate() * 100.0, c.hits(), c.runs()));
        }
        return builder.toString();
    }

    /** Serializes the report to JSON and writes report.json. */
    public static Path writeReport(MatrixReport report, Path runsDirectory) {
        try {
            Files.createDirectories(runsDirectory);
            Path file = runsDirectory.resolve("report.json");
            Files.writeString(file, reportJson(report), StandardCharsets.UTF_8);
            return file;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static String reportJson(MatrixReport report) {
        StringBuilder builder = new StringBuilder(4096);
        builder.append("{\"totalRuns\":").append(report.totalRuns())
                .append(",\"totalHits\":").append(report.totalHits())
                .append(",\"overallHitRate\":").append(String.format(
                        Locale.ROOT, "%.4f", report.overallHitRate()))
                .append(",\"avgFlightSeconds\":").append(String.format(
                        Locale.ROOT, "%.3f", report.avgFlightSeconds()))
                .append(",\"avgMinApproachMeters\":").append(String.format(
                        Locale.ROOT, "%.3f", report.avgMinApproachMeters()))
                .append(',');
        appendStatsArray(builder, "cells", report.cells());
        builder.append(',');
        appendStatsArray(builder, "byDistance", report.byDistance());
        builder.append(',');
        appendStatsArray(builder, "bySpeed", report.bySpeed());
        builder.append(',');
        appendStatsArray(builder, "bySeeker", report.bySeeker());
        builder.append(',');
        appendStatsArray(builder, "byArchetype", report.byArchetype());
        builder.append('}');
        return builder.toString();
    }

    private static void appendStatsArray(StringBuilder builder, String key, List<CellStats> stats) {
        builder.append('\"').append(key).append("\":[");
        for (int i = 0; i < stats.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            CellStats c = stats.get(i);
            builder.append("{\"label\":\"").append(c.label()).append('\"')
                    .append(",\"runs\":").append(c.runs())
                    .append(",\"hits\":").append(c.hits())
                    .append(",\"hitRate\":").append(String.format(Locale.ROOT, "%.4f", c.hitRate()))
                    .append(",\"avgFlightSeconds\":").append(String.format(Locale.ROOT, "%.3f", c.avgFlightSeconds()))
                    .append(",\"avgMinApproachMeters\":").append(String.format(Locale.ROOT, "%.3f", c.avgMinApproachMeters()))
                    .append(",\"seekerLostEvents\":").append(c.totalSeekerLostEvents())
                    .append('}');
        }
        builder.append(']');
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.0f", value);
    }

    /**
     * Batch entry: {@code gradlew :core:runGuidanceMatrix}. Full matrix is
     * distance {1000,3000,5000} x speed {0,5,10,15} x seeker {RADAR,IR} x archetype
     * {AIRCRAFT,TANK,SHIP}, one fresh scenario per cell, all runs recorded into
     * {@code .tmp/guidance-runs}.
     */
    public static void main(String[] args) {
        Path runsDirectory = Path.of(".tmp", "guidance-runs");
        double[] distances = {1_000.0, 3_000.0, 5_000.0};
        double[] speeds = {0.0, 10.0, 20.0, 30.0};
        SeekerKind[] seekers = {SeekerKind.RADAR, SeekerKind.IR};
        VesselArchetype[] archetypes = {
                VesselArchetype.AIRCRAFT, VesselArchetype.TANK, VesselArchetype.SHIP
        };
        List<MatrixCell> cells = new ArrayList<>();
        for (double distance : distances) {
            for (double speed : speeds) {
                for (SeekerKind seeker : seekers) {
                    for (VesselArchetype archetype : archetypes) {
                        cells.add(new MatrixCell(distance, speed, seeker, archetype));
                    }
                }
            }
        }
        System.out.println("guidance matrix: " + cells.size() + " cells -> " + runsDirectory);
        GuidanceRangeConfig base = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(64)
                .withRunsDirectory(runsDirectory);
        MatrixReport report = run(cells, base, runsDirectory);
        System.out.println(summary(report));
        System.out.println("report -> " + writeReport(report, runsDirectory));
    }
}
