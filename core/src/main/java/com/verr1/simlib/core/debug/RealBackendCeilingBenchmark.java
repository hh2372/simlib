package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.debug.guidance.GuidanceRangeConfig;
import com.verr1.simlib.core.debug.guidance.GuidanceRangeScenario;
import com.verr1.simlib.core.debug.guidance.VesselArchetype;
import com.verr1.simlib.core.debug.guidance.VesselConfig;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.infrared.IrRayDiagnostics;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.sensor.SensorFrameBatchResult;
import com.verr1.simlib.core.world.LodWorld;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Real-backend ceiling benchmark: full noise terrain (bridge + port structures) with
 * VesselBlueprint block ships (real VS-style exposed faces) and a swept number of IR
 * seekers running at full frame rate through the production batch entry
 * {@code LodWorld.querySensorFrame}. This is the "game backend minus Minecraft" load:
 * real terrain index, real ship faces, real capture-time pose updates.
 *
 * <p>Sweeps seeker counts, reports per-frame wall clock, index rebuild and IR segment
 * times, and the 20 Hz (50 ms) budget verdict per stage. Vessels move and are re-posed
 * every frame, exactly like the live guidance driver does.</p>
 */
public final class RealBackendCeilingBenchmark {
    private static final String WORLD_ID = "ceiling-real";

    private RealBackendCeilingBenchmark() {
    }

    public static void main(String[] args) {
        int vessels = intArg(args, "vessels", 10);
        int[] seekerCounts = java.util.Arrays.stream(
                        stringArg(args, "seekerCounts", "25,50,100,150,200").split(","))
                .mapToInt(value -> Integer.parseInt(value.trim())).toArray();
        if (seekerCounts.length == 0 || java.util.Arrays.stream(seekerCounts).anyMatch(value -> value <= 0)) {
            throw new IllegalArgumentException("seekerCounts must contain positive counts");
        }
        int frames = intArg(args, "frames", 40);
        int warmup = intArg(args, "warmup", 5);
        int radiusChunks = intArg(args, "radiusChunks", 128);
        double maxRange = doubleArg(args, "maxRange", 4800.0);
        double fovDegrees = doubleArg(args, "fovDegrees", 70.0);
        int width = intArg(args, "width", 16);
        int height = intArg(args, "height", 16);
        String archetypeArg = stringArg(args, "archetype", "mixed");
        String seedArg = stringArg(args, "terrainSeed", "random");
        String worldIdArg = stringArg(args, "worldId", "ceiling-real");
        // When set, terrain is loaded from the on-disk .slor bake of this world instead of
        // being generated in memory (the GuidanceWorldBake task writes it); the bake must
        // exist with the same worldId (seed only matters for placement randomness here).
        String loadFromDiskArg = stringArg(args, "loadFromDisk", "");
        // When true, the terrain chunk working set is evicted after loading (height field
        // stays; in-memory-only chunks are persisted first), measuring the compacted
        // steady state.
        boolean compactAfterLoad = Boolean.parseBoolean(stringArg(args, "compactAfterLoad", "false"));
        long terrainSeed = seedArg.equals("random")
                ? System.nanoTime() & 0x7FFFFFFFFFFFFFFFL
                : Long.parseLong(seedArg);
        boolean loadFromDisk = !loadFromDiskArg.isBlank();

        System.out.println("Simlib real-backend ceiling benchmark");
        System.out.println("vessels=" + vessels + " radiusChunks=" + radiusChunks
                + " frame=" + width + "x" + height + " fov=" + fovDegrees
                + " maxRange=" + maxRange + " frames=" + frames
                + " archetype=" + archetypeArg
                + " terrainSeed=" + terrainSeed
                + " loadFromDisk=" + (loadFromDisk ? loadFromDiskArg : "no")
                + " rayDiagnostics=" + IrRayDiagnostics.enabled()
                + " parallel=" + com.verr1.simlib.core.world.LodParallelism.summary());

        GuidanceRangeConfig config = GuidanceRangeConfig.defaults()
                .withTerrainRadiusChunks(radiusChunks)
                .withDtSeconds(0.05)
                .withWorldId(loadFromDisk ? loadFromDiskArg : worldIdArg)
                .withTerrainSeed(terrainSeed)
                .withTerrainRoot(java.nio.file.Path.of(
                        stringArg(args, "terrainRoot", ".tmp/simlib-lod/terrain")));
        try (GuidanceRangeScenario scenario = GuidanceRangeScenario.create(config)) {
            Runtime rt = Runtime.getRuntime();
            if (loadFromDisk) {
                long loadStart = System.nanoTime();
                int loaded = scenario.loadTerrainFromStore();
                System.out.printf(Locale.ROOT,
                        "DISK_LOAD chunks=%d ms=%.0f usedMiB=%.0f committedMiB=%.0f%n",
                        loaded, (System.nanoTime() - loadStart) / 1_000_000.0,
                        (rt.totalMemory() - rt.freeMemory()) / 1048576.0,
                        rt.totalMemory() / 1048576.0);
            } else {
                scenario.buildTerrain();
            }
            if (compactAfterLoad) {
                long compactStart = System.nanoTime();
                LodWorld.TerrainCompactResult compact = scenario.world()
                        .compactTerrainMemory(scenario.engine().terrainStore());
                // The evicted working set is garbage; settle once so the printed number is
                // the real compacted steady state (pre-GC "used" would still count it).
                System.gc();
                System.out.printf(Locale.ROOT,
                        "COMPACT evicted=%d persisted=%d ms=%.0f usedMiBAfterGc=%.0f committedMiB=%.0f%n",
                        compact.evictedChunks(), compact.persistedChunks(),
                        (System.nanoTime() - compactStart) / 1_000_000.0,
                        (rt.totalMemory() - rt.freeMemory()) / 1048576.0,
                        rt.totalMemory() / 1048576.0);
            }
            System.out.printf(Locale.ROOT,
                    "MEMORY after terrain: used=%.0f MiB committed=%.0f MiB max=%.0f MiB%n",
                    (rt.totalMemory() - rt.freeMemory()) / 1048576.0,
                    rt.totalMemory() / 1048576.0,
                    rt.maxMemory() / 1048576.0);
            LodWorld world = scenario.world();

            // A fleet of real blueprint vessels spread over the water, mixed archetypes.
            java.util.Random placement = new java.util.Random(terrainSeed ^ 0x9E3779B97F4A7C15L);
            List<String> vesselIds = new ArrayList<>(vessels);
            List<Vec3d> vesselStarts = new ArrayList<>(vessels);
            for (int i = 0; i < vessels; i++) {
                VesselArchetype archetype = switch (archetypeArg) {
                    case "tank" -> VesselArchetype.TANK;
                    case "ship" -> VesselArchetype.SHIP;
                    case "aircraft" -> VesselArchetype.AIRCRAFT;
                    default -> i % 3 == 0 ? VesselArchetype.AIRCRAFT
                            : i % 3 == 1 ? VesselArchetype.SHIP : VesselArchetype.TANK;
                };
                // Random placement across the terrain radius (water for ships/tanks,
                // altitude for aircraft), mirroring a real engagement spread.
                double spread = Math.min(radiusChunks * 16.0 * 0.6, 3000.0);
                double x = (placement.nextDouble() * 2.0 - 1.0) * spread;
                double z = (placement.nextDouble() * 2.0 - 1.0) * spread;
                Vec3d start = new Vec3d(x, archetypeAirY(archetype, x, z), z);
                Vec3d waypoint = new Vec3d(
                        x + (placement.nextDouble() * 2.0 - 1.0) * 1200.0,
                        start.y(),
                        z + (placement.nextDouble() * 2.0 - 1.0) * 1200.0);
                String id = "fleet-" + i;
                scenario.addVessel(new VesselConfig(
                        id, archetype, start,
                        List.of(start, waypoint, new Vec3d(
                                x - 400.0 + placement.nextDouble() * 800.0, start.y(),
                                z + 200.0 + placement.nextDouble() * 400.0)),
                        archetype == VesselArchetype.AIRCRAFT ? 80.0
                                : archetype == VesselArchetype.TANK ? 12.0 : 20.0,
                        com.verr1.simlib.core.radar.TargetFaction.HOSTILE
                ));
                vesselIds.add(id);
                vesselStarts.add(start);
            }

            // Seekers ring the fleet at realistic engagement ranges, looking inward.
            double ringRadius = 1800.0;
            for (int count : seekerCounts) {
                List<IrSeekerFrameQuery> queries = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    double angle = (i * 2.0 * Math.PI) / count;
                    Vec3d origin = new Vec3d(
                            Math.cos(angle) * ringRadius,
                            120.0 + (i % 4) * 30.0,
                            Math.sin(angle) * ringRadius
                    );
                    Vec3d forward = new Vec3d(-origin.x(), -0.05, -origin.z());
                    queries.add(new IrSeekerFrameQuery(
                            "seeker-" + i,
                            origin,
                            forward,
                            new Vec3d(0.0, 1.0, 0.0),
                            Math.toRadians(fovDegrees * 0.5),
                            maxRange,
                            width,
                            height,
                            16, 16, width * height,
                            null, 0.5
                    ));
                }
                // Warmup with real poses ticking.
                for (int f = 0; f < warmup; f++) {
                    scenario.tick();
                    world.querySensorFrame(List.of(), queries);
                }
                IrRayDiagnostics.reset();
                long[] frameNanos = new long[frames];
                long[] indexNanos = new long[frames];
                long[] irNanos = new long[frames];
                double totalRadiance = 0.0;
                long totalTargets = 0L;
                for (int f = 0; f < frames; f++) {
                    scenario.tick();
                    long start = System.nanoTime();
                    SensorFrameBatchResult result = world.querySensorFrame(List.of(), queries);
                    frameNanos[f] = System.nanoTime() - start;
                    indexNanos[f] = result.timing().indexBuildNanos();
                    irNanos[f] = result.timing().infraredNanos();
                    for (IrSeekerFrameResult r : result.infraredResults()) {
                        totalRadiance += r.totalRadiance();
                        totalTargets += r.targetsConsidered();
                    }
                }
                Stats stats = Stats.from(frameNanos);
                Stats index = Stats.from(indexNanos);
                Stats ir = Stats.from(irNanos);
                System.out.printf(Locale.ROOT,
                        "seekers=%d avgTargets=%.1f frameMs avg=%.3f p50=%.3f p95=%.3f | "
                                + "indexMs avg=%.3f | irMs avg=%.3f | radiance=%.3f | "
                                + "usedMiB=%.0f | budget50=%s%n",
                        count,
                        totalTargets / (double) (count * frames),
                        stats.avgMs, stats.p50Ms, stats.p95Ms,
                        index.avgMs, ir.avgMs, totalRadiance,
                        (rt.totalMemory() - rt.freeMemory()) / 1048576.0,
                        stats.p95Ms <= 50.0 ? "PASS" : "MISS");
                if (IrRayDiagnostics.enabled()) {
                    printRayDiagnostics(count, IrRayDiagnostics.snapshot());
                }
            }
        } finally {
            com.verr1.simlib.core.world.LodParallelism.shutdown();
        }
    }

    private static void printRayDiagnostics(int seekers, IrRayDiagnostics.Summary summary) {
        System.out.printf(Locale.ROOT,
                "IR_RAY_SUMMARY seekers=%d logicalRays=%d attempts=%d initialMisses=%d "
                        + "finalMisses=%d finalMissPct=%.3f proxyHitToMiss=%d missTimePct=%.3f "
                        + "summedTraceMs=%.3f%n",
                seekers, summary.rays(), summary.attempts(), summary.initialMisses(),
                summary.finalMiss().rays(), summary.finalMissPercent(), summary.proxyHitToMiss(),
                summary.finalMissTimePercent(),
                (summary.finalMiss().nanos() + summary.finalHit().nanos()) / 1_000_000.0);
        printRayCategory(seekers, "final-miss", summary.finalMiss());
        printRayCategory(seekers, "final-hit", summary.finalHit());
        printRayCategory(seekers, "upward-miss", summary.upwardMiss());
        printRayCategory(seekers, "horizontal-or-downward-miss", summary.otherMiss());
    }

    private static void printRayCategory(int seekers, String name, IrRayDiagnostics.Category category) {
        System.out.printf(Locale.ROOT,
                "IR_RAY_CATEGORY seekers=%d category=%s rays=%d meanUs=%.3f "
                        + "summedTraceMs=%.3f meanSegmentMetres=%.1f%n",
                seekers, name, category.rays(), category.averageMicros(),
                category.nanos() / 1_000_000.0, category.averageSegmentMetres());
    }

    private static double archetypeAirY(VesselArchetype archetype, double x, double z) {
        return archetype == VesselArchetype.AIRCRAFT ? 400.0 : 90.0;
    }

    private static int intArg(String[] args, String name, int fallback) {
        for (String arg : args) {
            if (arg.startsWith("--" + name + "=")) {
                return Integer.parseInt(arg.substring(name.length() + 3));
            }
        }
        return fallback;
    }

    private static double doubleArg(String[] args, String name, double fallback) {
        for (String arg : args) {
            if (arg.startsWith("--" + name + "=")) {
                return Double.parseDouble(arg.substring(name.length() + 3));
            }
        }
        return fallback;
    }

    private static String stringArg(String[] args, String name, String fallback) {
        for (String arg : args) {
            if (arg.startsWith("--" + name + "=")) {
                return arg.substring(name.length() + 3);
            }
        }
        return fallback;
    }

    private record Stats(double avgMs, double p50Ms, double p95Ms) {
        static Stats from(long[] nanos) {
            long[] sorted = nanos.clone();
            java.util.Arrays.sort(sorted);
            long total = 0L;
            for (long n : sorted) {
                total += n;
            }
            return new Stats(
                    total / (double) sorted.length / 1_000_000.0,
                    sorted[sorted.length / 2] / 1_000_000.0,
                    sorted[(int) Math.ceil(sorted.length * 0.95) - 1] / 1_000_000.0
            );
        }
    }
}
