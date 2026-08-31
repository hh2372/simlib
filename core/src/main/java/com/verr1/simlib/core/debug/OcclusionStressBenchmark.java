package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.propagation.OcclusionBatchInput;
import com.verr1.simlib.core.propagation.OcclusionBatchResult;
import com.verr1.simlib.core.propagation.OcclusionRayInput;
import com.verr1.simlib.core.propagation.OcclusionRayResult;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class OcclusionStressBenchmark {
    private static final String WORLD_ID = "stress";
    private static final BodyBounds SHIP_BOUNDS = new BodyBounds(
            new Vec3d(-50.0, -15.0, -20.0),
            new Vec3d(50.0, 15.0, 20.0)
    );

    private OcclusionStressBenchmark() {
    }

    public static void main(String[] args) {
        Config config = Config.parse(args);
        Scenario scenario = Scenario.build(config);

        System.out.println("Simlib occlusion stress benchmark");
        System.out.println(config.summary());
        System.out.println("buildMs=" + format(scenario.buildNanos / 1_000_000.0));
        System.out.println("terrainChunks=" + scenario.terrainChunks
                + " terrainCells=" + scenario.terrainCells
                + " physicalEntities=" + config.entities);
        System.out.println("raysPerFrame=" + scenario.rays.size()
                + " targetFrameBudgetMs=" + format(1000.0 / config.scanHz)
                + " parallel=" + LodParallelism.summary());

        for (int i = 0; i < config.warmupFrames; i++) {
            runFrame(scenario.world, scenario.rays, config.opaqueThreshold);
        }

        long[] frameNanos = new long[config.frames];
        long blocked = 0L;
        long started = System.nanoTime();
        for (int frame = 0; frame < config.frames; frame++) {
            FrameResult result = runFrame(scenario.world, scenario.rays, config.opaqueThreshold);
            frameNanos[frame] = result.nanos;
            blocked += result.blocked;
        }
        long elapsed = System.nanoTime() - started;

        long rays = (long) scenario.rays.size() * config.frames;
        double elapsedSeconds = elapsed / 1_000_000_000.0;
        Stats stats = Stats.from(frameNanos);
        double targetRaysPerSecond = (double) scenario.rays.size() * config.scanHz;
        double actualRaysPerSecond = rays / elapsedSeconds;
        double headroom = actualRaysPerSecond / targetRaysPerSecond;

        System.out.println();
        System.out.println("results");
        System.out.println("totalFrames=" + config.frames
                + " totalRays=" + rays
                + " blockedRays=" + blocked);
        System.out.println("frameMs avg=" + format(stats.avgMs)
                + " p50=" + format(stats.p50Ms)
                + " p95=" + format(stats.p95Ms)
                + " max=" + format(stats.maxMs));
        System.out.println("raysPerSecond actual=" + format(actualRaysPerSecond)
                + " target=" + format(targetRaysPerSecond)
                + " headroom=" + format(headroom) + "x");
        System.out.println("tickSync=" + (stats.p95Ms <= 1000.0 / config.scanHz ? "PASS" : "MISS"));
        LodParallelism.shutdown();
    }

    private static FrameResult runFrame(LodWorld world, List<OcclusionRayInput> rays, double opaqueThreshold) {
        long started = System.nanoTime();
        OcclusionBatchResult result = world.queryOcclusionBatch(new OcclusionBatchInput(rays, opaqueThreshold));
        long nanos = System.nanoTime() - started;
        long blocked = 0L;
        for (OcclusionRayResult ray : result.results()) {
            if (ray.blocked()) {
                blocked++;
            }
        }
        return new FrameResult(nanos, blocked);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private record FrameResult(long nanos, long blocked) {
    }

    private record Scenario(LodWorld world, int terrainChunks, int terrainCells, List<OcclusionRayInput> rays, long buildNanos) {
        static Scenario build(Config config) {
            long started = System.nanoTime();
            Random random = new Random(config.seed);
            LodWorld world = new LodWorld(WORLD_ID, 4.0, () -> {});
            TerrainBuild terrain = addTerrain(world, config);
            List<ShipSample> samples = addEntities(world, config, random);
            List<Vec3d> seekers = addSeekers(config);
            List<OcclusionRayInput> rays = buildRays(config, random, seekers, samples);
            world.queryOcclusionBatch(new OcclusionBatchInput(rays.subList(0, Math.min(rays.size(), 512)), config.opaqueThreshold));
            return new Scenario(world, terrain.chunks, terrain.cells, List.copyOf(rays), System.nanoTime() - started);
        }

        private static TerrainBuild addTerrain(LodWorld world, Config config) {
            List<LodTerrainChunk> chunks = new ArrayList<>();
            int half = Math.max(1, config.terrainChunkRadius);
            int cellCount = 0;
            for (int chunkX = -half; chunkX <= half; chunkX++) {
                for (int chunkZ = -half; chunkZ <= half; chunkZ++) {
                    List<LodTerrainCell> cells = new ArrayList<>();
                    for (int localX = 0; localX < 4; localX++) {
                        for (int localZ = 0; localZ < 4; localZ++) {
                            int worldCellX = chunkX * 4 + localX;
                            int worldCellZ = chunkZ * 4 + localZ;
                            int height = terrainHeight(worldCellX, worldCellZ);
                            for (int y = Math.max(0, height - config.terrainShellDepth + 1); y <= height; y++) {
                                float opaque = (float) (0.55 + 0.4 * Math.floorMod(worldCellX * 17 + worldCellZ * 31 + y * 7, 11) / 10.0);
                                cells.add(new LodTerrainCell(
                                        chunkX,
                                        chunkZ,
                                        localX,
                                        y,
                                        localZ,
                                        LodTerrainCell.Type.SOLID,
                                        1.0f,
                                        opaque,
                                        1.0f,
                                        y * LodTerrainChunk.DEFAULT_CELL_SIZE,
                                        (y + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                                        0.0f
                                ));
                            }
                        }
                    }
                    cellCount += cells.size();
                    chunks.add(new LodTerrainChunk(
                            WORLD_ID,
                            chunkX,
                            chunkZ,
                            LodTerrainChunk.DEFAULT_CELL_SIZE,
                            1L,
                            cells
                    ));
                }
            }
            world.loadTerrainChunks(chunks);
            return new TerrainBuild(chunks.size(), cellCount);
        }

        private static int terrainHeight(int x, int z) {
            double wave = Math.sin(x * 0.17) * 3.0 + Math.cos(z * 0.13) * 2.5;
            int cliff = Math.floorDiv(x + z, 12) % 2 == 0 ? 5 : 0;
            return 3 + (int) Math.round(wave) + cliff;
        }

        private static List<ShipSample> addEntities(LodWorld world, Config config, Random random) {
            List<ShipSample> samples = new ArrayList<>();
            int columns = (int) Math.ceil(Math.sqrt(config.entities));
            double spacing = 180.0;
            for (int i = 0; i < config.entities; i++) {
                int gridX = i % columns;
                int gridZ = i / columns;
                double x = (gridX - columns * 0.5) * spacing + random.nextDouble(-20.0, 20.0);
                double z = (gridZ - columns * 0.5) * spacing + random.nextDouble(-20.0, 20.0);
                double y = 64.0 + random.nextDouble(-6.0, 14.0);
                double yaw = random.nextDouble(0.0, Math.PI * 2.0);
                String entityId = "ship-" + i;
                Matrix3d rotation = yawMatrix(yaw);
                Vec3d position = new Vec3d(x, y, z);
                world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(entityId, SHIP_BOUNDS, List.of(), 1));
                world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(entityId, position, rotation));
                addShipSamples(samples, entityId, position, rotation);
            }
            return samples;
        }

        private static void addShipSamples(List<ShipSample> samples, String entityId, Vec3d position, Matrix3d rotation) {
            double[][] localPoints = {
                    {-50.0, 0.0, 0.0},
                    {50.0, 0.0, 0.0},
                    {0.0, 15.0, 0.0},
                    {0.0, -15.0, 0.0},
                    {0.0, 0.0, -20.0},
                    {0.0, 0.0, 20.0},
                    {-25.0, 8.0, -12.0},
                    {25.0, 8.0, 12.0}
            };
            Vec3d localCenter = SHIP_BOUNDS.center();
            for (double[] localPoint : localPoints) {
                Vec3d relative = new Vec3d(
                        localPoint[0] - localCenter.x(),
                        localPoint[1] - localCenter.y(),
                        localPoint[2] - localCenter.z()
                );
                Vec3d rotated = rotation.transform(relative);
                samples.add(new ShipSample(
                        entityId,
                        new Vec3d(position.x() + rotated.x(), position.y() + rotated.y(), position.z() + rotated.z())
                ));
            }
        }

        private static List<Vec3d> addSeekers(Config config) {
            List<Vec3d> seekers = new ArrayList<>(config.seekers);
            int columns = (int) Math.ceil(Math.sqrt(config.seekers));
            double spacing = 140.0;
            double zOffset = config.seekerOffsetChunks * 16.0;
            for (int i = 0; i < config.seekers; i++) {
                int gridX = i % columns;
                int gridZ = i / columns;
                double x = (gridX - columns * 0.5) * spacing;
                double z = (gridZ - columns * 0.5) * spacing - zOffset;
                double y = 92.0 + (i % 7) * 3.0;
                seekers.add(new Vec3d(x, y, z));
            }
            return seekers;
        }

        private static List<OcclusionRayInput> buildRays(
                Config config,
                Random random,
                List<Vec3d> seekers,
                List<ShipSample> samples
        ) {
            List<OcclusionRayInput> rays = new ArrayList<>(config.seekers * config.samplesPerSeeker);
            for (int seekerIndex = 0; seekerIndex < seekers.size(); seekerIndex++) {
                Vec3d seeker = seekers.get(seekerIndex);
                String sourceId = "seeker-" + seekerIndex;
                for (int sampleIndex = 0; sampleIndex < config.samplesPerSeeker; sampleIndex++) {
                    ShipSample sample = samples.get(random.nextInt(samples.size()));
                    rays.add(new OcclusionRayInput(
                            "s" + seekerIndex + "-r" + sampleIndex,
                            seeker,
                            sample.position,
                            sourceId,
                            sample.entityId
                    ));
                }
            }
            return rays;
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
    }

    private record ShipSample(String entityId, Vec3d position) {
    }

    private record TerrainBuild(int chunks, int cells) {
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
            int seekers,
            int scanHz,
            int samplesPerSeeker,
            int entities,
            int terrainChunkRadius,
            int terrainShellDepth,
            int seekerOffsetChunks,
            int warmupFrames,
            int frames,
            double opaqueThreshold,
            long seed
    ) {
        static Config parse(String[] args) {
            Config config = new Config(128, 50, 32, 128, 8, 3, 26, 10, 100, 0.5, 7L);
            for (String arg : args) {
                String[] parts = arg.split("=", 2);
                if (parts.length != 2 || !parts[0].startsWith("--")) {
                    throw new IllegalArgumentException("expected --name=value, got " + arg);
                }
                String name = parts[0].substring(2);
                String value = parts[1];
                config = switch (name) {
                    case "seekers" -> new Config(parseInt(name, value), config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "scanHz" -> new Config(config.seekers, parseInt(name, value), config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "samplesPerSeeker" -> new Config(config.seekers, config.scanHz, parseInt(name, value),
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "entities" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            parseInt(name, value), config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "terrainChunkRadius" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, parseInt(name, value), config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "terrainShellDepth" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, parseInt(name, value),
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "seekerOffsetChunks" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            parseInt(name, value), config.warmupFrames, config.frames, config.opaqueThreshold, config.seed);
                    case "warmupFrames" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, parseInt(name, value), config.frames, config.opaqueThreshold, config.seed);
                    case "frames" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, parseInt(name, value), config.opaqueThreshold, config.seed);
                    case "opaqueThreshold" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, parseDouble(name, value), config.seed);
                    case "seed" -> new Config(config.seekers, config.scanHz, config.samplesPerSeeker,
                            config.entities, config.terrainChunkRadius, config.terrainShellDepth,
                            config.seekerOffsetChunks, config.warmupFrames, config.frames, config.opaqueThreshold, parseLong(name, value));
                    default -> throw new IllegalArgumentException("unknown option --" + name);
                };
            }
            config.validate();
            return config;
        }

        String summary() {
            return "seekers=" + seekers
                    + " scanHz=" + scanHz
                    + " samplesPerSeeker=" + samplesPerSeeker
                    + " entities=" + entities
                    + " terrainChunkRadius=" + terrainChunkRadius
                    + " terrainShellDepth=" + terrainShellDepth
                    + " seekerOffsetChunks=" + seekerOffsetChunks
                    + " warmupFrames=" + warmupFrames
                    + " frames=" + frames
                    + " opaqueThreshold=" + opaqueThreshold
                    + " seed=" + seed;
        }

        private void validate() {
            requirePositive("seekers", seekers);
            requirePositive("scanHz", scanHz);
            requirePositive("samplesPerSeeker", samplesPerSeeker);
            requirePositive("entities", entities);
            requirePositive("terrainChunkRadius", terrainChunkRadius);
            requirePositive("terrainShellDepth", terrainShellDepth);
            requirePositive("seekerOffsetChunks", seekerOffsetChunks);
            requirePositive("frames", frames);
            if (warmupFrames < 0) {
                throw new IllegalArgumentException("warmupFrames must be >= 0");
            }
            if (!Double.isFinite(opaqueThreshold) || opaqueThreshold < 0.0) {
                throw new IllegalArgumentException("opaqueThreshold must be finite and >= 0");
            }
        }

        private static int parseInt(String name, String value) {
            return Integer.parseInt(value);
        }

        private static long parseLong(String name, String value) {
            return Long.parseLong(value);
        }

        private static double parseDouble(String name, String value) {
            return Double.parseDouble(value);
        }

        private static void requirePositive(String name, int value) {
            if (value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }
    }
}
