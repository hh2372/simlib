package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Curated guidance verification scenario suite. Unlike the flat distance×speed matrix,
 * each scenario is a named, realistic engagement: different noise-terrain seeds (islands
 * really occlude / anchor tanks), target maneuvers (straight, head-on, crossing, S-turn),
 * confuser vessels and both seeker kinds. The launch→target corridor is water-corrected
 * (same logic as the matrix), so the missile genuinely flies over noise terrain instead of
 * ploughing into the first island. Every run is recorded through {@link MissileRunRecorder}.
 */
public final class GuidanceScenarioSuite {
    private GuidanceScenarioSuite() {
    }

    public enum Maneuver { STRAIGHT, HEAD_ON, CROSSING, S_TURN }

    /** One named scenario. */
    public record ScenarioSpec(
            String id,
            String description,
            SeekerKind seeker,
            VesselArchetype archetype,
            long terrainSeed,
            double distanceMeters,
            double speedMps,
            Maneuver maneuver,
            int confusers
    ) {
    }

    public record Outcome(boolean hit, String missReason, double minApproachMeters) {
    }

    public record SuiteReport(int runs, int hits, List<String> lines) {
        public double hitRate() {
            return runs == 0 ? 0.0 : hits / (double) runs;
        }
    }

    public static List<ScenarioSpec> scenarios() {
        List<ScenarioSpec> list = new ArrayList<>();
        long base = 0x51B1000L;
        list.add(spec("radar-ship-headon", "雷达反舰·迎头·开阔海面", SeekerKind.RADAR, VesselArchetype.SHIP,
                base + 1, 1_500, 12, Maneuver.HEAD_ON, 0));
        list.add(spec("radar-ship-chase", "雷达反舰·尾追·开阔海面", SeekerKind.RADAR, VesselArchetype.SHIP,
                base + 2, 1_200, 15, Maneuver.STRAIGHT, 0));
        list.add(spec("radar-ship-crossing", "雷达反舰·交叉航向·单诱饵", SeekerKind.RADAR, VesselArchetype.SHIP,
                base + 3, 1_000, 20, Maneuver.CROSSING, 1));
        list.add(spec("radar-ship-sturn", "雷达反舰·舰艇S形机动", SeekerKind.RADAR, VesselArchetype.SHIP,
                base + 4, 1_200, 18, Maneuver.S_TURN, 1));
        list.add(spec("radar-ship-longrange", "雷达反舰·中距2km·高速", SeekerKind.RADAR, VesselArchetype.SHIP,
                base + 5, 2_000, 25, Maneuver.STRAIGHT, 0));
        list.add(spec("radar-aircraft-crossing", "雷达对空·高空飞机·交叉航向", SeekerKind.RADAR, VesselArchetype.AIRCRAFT,
                base + 6, 2_000, 60, Maneuver.CROSSING, 0));
        list.add(spec("radar-tank-island", "雷达对地·岛顶坦克·地形遮挡", SeekerKind.RADAR, VesselArchetype.TANK,
                base + 7, 1_200, 8, Maneuver.STRAIGHT, 0));
        list.add(spec("radar-ship-multitarget", "雷达反舰·多目标选择·双诱饵", SeekerKind.RADAR, VesselArchetype.SHIP,
                base + 8, 1_000, 15, Maneuver.STRAIGHT, 2));
        list.add(spec("ir-ship-near", "红外反舰·近距·热烟囱", SeekerKind.IR, VesselArchetype.SHIP,
                base + 9, 500, 12, Maneuver.STRAIGHT, 0));
        list.add(spec("ir-aircraft", "红外对空·高空·发动机", SeekerKind.IR, VesselArchetype.AIRCRAFT,
                base + 10, 1_200, 60, Maneuver.CROSSING, 0));
        list.add(spec("ir-tank-island", "红外对地·岛顶坦克·地形背景", SeekerKind.IR, VesselArchetype.TANK,
                base + 11, 700, 8, Maneuver.STRAIGHT, 0));
        list.add(spec("ir-ship-crossing", "红外反舰·交叉航向·低对比", SeekerKind.IR, VesselArchetype.SHIP,
                base + 12, 600, 20, Maneuver.CROSSING, 0));
        return list;
    }

    private static ScenarioSpec spec(
            String id, String description, SeekerKind seeker, VesselArchetype archetype,
            long seed, double distance, double speed, Maneuver maneuver, int confusers
    ) {
        return new ScenarioSpec(id, description, seeker, archetype, seed,
                distance, speed, maneuver, confusers);
    }

    /** Batch entry: writes every run into {@code runsDir} and prints a summary. */
    public static void main(String[] args) {
        Path runsDir = Path.of(args.length > 0 ? args[0] : "core/.tmp/guidance-runs");
        SuiteReport report = run(scenarios(), runsDir);
        for (String line : report.lines()) {
            System.out.println(line);
        }
        System.out.println(String.format(Locale.ROOT,
                "guidance scenario suite: runs=%d hits=%d hitRate=%.0f%% -> %s",
                report.runs(), report.hits(), report.hitRate() * 100.0,
                runsDir.toAbsolutePath().normalize()));
    }

    public static SuiteReport run(List<ScenarioSpec> specs, Path runsDir) {
        List<String> lines = new ArrayList<>();
        int hits = 0;
        for (ScenarioSpec scenario : specs) {
            Outcome outcome = runOne(scenario, runsDir);
            hits += outcome.hit() ? 1 : 0;
            lines.add(String.format(Locale.ROOT, "%-24s %-26s %-14s approach=%.0fm",
                    scenario.id(), scenario.description(),
                    outcome.hit() ? "HIT" : "MISS " + outcome.missReason(),
                    outcome.minApproachMeters()));
        }
        return new SuiteReport(specs.size(), hits, List.copyOf(lines));
    }

    private static Outcome runOne(ScenarioSpec spec, Path runsDir) {
        // Terrain covers the whole launch→target corridor (the old matrix baked only ±64
        // chunks, leaving 3–5 km shots flying over void with no noise terrain at all).
        int terrainRadiusChunks = Math.max(64, (int) Math.ceil(spec.distanceMeters() / 16.0) + 96);
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainSeed(spec.terrainSeed())
                .withTerrainRadiusChunks(terrainRadiusChunks)
                .withRunsDirectory(runsDir);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            // The structured model (noise + bridge/port) is used for every placement
            // decision: the raw noise field is blind to structures, and corridor water
            // alone cannot guarantee a flyable shot under the ±50 m relief.
            GuidanceHeightModel heightField = scenario.heightModel();
            Vec3d targetStart = spawnTarget(spec, heightField);
            List<Vec3d> targetWaypoints = waypointsFor(spec, targetStart, heightField);
            scenario.addVessel(new VesselConfig(
                    "target", spec.archetype(), targetStart, targetWaypoints, spec.speedMps()
            ));
            spawnConfusers(scenario, heightField, targetStart, spec.confusers());

            Vec3d launch = launchPosition(spec, targetStart, heightField);
            Vec3d[] fly = GuidanceMatrixRunner.flyableLaunch(heightField, launch, targetStart);
            double maxFlight = Math.max(24.0, spec.distanceMeters() / 300.0 * 3.5);
            LaunchConfig launchConfig = new LaunchConfig(
                    fly[0], fly[1], spec.seeker(), 300.0, maxFlight,
                    "target", null, null, spec.id()
            );
            MissileRunRecorder recorder = scenario.launch(launchConfig);
            MissileOutcome outcome = recorder.outcome();
            return new Outcome(
                    outcome != null && outcome.hit(),
                    outcome == null ? "?" : String.valueOf(outcome.missReason()),
                    outcome == null ? 0.0 : outcome.minApproachMeters()
            );
        }
    }

    /** Terrain-aware target start; ships get a validated water target+corridor. */
    private static Vec3d spawnTarget(ScenarioSpec spec, GuidanceHeightModel heightField) {
        if (spec.archetype() == VesselArchetype.SHIP) {
            // Mirror the bake radius of runOne so the anchor stays inside the terrain.
            int radiusChunks = Math.max(64, (int) Math.ceil(spec.distanceMeters() / 16.0) + 96);
            return GuidanceMatrixRunner.waterCorridorTarget(
                    heightField, spec.distanceMeters(),
                    radiusChunks * 16.0 - spec.distanceMeters() - 128.0);
        }
        Vec3d start = GuidanceMatrixRunner.spawnPosition(heightField, spec.archetype(), 0.0, 0.0);
        if (spec.archetype() == VesselArchetype.TANK) {
            return start;
        }
        double corridorX = GuidanceMatrixRunner.pickWaterCorridor(heightField, start, spec.distanceMeters());
        return add(start, new Vec3d(corridorX, 0.0, 0.0));
    }

    /** Waypoints from the maneuver, snapped back to water/land so ships never sail into islands. */
    private static List<Vec3d> waypointsFor(ScenarioSpec spec, Vec3d start, GuidanceHeightModel heightField) {
        if (spec.archetype() == VesselArchetype.TANK) {
            return GuidanceMatrixRunner.tankPatrol(heightField, start, 260.0);
        }
        List<Vec3d> raw = switch (spec.maneuver()) {
            case STRAIGHT -> List.of(start, add(start, new Vec3d(0.0, 0.0, 320.0)));
            case HEAD_ON -> List.of(start, add(start, new Vec3d(0.0, 0.0, -320.0)));
            case CROSSING -> List.of(start, add(start, new Vec3d(280.0, 0.0, 80.0)));
            case S_TURN -> List.of(
                    start,
                    add(start, new Vec3d(110.0, 0.0, 180.0)),
                    add(start, new Vec3d(-110.0, 0.0, 360.0)),
                    add(start, new Vec3d(110.0, 0.0, 540.0))
            );
        };
        List<Vec3d> snapped = new ArrayList<>(raw.size());
        for (Vec3d point : raw) {
            snapped.add(spec.archetype() == VesselArchetype.AIRCRAFT
                    ? point
                    : waterAt(heightField, point));
        }
        return List.copyOf(snapped);
    }

    /** Behind-target launch, water-corrected for sea/air archetypes. */
    private static Vec3d launchPosition(ScenarioSpec spec, Vec3d target, GuidanceHeightModel heightField) {
        Vec3d wanted = new Vec3d(target.x(), target.y() + 4.0, target.z() - spec.distanceMeters());
        return spec.archetype() == VesselArchetype.TANK
                ? waterAt(heightField, wanted)
                : wanted;
    }

    /** Nearest non-land position for a water waypoint/launch (aircraft kept at altitude). */
    private static Vec3d waterAt(GuidanceHeightModel heightField, Vec3d wanted) {
        if (!heightField.isLand(wanted.x(), wanted.z())) {
            return wanted;
        }
        for (double radius = 32.0; radius <= 2_048.0; radius += 32.0) {
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI * 2.0 / 16.0;
                double x = wanted.x() + Math.cos(angle) * radius;
                double z = wanted.z() + Math.sin(angle) * radius;
                if (!heightField.isLand(x, z)) {
                    return new Vec3d(x, wanted.y(), z);
                }
            }
        }
        return wanted;
    }

    private static void spawnConfusers(
            GuidanceRangeScenario scenario, GuidanceHeightModel heightField, Vec3d target, int count
    ) {
        for (int i = 0; i < count; i++) {
            VesselArchetype archetype = i % 2 == 0 ? VesselArchetype.TANK : VesselArchetype.AIRCRAFT;
            double side = i == 0 ? 500.0 : -500.0;
            Vec3d start = archetype == VesselArchetype.AIRCRAFT
                    ? new Vec3d(target.x() + side, 160.0, target.z() + 300.0)
                    : GuidanceMatrixRunner.spawnPosition(
                            heightField, archetype, target.x() + side, target.z() + 300.0);
            List<Vec3d> waypoints = archetype == VesselArchetype.TANK
                    ? GuidanceMatrixRunner.tankPatrol(heightField, start, 260.0)
                    : List.of(start, add(start, new Vec3d(-side, 0.0, 200.0)));
            scenario.addVessel(new VesselConfig(
                    "confuser-" + (i + 1), archetype, start, waypoints, 10.0 + i * 6.0
            ));
        }
    }

    private static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }
}
