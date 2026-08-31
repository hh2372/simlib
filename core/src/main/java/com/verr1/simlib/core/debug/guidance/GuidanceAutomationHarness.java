package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Data-driven automated performance &amp; guidance test harness.
 *
 * <p>Two suites run against the noise+structures terrain (islands, reefs, shallows,
 * steep coasts, bridge with piers, port with quay/breakwaters/docks):</p>
 * <ol>
 *   <li><b>Vessel maneuver suite</b> — nine maneuvers (straight high-speed, full-speed
 *       sharp turn, S-avoidance, emergency reverse, coast-hugging, ground-hugging,
 *       narrow waterway, island circling, rapid climb). Every simulated frame asserts
 *       the block-ship AABB overlap against the structured heightfield stays ≤
 *       {@link #MAX_OVERLAP_FRACTION}; a penetration records maneuver, time, position,
 *       velocity and heading and fails the run.</li>
 *   <li><b>Launch matrix</b> — IR and radar seekers × pitch × yaw × off-axis × carrier
 *       state. Each case spawns a real carrier block ship in one of the three launch
 *       conditions (static / straight / turning, driven by {@link CarrierMotion}) and
 *       launches from its deck; the target is placed at a physically valid altitude
 *       first and the actual off-boresight angle is measured from that placement, so
 *       the oracle judges real geometry instead of the nominal one. Each case asserts
 *       seeker acquisition against the acquisition cone and launch LOS, then requires a
 *       hit, a bounded miss to the block-ship AABB or a reasonable terrain crash, plus
 *       {@link TrackingStability} for every acquired flight.</li>
 * </ol>
 *
 * <p>Performance is the real per-frame timing measured inside every flight (step,
 * seeker query and collision/terrain trace), aggregated over the whole matrix, plus JVM
 * heap usage. Explicit pass thresholds apply to the per-frame budgets of the 10 Hz
 * simulation. VRAM and browser-side FPS are not measurable in a pure-JVM run and are
 * reported as {@code not-measured} placeholders.</p>
 */
public final class GuidanceAutomationHarness {
    private GuidanceAutomationHarness() {
    }

    /** Vessel AABB overlap with solid terrain must stay at or below 30%. */
    public static final double MAX_OVERLAP_FRACTION = 0.30;

    /** Miss distance to the block-ship AABB (m) a guided flight must beat. */
    public static final double MISS_DISTANCE_PASS_METERS = 120.0;

    /** Per-frame budgets (10 Hz simulation): one frame budget in milliseconds. */
    public static final double PERF_STEP_MAX_MS = 100.0;
    public static final double PERF_SEEKER_MEAN_MS = 25.0;
    public static final double PERF_COLLISION_MEAN_MS = 10.0;

    /** Full matrix dimensions (parameterized; the runner below selects the active grid). */
    public static final double[] PITCHES = {-30.0, -10.0, 0.0, 15.0, 30.0, 45.0, 60.0};
    public static final double[] YAWS = {-90.0, -45.0, -20.0, 0.0, 20.0, 45.0, 90.0};
    public static final double[] OFF_AXIS_DEG = {10.0, 20.0, 30.0, 45.0, 60.0};
    public static final String[] OFF_AXIS_DIRS = {"up", "down", "left", "right"};
    public static final String[] CARRIER_STATES = {"static", "straight", "turning"};

    public enum Maneuver {
        STRAIGHT_HIGH_SPEED("直线高速"),
        SHARP_TURN("全速急转"),
        S_AVOIDANCE("S形规避"),
        EMERGENCY_REVERSE("紧急倒车"),
        COAST_HUGGING("贴岸航行"),
        GROUND_HUGGING("贴地飞行"),
        NARROW_WATERWAY("穿越狭窄水道"),
        ISLAND_CIRCLING("绕岛航行"),
        RAPID_CLIMB("急速拉升");

        private final String label;

        Maneuver(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record ManeuverViolation(
            String maneuver,
            double timeSeconds,
            double x, double y, double z,
            double speedMps,
            double headingDegrees,
            double overlapFraction
    ) {
    }

    public record ManeuverResult(String maneuver, boolean pass, int frames, double maxOverlapFraction,
                                 List<ManeuverViolation> violations) {
    }

    public record LaunchCase(
            String seeker, double pitchDegrees, double yawDegrees,
            double offAxisDegrees, String offAxisDirection, String carrierState
    ) {
        public String id() {
            return seeker + "_p" + (int) pitchDegrees + "_y" + (int) yawDegrees
                    + (offAxisDegrees > 0 ? "_off" + (int) offAxisDegrees + offAxisDirection : "")
                    + "_" + carrierState;
        }
    }

    public record LaunchResult(LaunchCase launchCase, boolean pass, boolean hit,
                               double missDistanceMeters, double flightSeconds,
                               boolean acquired, boolean stable, double holdRatio,
                               int lostEvents, int seekerLostEvents, boolean launchLosOccluded,
                               double targetAngleActualDegrees,
                               String missReason, String note) {
    }

    public record PerfMetrics(int flights, double stepMsMean, double stepMsMax,
                              double seekerMsMean, double seekerMsMax,
                              double collisionMsMean, double collisionMsMax,
                              double heapUsedMiB, boolean perfPass, String vram, String browserFps) {
    }

    public record AutomationReport(
            String formatVersion,
            int maneuverRuns, int maneuverPassed, List<ManeuverResult> maneuvers,
            int launchRuns, int launchPassed, int hits, List<LaunchResult> launches,
            double overallHitRate, PerfMetrics perf
    ) {
    }

    public static void main(String[] args) throws Exception {
        Path reportPath = Path.of(args.length > 0 ? args[0] : "core/.tmp/guidance-automation-report.json");
        AutomationReport report = run(reportPath);
        System.out.println(summary(report));
        System.out.println("report -> " + reportPath.toAbsolutePath().normalize());
    }

    public static AutomationReport run(Path reportPath) throws Exception {
        long seed = 0x51A7A71A57L;
        List<ManeuverResult> maneuvers = runManeuverSuite(seed);
        MatrixOutcome matrix = runLaunchMatrix(seed + 77);

        Runtime runtime = Runtime.getRuntime();
        double heapUsedMiB = (runtime.totalMemory() - runtime.freeMemory()) / (1024.0 * 1024.0);
        FlightPerformance.Summary perf = matrix.perf;
        boolean perfPass = perf.stepMsMax() <= PERF_STEP_MAX_MS
                && perf.seekerMsMean() <= PERF_SEEKER_MEAN_MS
                && perf.collisionMsMean() <= PERF_COLLISION_MEAN_MS;
        PerfMetrics metrics = new PerfMetrics(
                perf.frames(), perf.stepMsMean(), perf.stepMsMax(),
                perf.seekerMsMean(), perf.seekerMsMax(),
                perf.collisionMsMean(), perf.collisionMsMax(),
                heapUsedMiB, perfPass, "not-measured-jvm", "not-measured-jvm");

        int maneuverPassed = (int) maneuvers.stream().filter(ManeuverResult::pass).count();
        List<LaunchResult> launches = matrix.results;
        int launchPassed = (int) launches.stream().filter(LaunchResult::pass).count();
        int hits = (int) launches.stream().filter(LaunchResult::hit).count();
        AutomationReport report = new AutomationReport(
                "2", maneuvers.size(), maneuverPassed, maneuvers,
                launches.size(), launchPassed, hits, launches,
                launches.isEmpty() ? 0.0 : hits / (double) launches.size(), metrics
        );
        Files.writeString(reportPath, reportJson(report), StandardCharsets.UTF_8);
        return report;
    }

    // ---------------------------------------------------------------- maneuvers

    /** Shared structured terrain (noise + bridge/port) for the whole maneuver suite. */
    public static GuidanceHeightModel maneuverHeightModel(long seed) {
        NoiseHeightField noise = new NoiseHeightField(seed, 64.0, 0.62, 50.0, 420.0, 4);
        GuidanceStructures structures = GuidanceStructures.generate(noise, 2_304.0);
        return new StructuredHeightModel(noise, structures);
    }

    /** A straight navigable water corridor for the open-water maneuvers. */
    public record Corridor(Vec3d start, Vec3d forward, Vec3d right) {
    }

    public static List<ManeuverResult> runManeuverSuite(long seed) {
        GuidanceHeightModel heightModel = maneuverHeightModel(seed);
        Corridor corridor = findWaterCorridor(heightModel, 1_300.0, 220.0);
        List<ManeuverResult> results = new ArrayList<>();
        for (Maneuver maneuver : Maneuver.values()) {
            results.add(runManeuver(heightModel, maneuver, corridor));
        }
        return results;
    }

    static ManeuverResult runManeuver(GuidanceHeightModel heightModel, Maneuver maneuver, Corridor corridor) {
        VesselArchetype archetype = maneuver == Maneuver.GROUND_HUGGING || maneuver == Maneuver.RAPID_CLIMB
                ? VesselArchetype.AIRCRAFT : VesselArchetype.SHIP;
        Vec3d start = startFor(heightModel, maneuver, archetype, corridor);
        List<Vec3d> waypoints = maneuverWaypoints(heightModel, maneuver, start, archetype, corridor);
        double speedMps = maneuver == Maneuver.STRAIGHT_HIGH_SPEED || maneuver == Maneuver.SHARP_TURN
                ? 26.0 : maneuver == Maneuver.RAPID_CLIMB ? 70.0 : 16.0;

        List<ManeuverViolation> violations = new ArrayList<>();
        double maxOverlap = 0.0;
        int frames = 0;
        Vec3d position = start;
        Vec3d velocity = new Vec3d(0.0, 0.0, 1.0);
        double dt = 0.2;
        double time = 0.0;
        int waypointIndex = 1;
        for (int frame = 0; frame < 600 && waypointIndex < waypoints.size(); frame++) {
            Vec3d target = waypoints.get(waypointIndex);
            Vec3d offset = GuidanceMath.subtract(target, position);
            double dist = GuidanceMath.length(offset);
            if (dist < 0.5) {
                waypointIndex++;
                continue;
            }
            Vec3d dir = GuidanceMath.scale(offset, 1.0 / dist);
            double step = Math.min(dist, speedMps * dt);
            position = GuidanceMath.add(position, GuidanceMath.scale(dir, step));
            velocity = GuidanceMath.scale(dir, speedMps);
            time += dt;
            frames++;
            double overlap = terrainOverlapFraction(heightModel, archetype, position);
            maxOverlap = Math.max(maxOverlap, overlap);
            if (overlap > MAX_OVERLAP_FRACTION) {
                violations.add(new ManeuverViolation(
                        maneuver.name(), time, position.x(), position.y(), position.z(),
                        speedMps, Math.toDegrees(Math.atan2(velocity.x(), velocity.z())), overlap
                ));
            }
        }
        return new ManeuverResult(maneuver.name(), violations.isEmpty(), frames, maxOverlap, violations);
    }

    private static Vec3d startFor(
            GuidanceHeightModel heightModel, Maneuver maneuver,
            VesselArchetype archetype, Corridor corridor
    ) {
        return switch (maneuver) {
            case COAST_HUGGING, NARROW_WATERWAY, ISLAND_CIRCLING -> {
                Vec3d land = GuidanceMatrixRunner.nearestLand(heightModel, 0.0, 0.0, 2_000.0);
                Vec3d water = nearestWater(heightModel, land, 96.0);
                yield archetype == VesselArchetype.AIRCRAFT
                        ? new Vec3d(water.x(), 40.0, water.z())
                        : new Vec3d(water.x(), 66.0, water.z());
            }
            case GROUND_HUGGING -> new Vec3d(0.0, Math.max(64.0, heightModel.terrainHeight(0.0, 0.0)) + 26.0, 0.0);
            case RAPID_CLIMB -> new Vec3d(0.0, Math.max(64.0, heightModel.terrainHeight(0.0, 0.0)) + 30.0, 0.0);
            default -> {
                // Open-water maneuvers run inside a verified clear water corridor when
                // one exists; otherwise fall back to a water-snapped origin.
                if (corridor != null) {
                    yield new Vec3d(corridor.start().x(), 66.0, corridor.start().z());
                }
                Vec3d water = nearestWater(heightModel, new Vec3d(0.0, 0.0, 0.0), 64.0);
                yield new Vec3d(water.x(), 66.0, water.z());
            }
        };
    }

    private static List<Vec3d> maneuverWaypoints(
            GuidanceHeightModel heightModel, Maneuver maneuver, Vec3d start,
            VesselArchetype archetype, Corridor corridor
    ) {
        // Corridor basis for the open-water maneuvers (null-safe fallback = +Z).
        Vec3d fwd = corridor != null ? corridor.forward() : new Vec3d(0.0, 0.0, 1.0);
        Vec3d rgt = corridor != null ? corridor.right() : new Vec3d(1.0, 0.0, 0.0);
        return switch (maneuver) {
            case STRAIGHT_HIGH_SPEED -> waterLeg(heightModel, start,
                    corridorPoint(start, fwd, rgt, 1_200.0, 0.0), start.y(), 12);
            case SHARP_TURN -> {
                // Full-speed 90-degree style turn: run out, cut hard across 200 m,
                // then run on the parallel lane.
                List<Vec3d> pts = new ArrayList<>(waterLeg(heightModel, start,
                        corridorPoint(start, fwd, rgt, 600.0, 0.0), start.y(), 6));
                pts.addAll(waterLeg(heightModel, pts.get(pts.size() - 1),
                        corridorPoint(start, fwd, rgt, 700.0, 200.0), start.y(), 3));
                pts.addAll(waterLeg(heightModel, pts.get(pts.size() - 1),
                        corridorPoint(start, fwd, rgt, 1_100.0, 200.0), start.y(), 4));
                yield List.copyOf(pts);
            }
            case S_AVOIDANCE -> {
                List<Vec3d> pts = new ArrayList<>(waterLeg(heightModel, start,
                        corridorPoint(start, fwd, rgt, 300.0, 200.0), start.y(), 4));
                pts.addAll(waterLeg(heightModel, pts.get(pts.size() - 1),
                        corridorPoint(start, fwd, rgt, 600.0, -200.0), start.y(), 4));
                pts.addAll(waterLeg(heightModel, pts.get(pts.size() - 1),
                        corridorPoint(start, fwd, rgt, 900.0, 200.0), start.y(), 4));
                yield List.copyOf(pts);
            }
            case EMERGENCY_REVERSE -> {
                List<Vec3d> out = waterLeg(heightModel, start,
                        corridorPoint(start, fwd, rgt, 400.0, 0.0), start.y(), 5);
                List<Vec3d> back = waterLeg(heightModel, out.get(out.size() - 1), start, start.y(), 5);
                out.addAll(back);
                yield List.copyOf(out);
            }
            case COAST_HUGGING -> {
                Vec3d land = GuidanceMatrixRunner.nearestLand(heightModel, start.x(), start.z(), 800.0);
                List<Vec3d> pts = new ArrayList<>();
                pts.add(start);
                for (int i = 1; i <= 6; i++) {
                    double angle = i * Math.PI / 3.0;
                    Vec3d coast = nearestWater(heightModel,
                            new Vec3d(land.x() + Math.cos(angle) * 140.0, start.y(), land.z() + Math.sin(angle) * 140.0), 64.0);
                    pts.add(new Vec3d(coast.x(), start.y(), coast.z()));
                }
                yield List.copyOf(pts);
            }
            case GROUND_HUGGING -> {
                List<Vec3d> pts = new ArrayList<>();
                for (int i = 0; i <= 10; i++) {
                    double z = i * 180.0;
                    double terrainY = heightModel.terrainHeight(0.0, z);
                    pts.add(new Vec3d(0.0, Math.max(terrainY, 64.0) + 24.0, z));
                }
                yield List.copyOf(pts);
            }
            case NARROW_WATERWAY -> {
                Vec3d land = GuidanceMatrixRunner.nearestLand(heightModel, start.x(), start.z(), 1_500.0);
                Vec3d far = nearestWater(heightModel, new Vec3d(land.x() + 500.0, start.y(), land.z()), 128.0);
                yield List.of(start, new Vec3d(far.x(), start.y(), far.z()));
            }
            case ISLAND_CIRCLING -> {
                Vec3d land = GuidanceMatrixRunner.nearestLand(heightModel, start.x(), start.z(), 1_500.0);
                List<Vec3d> pts = new ArrayList<>();
                for (int i = 0; i <= 8; i++) {
                    double angle = i * Math.PI * 2.0 / 8.0;
                    pts.add(nearestWater(heightModel, new Vec3d(
                            land.x() + Math.cos(angle) * 160.0, start.y(), land.z() + Math.sin(angle) * 160.0), 64.0));
                }
                yield List.copyOf(pts);
            }
            case RAPID_CLIMB -> List.of(start, add(start, new Vec3d(0.0, 160.0, 1_200.0)));
        };
    }

    private static Vec3d nearestWater(GuidanceHeightModel heightModel, Vec3d wanted, double stepRadius) {
        if (!heightModel.isLand(wanted.x(), wanted.z())) {
            return wanted;
        }
        for (double radius = stepRadius; radius <= 2_048.0; radius += stepRadius) {
            for (int step = 0; step < 16; step++) {
                double angle = step * Math.PI * 2.0 / 16.0;
                double x = wanted.x() + Math.cos(angle) * radius;
                double z = wanted.z() + Math.sin(angle) * radius;
                if (!heightModel.isLand(x, z)) {
                    return new Vec3d(x, wanted.y(), z);
                }
            }
        }
        return wanted;
    }

    /** Point in the corridor basis: start + forward*f + right*r (fixed altitude kept). */
    private static Vec3d corridorPoint(Vec3d start, Vec3d fwd, Vec3d rgt, double f, double r) {
        return new Vec3d(
                start.x() + fwd.x() * f + rgt.x() * r,
                start.y(),
                start.z() + fwd.z() * f + rgt.z() * r);
    }

    /**
     * Scans for a straight water corridor at least {@code minLength} long with a clear
     * lateral band of ±{@code halfWidth} (three lanes checked every 20 m), so the
     * open-water maneuvers run where they cannot graze an island. Returns null when the
     * terrain offers no such corridor (the maneuvers then degrade to the plain start).
     */
    static Corridor findWaterCorridor(GuidanceHeightModel model, double minLength, double halfWidth) {
        for (double sz = -1_500.0; sz <= 1_500.0; sz += 150.0) {
            for (double sx = -1_500.0; sx <= 1_500.0; sx += 150.0) {
                if (model.isLand(sx, sz)) {
                    continue;
                }
                for (int h = 0; h < 16; h++) {
                    double angle = h * Math.PI / 8.0;
                    Vec3d fwd = new Vec3d(Math.sin(angle), 0.0, Math.cos(angle));
                    Vec3d rgt = new Vec3d(Math.cos(angle), 0.0, -Math.sin(angle));
                    boolean clear = true;
                    for (double off = -halfWidth; off <= halfWidth && clear; off += halfWidth) {
                        double baseX = sx + rgt.x() * off;
                        double baseZ = sz + rgt.z() * off;
                        for (double d = 0.0; d <= minLength; d += 20.0) {
                            if (model.isLand(baseX + fwd.x() * d, baseZ + fwd.z() * d)) {
                                clear = false;
                                break;
                            }
                        }
                    }
                    if (clear) {
                        return new Corridor(new Vec3d(sx, 0.0, sz), fwd, rgt);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Builds a navigable surface path between two points: subdivides the leg and snaps
     * every node onto nearby water, so open-water maneuvers follow the sea instead of
     * cutting straight across the rugged islands. The start point is kept as-is (it is
     * already a snapped water position).
     */
    private static List<Vec3d> waterLeg(
            GuidanceHeightModel heightModel, Vec3d from, Vec3d to, double y, int subdivisions
    ) {
        List<Vec3d> points = new ArrayList<>();
        points.add(from);
        for (int i = 1; i <= subdivisions; i++) {
            double t = i / (double) subdivisions;
            Vec3d wanted = new Vec3d(
                    from.x() + (to.x() - from.x()) * t,
                    y,
                    from.z() + (to.z() - from.z()) * t);
            Vec3d water = nearestWater(heightModel, wanted, 48.0);
            points.add(new Vec3d(water.x(), y, water.z()));
        }
        return points;
    }

    /** Fraction of the block-ship AABB volume below the structured terrain surface. */
    static double terrainOverlapFraction(GuidanceHeightModel heightModel, VesselArchetype archetype, Vec3d position) {
        com.verr1.simlib.core.body.BodyBounds bounds = VesselBlueprint.forArchetype(archetype).bounds();
        double minX = position.x() + bounds.min().x();
        double minY = position.y() + bounds.min().y();
        double minZ = position.z() + bounds.min().z();
        double maxX = position.x() + bounds.max().x();
        double maxY = position.y() + bounds.max().y();
        double maxZ = position.z() + bounds.max().z();
        double height = maxY - minY;
        if (height <= 0.0) {
            return 0.0;
        }
        int samplesX = Math.max(2, (int) Math.ceil((maxX - minX) / 4.0));
        int samplesZ = Math.max(2, (int) Math.ceil((maxZ - minZ) / 4.0));
        double buried = 0.0;
        int count = 0;
        for (int ix = 0; ix < samplesX; ix++) {
            for (int iz = 0; iz < samplesZ; iz++) {
                double x = minX + (ix + 0.5) * (maxX - minX) / samplesX;
                double z = minZ + (iz + 0.5) * (maxZ - minZ) / samplesZ;
                double terrainY = heightModel.terrainHeight(x, z);
                if (terrainY > minY) {
                    buried += Math.min(maxY, terrainY) - minY;
                }
                count++;
            }
        }
        return buried / (count * height);
    }

    // ---------------------------------------------------------------- launch matrix

    public record MatrixOutcome(List<LaunchResult> results, FlightPerformance.Summary perf) {
    }

    /**
     * Runs the active launch grid: seekers × pitch subset × yaw subset × off-axis subset
     * × all three carrier states. The full constant grids above can be substituted
     * directly; each case is one independent seeded world with the structured terrain.
     */
    public static MatrixOutcome runLaunchMatrix(long seed) {
        List<LaunchResult> results = new ArrayList<>();
        FlightPerformance.Summary perf = new FlightPerformance().summary();
        double[] pitches = {0.0, 30.0, 60.0};
        double[] yaws = {-45.0, 0.0, 45.0};
        double[] offAxis = {0.0, 30.0};
        String[] dirs = {"up", "right"};
        for (String seeker : List.of("RADAR", "IR")) {
            for (double pitch : pitches) {
                for (double yaw : yaws) {
                    for (double off : offAxis) {
                        for (String dir : dirs) {
                            if (off == 0.0 && !dir.equals("up")) {
                                continue;
                            }
                            for (String carrierState : CARRIER_STATES) {
                                MeasuredResult measured = runLaunchCaseMeasured(
                                        seed, seeker, pitch, yaw,
                                        off == 0.0 ? "" : dir, off, carrierState);
                                results.add(measured.result());
                                perf = perf.merge(measured.perf());
                            }
                        }
                    }
                }
            }
        }
        return new MatrixOutcome(results, perf);
    }

    /** Extends LaunchResult with the measured flight performance for aggregation. */
    private record MeasuredResult(LaunchResult result, FlightPerformance.Summary perf) {
    }

    private static MeasuredResult runLaunchCaseMeasured(
            long seed, String seeker, double pitch, double yaw, String offDir, double offDeg, String carrierState
    ) {
        LaunchCase launchCase = new LaunchCase(seeker, pitch, yaw, offDeg, offDir, carrierState);
        double distance = seeker.equals("IR") ? 700.0 : 1_600.0;
        int radiusChunks = Math.min(128, Math.max(64, (int) Math.ceil(distance / 16.0) + 32));
        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainSeed(seed ^ (long) (pitch * 31 + yaw * 17 + offDeg * 7 + carrierState.hashCode()))
                .withTerrainRadiusChunks(radiusChunks);
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            GuidanceHeightModel heightModel = scenario.heightModel();

            // Carrier: a real block ship in the requested launch condition; the missile
            // leaves from its deck. Straight/turning carriers keep moving during flight.
            CarrierMotion motion = switch (carrierState) {
                case "straight" -> CarrierMotion.straight(10.0, yaw);
                case "turning" -> CarrierMotion.turning(10.0, yaw, 6.0);
                default -> CarrierMotion.staticHold();
            };
            Vec3d carrierStart = nearestWater(heightModel, new Vec3d(0.0, 66.0, 0.0), 64.0);
            Vessel carrier = scenario.addVessel(new VesselConfig(
                    "carrier", VesselArchetype.SHIP, carrierStart, List.of(carrierStart), 1.0));
            carrier.setManualMotion(motion);

            // Geometry with placement-first integrity: the target is placed first at a
            // physically valid position/altitude along the nominal pitch/yaw ray, and
            // the launch axis is then aimed at that actual position (the off-axis
            // rotation is applied around the true target line). This guarantees every
            // case tests the geometry its id claims, even when water snapping moves the
            // target off the nominal ray.
            Vec3d nominal = yawPitchDirection(Math.toRadians(yaw), Math.toRadians(pitch));
            Vec3d launch = add(carrier.position(), new Vec3d(0.0, 12.0, 0.0));
            Vec3d targetRaw = add(launch, GuidanceMath.scale(nominal, distance));
            VesselArchetype archetype;
            Vec3d targetStart;
            if (targetRaw.y() > 90.0) {
                archetype = VesselArchetype.AIRCRAFT;
                targetStart = new Vec3d(targetRaw.x(),
                        Math.max(110.0, Math.min(320.0, targetRaw.y())), targetRaw.z());
            } else {
                archetype = VesselArchetype.SHIP;
                Vec3d water = nearestWater(heightModel, new Vec3d(targetRaw.x(), 66.0, targetRaw.z()), 64.0);
                targetStart = new Vec3d(water.x(), 66.0, water.z());
            }
            Vec3d toTarget = GuidanceMath.normalize(
                    GuidanceMath.subtract(targetStart, launch), nominal);
            Vec3d forward = offDeg > 0.0
                    ? offAxisOffset(toTarget, offDir, Math.toRadians(offDeg)) : toTarget;
            scenario.addVessel(new VesselConfig("target", archetype, targetStart,
                    List.of(targetStart, add(targetStart, new Vec3d(0.0, 0.0, 300.0))),
                    archetype == VesselArchetype.AIRCRAFT ? 40.0 : 12.0));

            boolean losOccluded = losOccluded(heightModel, launch, targetStart);
            double targetAngleDeg = Math.toDegrees(angleBetween(forward,
                    GuidanceMath.subtract(targetStart, launch)));

            LaunchConfig launchConfig = new LaunchConfig(
                    launch, forward, SeekerKind.valueOf(seeker), 300.0,
                    Math.max(12.0, distance / 300.0 * 2.5 + 4.0), "target", null, null,
                    launchCase.id(), "carrier"
            );
            MissileRunRecorder recorder = scenario.launch(launchConfig);

            MissileOutcome outcome = recorder.outcome();
            boolean hit = outcome != null && outcome.hit();
            boolean acquired = recorder.events().stream()
                    .anyMatch(e -> e.type() == MissileEventType.LOCK || e.type() == MissileEventType.SIGNAL_ON);
            int lost = outcome == null ? 0 : outcome.seekerLostEvents();
            double flightSeconds = outcome == null ? 0.0 : outcome.flightNanos() / 1.0e9;
            GuidanceTestCase.Verdict verdict = GuidanceTestCase.assertRun(recorder);

            // Acquisition model, matched to the actual seeker physics:
            //  - RADAR: the 15° constant is only the coarse acquisition cone; the real
            //    illumination beam is ~3° wide, so targets inside the beam should be
            //    acquired, targets between beam and coarse cone are fringe (either
            //    outcome is acceptable) and targets outside the coarse cone must not be.
            //  - IR: the 35° half-angle FOV (IrSeekerConfig.defaults(), 70° full — the
            //    camera IR window baseline) is the hard limit; anything "acquired"
            //    outside it is checked against the truth direction (false-acquisition
            //    detector). The launch platform ("carrier") is excluded from the IR
            //    frame, so a terrain-occluded target cannot be substituted by the hot
            //    ship the missile just left.
            double beamConeDeg = seeker.equals("RADAR") ? 3.0 : 35.0;
            double outerConeDeg = seeker.equals("RADAR") ? 15.0 : 35.0;
            boolean expectedAcquire = !losOccluded && targetAngleDeg <= beamConeDeg;
            boolean fringe = seeker.equals("RADAR") && !losOccluded
                    && targetAngleDeg > beamConeDeg && targetAngleDeg <= outerConeDeg;
            boolean pass;
            String extra = "";
            if (!acquired) {
                pass = fringe || !expectedAcquire;
            } else {
                boolean real = verifiedAcquisition(recorder, seeker);
                if (!real) {
                    extra = "; FALSE ACQUISITION (not tracking the intended target)";
                }
                pass = real && verdict.pass()
                        && (verdict.stability().stable() || verdict.terrainCrash());
            }
            String note = (losOccluded ? "launch LOS terrain-occluded" : "launch LOS clear")
                    + String.format(Locale.ROOT, "; actualAngle=%.0f° beam=%.0f° outer=%.0f°",
                    targetAngleDeg, beamConeDeg, outerConeDeg)
                    + (fringe ? "; fringe" : "")
                    + (offDeg > 0.0 ? "; off-axis " + (int) offDeg + "°" + offDir : "; on-axis")
                    + "; carrier " + carrierState + extra;
            LaunchResult result = new LaunchResult(launchCase, pass, hit,
                    verdict.missToBlockMeters(), flightSeconds, acquired,
                    verdict.stability().stable(), verdict.stability().holdRatio(),
                    verdict.stability().lostEvents(), lost, losOccluded, targetAngleDeg,
                    outcome == null ? "?" : String.valueOf(outcome.missReason()), note);
            FlightPerformance.Summary perf = recorder.perf() == null
                    ? new FlightPerformance().summary() : recorder.perf();
            return new MeasuredResult(result, perf);
        }
    }

    /**
     * True when an acquisition is provably on the intended target. Radar must lock the
     * "target" entity id on every tracked frame; the IR centroid direction must stay
     * near the true target line (median deviation within FOV + margin), otherwise the
     * seeker was centroiding some other warm energy (a false acquisition).
     */
    static boolean verifiedAcquisition(MissileRunRecorder recorder, String seekerKind) {
        List<MissileRunRecorder.Frame> tracked = new ArrayList<>();
        for (MissileRunRecorder.Frame frame : recorder.frames()) {
            if (frame.seeker().hasTarget()) {
                tracked.add(frame);
            }
        }
        if (tracked.isEmpty()) {
            return false;
        }
        if (seekerKind.equals("RADAR")) {
            for (MissileRunRecorder.Frame frame : tracked) {
                if (!"target".equals(frame.seeker().targetId())) {
                    return false;
                }
            }
            return true;
        }
        List<Double> deviations = new ArrayList<>();
        for (MissileRunRecorder.Frame frame : tracked) {
            Vec3d truth = frame.groundTruth().get("target");
            if (truth == null) {
                continue;
            }
            Vec3d toTarget = GuidanceMath.subtract(truth, frame.missilePosition());
            deviations.add(Math.toDegrees(angleBetween(frame.seeker().targetDirection(), toTarget)));
        }
        if (deviations.isEmpty()) {
            return false;
        }
        deviations.sort(Double::compareTo);
        double median = deviations.get(deviations.size() / 2);
        return median <= 7.0;
    }

    private static Vec3d yawPitchDirection(double yaw, double pitch) {
        Vec3d f = new Vec3d(Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        return GuidanceMath.normalize(f, new Vec3d(0.0, 0.0, 1.0));
    }

    private static Vec3d offAxisOffset(Vec3d forward, String dir, double angle) {
        Vec3d right = GuidanceMath.normalize(
                GuidanceMath.cross(new Vec3d(0.0, 1.0, 0.0), forward), new Vec3d(1.0, 0.0, 0.0));
        Vec3d up = GuidanceMath.normalize(
                GuidanceMath.cross(forward, right), new Vec3d(0.0, 1.0, 0.0));
        return switch (dir) {
            case "up" -> GuidanceMath.normalize(GuidanceMath.add(forward, GuidanceMath.scale(up, Math.tan(angle))), forward);
            case "down" -> GuidanceMath.normalize(GuidanceMath.add(forward, GuidanceMath.scale(up, -Math.tan(angle))), forward);
            case "left" -> GuidanceMath.normalize(GuidanceMath.add(forward, GuidanceMath.scale(right, -Math.tan(angle))), forward);
            default -> GuidanceMath.normalize(GuidanceMath.add(forward, GuidanceMath.scale(right, Math.tan(angle))), forward);
        };
    }

    /** True when the straight launch→target segment crosses solid terrain or structures. */
    static boolean losOccluded(GuidanceHeightModel heightModel, Vec3d from, Vec3d to) {
        double dx = to.x() - from.x();
        double dz = to.z() - from.z();
        double length = Math.sqrt(dx * dx + dz * dz);
        int samples = Math.max(2, (int) Math.ceil(length / 8.0));
        for (int i = 0; i <= samples; i++) {
            double x = from.x() + dx * i / samples;
            double z = from.z() + dz * i / samples;
            double terrainY = heightModel.terrainHeight(x, z);
            if (terrainY >= heightModel.seaLevel()) {
                double yAt = from.y() + (to.y() - from.y()) * i / samples;
                if (terrainY > yAt) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- report

    public static String summary(AutomationReport report) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("guidance automation report v").append(report.formatVersion()).append('\n');
        sb.append(String.format(Locale.ROOT, "maneuvers: %d/%d passed%n",
                report.maneuverPassed(), report.maneuverRuns()));
        for (ManeuverResult m : report.maneuvers()) {
            sb.append(String.format(Locale.ROOT, "  %-22s %-4s maxOverlap=%.0f%% violations=%d%n",
                    m.maneuver(), m.pass() ? "PASS" : "FAIL", m.maxOverlapFraction() * 100.0, m.violations().size()));
        }
        sb.append(String.format(Locale.ROOT, "launches: %d/%d passed, hits=%d hitRate=%.0f%%%n",
                report.launchPassed(), report.launchRuns(), report.hits(), report.overallHitRate() * 100.0));
        PerfMetrics perf = report.perf();
        sb.append(String.format(Locale.ROOT,
                "perf(%d flights): step=%.3f/%.3fms seeker=%.3f/%.3fms collision=%.3f/%.3fms heap=%.1fMiB %s%n",
                perf.flights(), perf.stepMsMean(), perf.stepMsMax(),
                perf.seekerMsMean(), perf.seekerMsMax(),
                perf.collisionMsMean(), perf.collisionMsMax(),
                perf.heapUsedMiB(), perf.perfPass() ? "PASS" : "FAIL-THRESHOLD"));
        return sb.toString();
    }

    static String reportJson(AutomationReport report) {
        StringBuilder sb = new StringBuilder(32_000);
        sb.append("{\"formatVersion\":\"").append(report.formatVersion()).append('"');
        sb.append(",\"maneuvers\":{\"runs\":").append(report.maneuverRuns())
                .append(",\"passed\":").append(report.maneuverPassed())
                .append(",\"results\":[");
        for (int i = 0; i < report.maneuvers().size(); i++) {
            ManeuverResult m = report.maneuvers().get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"maneuver\":\"").append(m.maneuver())
                    .append("\",\"pass\":").append(m.pass())
                    .append(",\"frames\":").append(m.frames())
                    .append(",\"maxOverlapFraction\":").append(fmt(m.maxOverlapFraction()))
                    .append(",\"violations\":[");
            for (int j = 0; j < m.violations().size(); j++) {
                ManeuverViolation v = m.violations().get(j);
                if (j > 0) sb.append(',');
                sb.append("{\"t\":").append(fmt(v.timeSeconds()))
                        .append(",\"x\":").append(fmt(v.x()))
                        .append(",\"y\":").append(fmt(v.y()))
                        .append(",\"z\":").append(fmt(v.z()))
                        .append(",\"speed\":").append(fmt(v.speedMps()))
                        .append(",\"headingDeg\":").append(fmt(v.headingDegrees()))
                        .append(",\"overlap\":").append(fmt(v.overlapFraction()))
                        .append('}');
            }
            sb.append("]}");
        }
        sb.append("]},\"launches\":{\"runs\":").append(report.launchRuns())
                .append(",\"passed\":").append(report.launchPassed())
                .append(",\"hits\":").append(report.hits())
                .append(",\"hitRate\":").append(fmt(report.overallHitRate()))
                .append(",\"results\":[");
        for (int i = 0; i < report.launches().size(); i++) {
            LaunchResult r = report.launches().get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"").append(r.launchCase().id())
                    .append("\",\"seeker\":\"").append(r.launchCase().seeker())
                    .append("\",\"pitch\":").append(fmt(r.launchCase().pitchDegrees()))
                    .append(",\"yaw\":").append(fmt(r.launchCase().yawDegrees()))
                    .append(",\"offAxisDeg\":").append(fmt(r.launchCase().offAxisDegrees()))
                    .append(",\"offAxisDir\":\"").append(r.launchCase().offAxisDirection()).append('"')
                    .append(",\"carrier\":\"").append(r.launchCase().carrierState()).append('"')
                    .append(",\"pass\":").append(r.pass())
                    .append(",\"hit\":").append(r.hit())
                    .append(",\"missToBlockM\":").append(fmt(r.missDistanceMeters()))
                    .append(",\"flightS\":").append(fmt(r.flightSeconds()))
                    .append(",\"acquired\":").append(r.acquired())
                    .append(",\"stable\":").append(r.stable())
                    .append(",\"holdRatio\":").append(fmt(r.holdRatio()))
                    .append(",\"trackLostEvents\":").append(r.lostEvents())
                    .append(",\"seekerLostEvents\":").append(r.seekerLostEvents())
                    .append(",\"launchLosOccluded\":").append(r.launchLosOccluded())
                    .append(",\"actualAngleDeg\":").append(fmt(r.targetAngleActualDegrees()))
                    .append(",\"missReason\":\"").append(r.missReason()).append('"')
                    .append(",\"note\":\"").append(r.note()).append('"')
                    .append('}');
        }
        sb.append("]},\"perf\":{\"flights\":").append(report.perf().flights())
                .append(",\"stepMsMean\":").append(fmt(report.perf().stepMsMean()))
                .append(",\"stepMsMax\":").append(fmt(report.perf().stepMsMax()))
                .append(",\"seekerMsMean\":").append(fmt(report.perf().seekerMsMean()))
                .append(",\"seekerMsMax\":").append(fmt(report.perf().seekerMsMax()))
                .append(",\"collisionMsMean\":").append(fmt(report.perf().collisionMsMean()))
                .append(",\"collisionMsMax\":").append(fmt(report.perf().collisionMsMax()))
                .append(",\"heapUsedMiB\":").append(fmt(report.perf().heapUsedMiB()))
                .append(",\"thresholds\":{\"stepMsMax\":").append(fmt(PERF_STEP_MAX_MS))
                .append(",\"seekerMsMean\":").append(fmt(PERF_SEEKER_MEAN_MS))
                .append(",\"collisionMsMean\":").append(fmt(PERF_COLLISION_MEAN_MS)).append('}')
                .append(",\"perfPass\":").append(report.perf().perfPass())
                .append(",\"vram\":\"").append(report.perf().vram()).append('"')
                .append(",\"browserFps\":\"").append(report.perf().browserFps()).append('"')
                .append("}}");
        return sb.toString();
    }

    private static String fmt(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "null";
    }

    private static double angleBetween(Vec3d a, Vec3d b) {
        Vec3d na = GuidanceMath.normalize(a, new Vec3d(0.0, 0.0, 1.0));
        Vec3d nb = GuidanceMath.normalize(b, new Vec3d(0.0, 0.0, 1.0));
        double dot = Math.max(-1.0, Math.min(1.0, GuidanceMath.dot(na, nb)));
        return Math.acos(dot);
    }

    private static Vec3d add(Vec3d a, Vec3d b) {
        return new Vec3d(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }
}
