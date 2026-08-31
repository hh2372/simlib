package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MissileSalvoStressBenchmark {
    private static final String WORLD_ID = "missile-salvo";

    private MissileSalvoStressBenchmark() {
    }

    public static void main(String[] args) {
        Config config = Config.parse(args);
        LodParallelism.configure(config.parallel(), config.parallelWorkers());
        Scenario scenario = Scenario.build(config);

        System.out.println("Simlib missile salvo stress benchmark");
        System.out.println(config.summary());
        System.out.println("aircraft=" + scenario.aircraftCount
                + " missiles=" + scenario.queries.size()
                + " aircraftSize=" + format(config.aircraftSizeX) + "x" + format(config.aircraftSizeY) + "x" + format(config.aircraftSizeZ)
                + " teamSeparation=" + format(config.teamSeparation)
                + " frame=" + config.width + "x" + config.height
                + " targetFrameBudgetMs=" + format(config.budgetMs)
                + " parallel=" + LodParallelism.summary());

        for (int i = 0; i < config.warmupFrames; i++) {
            runFrame(scenario.world, scenario.queries);
        }

        long[] frameNanos = new long[config.frames];
        long totalTargets = 0L;
        long totalSamples = 0L;
        long totalRays = 0L;
        double totalRadiance = 0.0;
        long started = System.nanoTime();
        for (int frame = 0; frame < config.frames; frame++) {
            FrameResult result = runFrame(scenario.world, scenario.queries);
            frameNanos[frame] = result.nanos;
            totalTargets += result.targets;
            totalSamples += result.samples;
            totalRays += result.rays;
            totalRadiance += result.radiance;
        }
        long elapsed = System.nanoTime() - started;
        long queryCount = (long) scenario.queries.size() * config.frames;
        Stats stats = Stats.from(frameNanos);
        double queriesPerSecond = queryCount / (elapsed / 1_000_000_000.0);
        double requiredQueriesPerSecond = scenario.queries.size() * (1000.0 / config.budgetMs);

        System.out.println();
        System.out.println("results");
        System.out.println("totalFrames=" + config.frames
                + " totalQueries=" + queryCount
                + " avgTargetsPerQuery=" + format(totalTargets / (double) Math.max(1L, queryCount))
                + " avgSamplesPerQuery=" + format(totalSamples / (double) Math.max(1L, queryCount))
                + " avgRaysPerQuery=" + format(totalRays / (double) Math.max(1L, queryCount))
                + " totalRadiance=" + format(totalRadiance));
        System.out.println("frameMs avg=" + format(stats.avgMs)
                + " p50=" + format(stats.p50Ms)
                + " p95=" + format(stats.p95Ms)
                + " max=" + format(stats.maxMs));
        System.out.println("queriesPerSecond actual=" + format(queriesPerSecond)
                + " required=" + format(requiredQueriesPerSecond)
                + " headroom=" + format(config.budgetMs / stats.p95Ms) + "x");
        System.out.println("tickSync=" + (stats.p95Ms <= config.budgetMs ? "PASS" : "MISS"));
        LodParallelism.shutdown();
    }

    private static FrameResult runFrame(LodWorld world, List<IrSeekerFrameQuery> queries) {
        long started = System.nanoTime();
        List<IrSeekerFrameResult> results = world.queryIrSeekerFrames(queries);
        long targets = 0L;
        long samples = 0L;
        long rays = 0L;
        double radiance = 0.0;
        for (IrSeekerFrameResult result : results) {
            targets += result.targetsConsidered();
            samples += result.samplesProjected();
            rays += result.occlusionRaysUsed();
            radiance += result.totalRadiance();
        }
        return new FrameResult(System.nanoTime() - started, targets, samples, rays, radiance);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private record FrameResult(long nanos, long targets, long samples, long rays, double radiance) {
    }

    private record Scenario(LodWorld world, int aircraftCount, List<IrSeekerFrameQuery> queries) {
        static Scenario build(Config config) {
            LodWorld world = new LodWorld(WORLD_ID, 4.0, () -> {});
            BodyBounds aircraftBounds = new BodyBounds(
                    new Vec3d(-config.aircraftSizeX * 0.5, -config.aircraftSizeY * 0.5, -config.aircraftSizeZ * 0.5),
                    new Vec3d(config.aircraftSizeX * 0.5, config.aircraftSizeY * 0.5, config.aircraftSizeZ * 0.5)
            );
            List<ExposedGridFace> faces = thermalFaces(aircraftBounds, config.patchResolution);
            List<Aircraft> aircraft = new ArrayList<>(config.playersPerTeam * 2);
            addTeam(world, aircraft, "blue", -config.teamSeparation * 0.5, 1.0, config, aircraftBounds, faces);
            addTeam(world, aircraft, "red", config.teamSeparation * 0.5, -1.0, config, aircraftBounds, faces);
            List<IrSeekerFrameQuery> queries = new ArrayList<>(aircraft.size() * config.missilesPerPlayer);
            for (Aircraft launcher : aircraft) {
                for (int missile = 0; missile < config.missilesPerPlayer; missile++) {
                    Vec3d origin = new Vec3d(
                            launcher.position.x() + launcher.forward.x() * (80.0 + missile * 4.0),
                            launcher.position.y() - 6.0 + (missile % 2) * 3.0,
                            launcher.position.z() + (missile - (config.missilesPerPlayer - 1) * 0.5) * 3.0
                    );
                    queries.add(new IrSeekerFrameQuery(
                            launcher.id + ":m" + missile,
                            origin,
                            launcher.forward,
                            new Vec3d(0.0, 1.0, 0.0),
                            Math.toRadians(config.fovDegrees * 0.5),
                            config.maxRange,
                            config.width,
                            config.height,
                            config.maxTargets,
                            config.maxSamplesPerTarget,
                            config.maxOcclusionRays,
                            launcher.id,
                            config.opaqueThreshold
                    ));
                }
            }
            world.queryIrSeekerFrame(queries.get(0));
            return new Scenario(world, aircraft.size(), List.copyOf(queries));
        }

        private static void addTeam(
                LodWorld world,
                List<Aircraft> aircraft,
                String team,
                double x,
                double forwardX,
                Config config,
                BodyBounds bounds,
                List<ExposedGridFace> faces
        ) {
            int columns = 6;
            double lateralSpacing = 240.0;
            double rowSpacing = 180.0;
            for (int i = 0; i < config.playersPerTeam; i++) {
                int col = i % columns;
                int row = i / columns;
                double z = (col - (columns - 1) * 0.5) * lateralSpacing;
                double y = 1500.0 + (row - 1.5) * rowSpacing;
                String id = team + "-" + i;
                Vec3d position = new Vec3d(x, y, z);
                Vec3d forward = new Vec3d(forwardX, 0.0, 0.0);
                world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(id, bounds, faces, config.patchResolution));
                world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(
                        id,
                        position,
                        yawMatrix(forwardX > 0.0 ? Math.PI * 0.5 : -Math.PI * 0.5)
                ));
                aircraft.add(new Aircraft(id, position, forward));
            }
        }

        private static List<ExposedGridFace> thermalFaces(BodyBounds bodyBounds, int patchResolution) {
            List<ExposedGridFace> faces = new ArrayList<>(patchResolution * patchResolution * 6);
            for (SensorFace face : SensorFace.values()) {
                for (int v = 0; v < patchResolution; v++) {
                    for (int u = 0; u < patchResolution; u++) {
                        double fu = (u + 0.5) / patchResolution;
                        double fv = (v + 0.5) / patchResolution;
                        int blockX = (int) Math.floor(bodyBounds.min().x() + bodyBounds.sizeX() * fu);
                        int blockY = (int) Math.floor(bodyBounds.min().y() + bodyBounds.sizeY() * fv);
                        int blockZ = (int) Math.floor(bodyBounds.min().z() + bodyBounds.sizeZ() * fu);
                        faces.add(new ExposedGridFace(blockX, blockY, blockZ, face, 408.0, 0.0f, true));
                    }
                }
            }
            return faces;
        }
    }

    private record Aircraft(String id, Vec3d position, Vec3d forward) {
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

    private record Stats(double avgMs, double p50Ms, double p95Ms, double maxMs) {
        static Stats from(long[] frameNanos) {
            long[] sorted = frameNanos.clone();
            java.util.Arrays.sort(sorted);
            long total = 0L;
            for (long nanos : sorted) {
                total += nanos;
            }
            return new Stats(
                    nanosToMs(total / (double) sorted.length),
                    nanosToMs(percentile(sorted, 0.50)),
                    nanosToMs(percentile(sorted, 0.95)),
                    nanosToMs(sorted[sorted.length - 1])
            );
        }

        private static long percentile(long[] sorted, double percentile) {
            int index = (int) Math.ceil(percentile * sorted.length) - 1;
            return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
        }

        private static double nanosToMs(double nanos) {
            return nanos / 1_000_000.0;
        }
    }

    private record Config(
            int playersPerTeam,
            int missilesPerPlayer,
            double aircraftSizeX,
            double aircraftSizeY,
            double aircraftSizeZ,
            double teamSeparation,
            int width,
            int height,
            int patchResolution,
            double maxRange,
            double fovDegrees,
            int maxTargets,
            int maxSamplesPerTarget,
            int maxOcclusionRays,
            int warmupFrames,
            int frames,
            double opaqueThreshold,
            double budgetMs,
            boolean parallel,
            int parallelWorkers
    ) {
        static Config parse(String[] args) {
            Config config = new Config(24, 10, 100.0, 20.0, 50.0, 10000.0, 16, 16, 16,
                    12000.0, 70.0, 24, 16, 256, 5, 50, 0.5, 50.0, true, 0);
            for (String arg : args) {
                String[] parts = arg.split("=", 2);
                if (parts.length != 2 || !parts[0].startsWith("--")) {
                    throw new IllegalArgumentException("expected --name=value, got " + arg);
                }
                String name = parts[0].substring(2);
                String value = parts[1];
                config = switch (name) {
                    case "playersPerTeam" -> config.withPlayersPerTeam(Integer.parseInt(value));
                    case "missilesPerPlayer" -> config.withMissilesPerPlayer(Integer.parseInt(value));
                    case "aircraftSizeX" -> config.withAircraftSizeX(Double.parseDouble(value));
                    case "aircraftSizeY" -> config.withAircraftSizeY(Double.parseDouble(value));
                    case "aircraftSizeZ" -> config.withAircraftSizeZ(Double.parseDouble(value));
                    case "teamSeparation" -> config.withTeamSeparation(Double.parseDouble(value));
                    case "width" -> config.withWidth(Integer.parseInt(value));
                    case "height" -> config.withHeight(Integer.parseInt(value));
                    case "patchResolution" -> config.withPatchResolution(Integer.parseInt(value));
                    case "maxRange" -> config.withMaxRange(Double.parseDouble(value));
                    case "fovDegrees" -> config.withFovDegrees(Double.parseDouble(value));
                    case "maxTargets" -> config.withMaxTargets(Integer.parseInt(value));
                    case "maxSamplesPerTarget" -> config.withMaxSamplesPerTarget(Integer.parseInt(value));
                    case "maxOcclusionRays" -> config.withMaxOcclusionRays(Integer.parseInt(value));
                    case "warmupFrames" -> config.withWarmupFrames(Integer.parseInt(value));
                    case "frames" -> config.withFrames(Integer.parseInt(value));
                    case "opaqueThreshold" -> config.withOpaqueThreshold(Double.parseDouble(value));
                    case "budgetMs" -> config.withBudgetMs(Double.parseDouble(value));
                    case "parallel" -> config.withParallel(Boolean.parseBoolean(value));
                    case "parallelWorkers" -> config.withParallelWorkers(Integer.parseInt(value));
                    default -> throw new IllegalArgumentException("unknown option --" + name);
                };
            }
            config.validate();
            return config;
        }

        String summary() {
            return "playersPerTeam=" + playersPerTeam
                    + " missilesPerPlayer=" + missilesPerPlayer
                    + " aircraftSize=" + aircraftSizeX + "x" + aircraftSizeY + "x" + aircraftSizeZ
                    + " teamSeparation=" + teamSeparation
                    + " width=" + width
                    + " height=" + height
                    + " patchResolution=" + patchResolution
                    + " maxRange=" + maxRange
                    + " fovDegrees=" + fovDegrees
                    + " maxTargets=" + maxTargets
                    + " maxSamplesPerTarget=" + maxSamplesPerTarget
                    + " maxOcclusionRays=" + maxOcclusionRays
                    + " warmupFrames=" + warmupFrames
                    + " frames=" + frames
                    + " opaqueThreshold=" + opaqueThreshold
                    + " budgetMs=" + budgetMs
                    + " parallel=" + parallel
                    + " parallelWorkers=" + parallelWorkers;
        }

        private void validate() {
            requirePositive("playersPerTeam", playersPerTeam);
            requirePositive("missilesPerPlayer", missilesPerPlayer);
            requirePositive("aircraftSizeX", aircraftSizeX);
            requirePositive("aircraftSizeY", aircraftSizeY);
            requirePositive("aircraftSizeZ", aircraftSizeZ);
            requirePositive("teamSeparation", teamSeparation);
            requirePositive("width", width);
            requirePositive("height", height);
            requirePositive("patchResolution", patchResolution);
            requirePositive("maxRange", maxRange);
            requirePositive("maxTargets", maxTargets);
            requirePositive("maxSamplesPerTarget", maxSamplesPerTarget);
            requirePositive("frames", frames);
            if (warmupFrames < 0 || maxOcclusionRays < 0 || parallelWorkers < 0) {
                throw new IllegalArgumentException("warmupFrames/maxOcclusionRays/parallelWorkers must be >= 0");
            }
        }

        private static void requirePositive(String name, int value) {
            if (value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }

        private static void requirePositive(String name, double value) {
            if (!Double.isFinite(value) || value <= 0.0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }

        private Config withPlayersPerTeam(int value) { return new Config(value, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withMissilesPerPlayer(int value) { return new Config(playersPerTeam, value, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withAircraftSizeX(double value) { return new Config(playersPerTeam, missilesPerPlayer, value, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withAircraftSizeY(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, value, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withAircraftSizeZ(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, value, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withTeamSeparation(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, value, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withWidth(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, value, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withHeight(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, value, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withPatchResolution(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, value, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withMaxRange(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, value, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withFovDegrees(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, value, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withMaxTargets(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, value, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withMaxSamplesPerTarget(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, value, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withMaxOcclusionRays(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, value, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withWarmupFrames(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, value, frames, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withFrames(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, value, opaqueThreshold, budgetMs, parallel, parallelWorkers); }
        private Config withOpaqueThreshold(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, value, budgetMs, parallel, parallelWorkers); }
        private Config withBudgetMs(double value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, value, parallel, parallelWorkers); }
        private Config withParallel(boolean value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, value, parallelWorkers); }
        private Config withParallelWorkers(int value) { return new Config(playersPerTeam, missilesPerPlayer, aircraftSizeX, aircraftSizeY, aircraftSizeZ, teamSeparation, width, height, patchResolution, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, parallel, value); }
    }
}
