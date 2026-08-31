package com.verr1.simlib.core.debug;


import com.verr1.simlib.core.body.PhysicalEntityPoseInput;
import com.verr1.simlib.core.body.PhysicalEntityShapeInput;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.sensor.SensorFrameTiming;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.world.LodParallelism;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class IrFrameStressBenchmark {
    private static final String WORLD_ID = "ir-frame-stress";

    private IrFrameStressBenchmark() {
    }

    public static void main(String[] args) {
        Config config = Config.parse(args);
        Scenario scenario = Scenario.build(config);
        System.out.println("Simlib IR frame stress benchmark");
        System.out.println(config.summary());
        System.out.println("terrainRadiusVoxels=" + config.terrainVoxelRadius
                + " terrainChunks=" + scenario.terrainChunks
                + " terrainCells=" + scenario.terrainCells
                + " terrainSubcells2m=" + scenario.terrainSubcells
                + " seekers=" + config.seekers
                + " entities=" + config.entities
                + " entitySize=" + format(config.entitySizeX) + "x" + format(config.entitySizeY) + "x" + format(config.entitySizeZ)
                + " frame=" + config.width + "x" + config.height
                + " targetFrameBudgetMs=" + format(config.budgetMs)
                + " parallel=" + LodParallelism.summary());

        for (int i = 0; i < config.warmupFrames; i++) {
            scenario.step(i, true);
            runFrame(scenario.world, scenario.queries);
        }

        long[] frameNanos = new long[config.frames];
        long[] indexNanos = new long[config.frames];
        long[] irNanos = new long[config.frames];
        long totalTargets = 0L;
        long totalSamples = 0L;
        long totalRays = 0L;
        double totalRadiance = 0.0;
        long started = System.nanoTime();
        for (int frame = 0; frame < config.frames; frame++) {
            scenario.step(frame, config.moveEntities);
            FrameResult result = runFrame(scenario.world, scenario.queries);
            frameNanos[frame] = result.nanos;
            indexNanos[frame] = result.indexNanos;
            irNanos[frame] = result.irNanos;
            totalTargets += result.targets;
            totalSamples += result.samples;
            totalRays += result.rays;
            totalRadiance += result.radiance;
        }
        long elapsed = System.nanoTime() - started;
        Stats stats = Stats.from(frameNanos);
        long queryCount = (long) config.seekers * config.frames;
        double queriesPerSecond = queryCount / (elapsed / 1_000_000_000.0);
        System.out.println();
        System.out.println("results");
        System.out.println("totalFrames=" + config.frames
                + " totalQueries=" + queryCount
                + " avgTargetsPerQuery=" + format(totalTargets / (double) Math.max(1L, queryCount))
                + " avgSamplesPerQuery=" + format(totalSamples / (double) Math.max(1L, queryCount))
                + " avgRaysPerQuery=" + format(totalRays / (double) Math.max(1L, queryCount))
                + " totalRadiance=" + format(totalRadiance));
        Stats indexStats = Stats.from(indexNanos);
        Stats irStats = Stats.from(irNanos);
        System.out.println("frameMs avg=" + format(stats.avgMs)
                + " p50=" + format(stats.p50Ms)
                + " p95=" + format(stats.p95Ms)
                + " max=" + format(stats.maxMs));
        System.out.println("indexMs avg=" + format(indexStats.avgMs)
                + " p50=" + format(indexStats.p50Ms)
                + " p95=" + format(indexStats.p95Ms));
        System.out.println("irMs avg=" + format(irStats.avgMs)
                + " p50=" + format(irStats.p50Ms)
                + " p95=" + format(irStats.p95Ms));
        System.out.println("queriesPerSecond=" + format(queriesPerSecond)
                + " required=" + format(config.seekers * (1000.0 / config.budgetMs))
                + " headroom=" + format(config.budgetMs / stats.p95Ms) + "x");
        System.out.println("budget50ms=" + (stats.p95Ms <= config.budgetMs ? "PASS" : "MISS"));
        LodParallelism.shutdown();
    }

    private static FrameResult runFrame(LodWorld world, List<IrSeekerFrameQuery> queries) {
        long started = System.nanoTime();
        long targets = 0L;
        long samples = 0L;
        long rays = 0L;
        double radiance = 0.0;
        com.verr1.simlib.core.sensor.SensorFrameBatchResult frame =
                world.querySensorFrame(java.util.List.of(), queries);
        SensorFrameTiming timing = frame.timing();
        List<IrSeekerFrameResult> results = frame.infraredResults();
        for (IrSeekerFrameResult result : results) {
            targets += result.targetsConsidered();
            samples += result.samplesProjected();
            rays += result.occlusionRaysUsed();
            radiance += result.totalRadiance();
        }
        return new FrameResult(
                System.nanoTime() - started,
                timing.indexBuildNanos(),
                timing.infraredNanos(),
                targets, samples, rays, radiance
        );
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private record FrameResult(long nanos, long indexNanos, long irNanos, long targets, long samples, long rays, double radiance) {
    }

    private static final class Scenario {
        private final LodWorld world;
        private final Config config;
        private final List<MovingEntity> entities;
        private final List<MovingSeeker> seekers;
        private final List<IrSeekerFrameQuery> queries;
        private final int terrainChunks;
        private final int terrainCells;
        private final int terrainSubcells;

        private Scenario(LodWorld world, Config config, List<MovingEntity> entities, List<MovingSeeker> seekers, int terrainChunks, int terrainCells, int terrainSubcells) {
            this.world = world;
            this.config = config;
            this.entities = entities;
            this.seekers = seekers;
            this.queries = new ArrayList<>(seekers.size());
            this.terrainChunks = terrainChunks;
            this.terrainCells = terrainCells;
            this.terrainSubcells = terrainSubcells;
        }

        private static Scenario build(Config config) {
            Random random = new Random(config.seed);
            LodWorld world = new LodWorld(WORLD_ID, 4.0, () -> {});
            TerrainBuild terrain = addTerrain(world, config);
            List<MovingEntity> entities = addEntities(world, config, random);
            List<MovingSeeker> seekers = addSeekers(config, random);
            Scenario scenario = new Scenario(world, config, entities, seekers, terrain.chunks, terrain.cells, terrain.subcells);
            scenario.step(0, false);
            world.queryIrSeekerFrame(scenario.queries.get(0));
            return scenario;
        }

        private void step(int frame, boolean moveEntities) {
            if (moveEntities) {
                for (MovingEntity entity : entities) {
                    Vec3d position = entity.positionAt(frame);
                    world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(entity.entityId, position, yawMatrix(entity.yawAt(frame))));
                }
            }
            queries.clear();
            for (MovingSeeker seeker : seekers) {
                Vec3d origin = seeker.positionAt(frame);
                Vec3d forward = normalize(new Vec3d(-origin.x(), -origin.y() * 0.08, -origin.z()));
                queries.add(new IrSeekerFrameQuery(
                        seeker.seekerId,
                        origin,
                        forward,
                        new Vec3d(0.0, 1.0, 0.0),
                        Math.toRadians(config.fovDegrees * 0.5),
                        config.maxRange,
                        config.width,
                        config.height,
                        config.maxTargets,
                        config.maxSamplesPerTarget,
                        config.maxOcclusionRays,
                        seeker.seekerId,
                        config.opaqueThreshold
                ));
            }
        }

        private static TerrainBuild addTerrain(LodWorld world, Config config) {
            int chunkRadius = Math.max(1, (int) Math.ceil(config.terrainVoxelRadius / 16.0));
            List<LodTerrainChunk> chunks = new ArrayList<>();
            int cellCount = 0;
            int subcellCount = 0;
            for (int chunkX = -chunkRadius; chunkX <= chunkRadius; chunkX++) {
                for (int chunkZ = -chunkRadius; chunkZ <= chunkRadius; chunkZ++) {
                    List<LodTerrainCell> cells = new ArrayList<>();
                    for (int localX = 0; localX < 4; localX++) {
                        for (int localZ = 0; localZ < 4; localZ++) {
                            int worldCellX = chunkX * 4 + localX;
                            int worldCellZ = chunkZ * 4 + localZ;
                            int height = terrainHeight(worldCellX, worldCellZ);
                            for (int y = Math.max(0, height - config.terrainShellDepth + 1); y <= height; y++) {
                                int subcellMask = terrainSubcellMask(worldCellX, y, worldCellZ, height);
                                if (subcellMask == 0) {
                                    continue;
                                }
                                int subcellBits = Integer.bitCount(subcellMask);
                                float ratio = subcellBits / 8.0f;
                                cells.add(new LodTerrainCell(
                                        chunkX,
                                        chunkZ,
                                        localX,
                                        y,
                                        localZ,
                                        LodTerrainCell.Type.PARTIAL,
                                        ratio,
                                        0.95f * ratio,
                                        ratio,
                                        y * LodTerrainChunk.DEFAULT_CELL_SIZE,
                                        (y + 1) * LodTerrainChunk.DEFAULT_CELL_SIZE,
                                        1.0f - ratio,
                                        subcellMask
                                ));
                                subcellCount += subcellBits;
                            }
                        }
                    }
                    cellCount += cells.size();
                    chunks.add(new LodTerrainChunk(WORLD_ID, chunkX, chunkZ, LodTerrainChunk.DEFAULT_CELL_SIZE, 1L, cells));
                }
            }
            world.loadTerrainChunks(chunks);
            return new TerrainBuild(chunks.size(), cellCount, subcellCount);
        }

        private static int terrainHeight(int x, int z) {
            return 4 + (int) Math.round(Math.sin(x * 0.11) * 2.0 + Math.cos(z * 0.09) * 2.0);
        }

        private static int terrainSubcellMask(int worldCellX, int cellY, int worldCellZ, int surfaceCellY) {
            int mask = 0;
            int baseFineY = cellY * 2;
            int surfaceFineY = surfaceCellY * 2 + 1;
            for (int sz = 0; sz < 2; sz++) {
                for (int sx = 0; sx < 2; sx++) {
                    double fineX = worldCellX * 2.0 + sx;
                    double fineZ = worldCellZ * 2.0 + sz;
                    int localSurfaceFineY = surfaceFineY + (int) Math.round(Math.sin(fineX * 0.23) + Math.cos(fineZ * 0.19));
                    for (int sy = 0; sy < 2; sy++) {
                        int fineY = baseFineY + sy;
                        if (fineY <= localSurfaceFineY) {
                            mask |= 1 << (sx | (sy << 1) | (sz << 2));
                        }
                    }
                }
            }
            return mask;
        }

        private static List<MovingEntity> addEntities(LodWorld world, Config config, Random random) {
            List<MovingEntity> entities = new ArrayList<>(config.entities);
            int columns = (int) Math.ceil(Math.sqrt(config.entities));
            double spacing = Math.max(45.0, config.terrainVoxelRadius * 1.5 / columns);
            BodyBounds bodyBounds = config.entityBounds();
            List<ExposedGridFace> faces = thermalFaces(bodyBounds, config.patchResolution);
            for (int i = 0; i < config.entities; i++) {
                int gridX = i % columns;
                int gridZ = i / columns;
                double x = (gridX - columns * 0.5) * spacing + random.nextDouble(-10.0, 10.0);
                double z = (gridZ - columns * 0.5) * spacing + random.nextDouble(-10.0, 10.0);
                double y = 72.0 + random.nextDouble(-8.0, 16.0);
                String entityId = "body-" + i;
                world.registerPhysicalEntityShape(new PhysicalEntityShapeInput(entityId, bodyBounds, faces, config.patchResolution));
                MovingEntity entity = new MovingEntity(entityId, new Vec3d(x, y, z), random.nextDouble(4.0, 16.0), random.nextDouble(0.0, Math.PI * 2.0), random.nextDouble(0.006, 0.025));
                entities.add(entity);
                world.updatePhysicalEntityPose(new PhysicalEntityPoseInput(entityId, entity.positionAt(0), yawMatrix(entity.yawAt(0))));
            }
            return entities;
        }

        private static List<MovingSeeker> addSeekers(Config config, Random random) {
            List<MovingSeeker> seekers = new ArrayList<>(config.seekers);
            int columns = (int) Math.ceil(Math.sqrt(config.seekers));
            double radius = config.terrainVoxelRadius * 0.85;
            for (int i = 0; i < config.seekers; i++) {
                int gridX = i % columns;
                int gridZ = i / columns;
                double x = (gridX - columns * 0.5) * radius / columns;
                double z = -radius + (gridZ - columns * 0.5) * 24.0;
                seekers.add(new MovingSeeker("seeker-" + i, new Vec3d(x, 96.0 + (i % 5) * 3.0, z), random.nextDouble(2.0, 8.0), random.nextDouble(0.0, Math.PI * 2.0)));
            }
            return seekers;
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

    private record MovingEntity(String entityId, Vec3d base, double amplitude, double phase, double speed) {
        private Vec3d positionAt(int frame) {
            double t = phase + frame * speed;
            return new Vec3d(base.x() + Math.sin(t) * amplitude, base.y() + Math.cos(t * 0.7) * 2.0, base.z() + Math.cos(t) * amplitude);
        }

        private double yawAt(int frame) {
            return phase + frame * speed * 2.0;
        }
    }

    private record MovingSeeker(String seekerId, Vec3d base, double amplitude, double phase) {
        private Vec3d positionAt(int frame) {
            double t = phase + frame * 0.018;
            return new Vec3d(base.x() + Math.sin(t) * amplitude, base.y() + Math.cos(t * 0.5), base.z() + Math.cos(t) * amplitude);
        }
    }

    private record TerrainBuild(int chunks, int cells, int subcells) {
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

    private static Vec3d normalize(Vec3d vector) {
        double length = Math.sqrt(vector.x() * vector.x() + vector.y() * vector.y() + vector.z() * vector.z());
        return new Vec3d(vector.x() / length, vector.y() / length, vector.z() / length);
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
            int terrainVoxelRadius,
            int seekers,
            int entities,
            double entitySizeX,
            double entitySizeY,
            double entitySizeZ,
            int width,
            int height,
            int patchResolution,
            int terrainShellDepth,
            double maxRange,
            double fovDegrees,
            int maxTargets,
            int maxSamplesPerTarget,
            int maxOcclusionRays,
            int warmupFrames,
            int frames,
            double opaqueThreshold,
            double budgetMs,
            boolean moveEntities,
            long seed
    ) {
        private static Config parse(String[] args) {
            Config config = new Config(1000, 64, 128, 24.0, 12.0, 24.0, 16, 16, 16, 3, 2000.0, 70.0, 16, 16, 256, 5, 50, 0.5, 50.0, true, 7L);
            for (String arg : args) {
                String[] parts = arg.split("=", 2);
                if (parts.length != 2 || !parts[0].startsWith("--")) {
                    throw new IllegalArgumentException("expected --name=value, got " + arg);
                }
                String name = parts[0].substring(2);
                String value = parts[1];
                config = switch (name) {
                    case "terrainVoxelRadius" -> config.withTerrainVoxelRadius(Integer.parseInt(value));
                    case "seekers" -> config.withSeekers(Integer.parseInt(value));
                    case "entities" -> config.withEntities(Integer.parseInt(value));
                    case "entitySizeX" -> config.withEntitySizeX(Double.parseDouble(value));
                    case "entitySizeY" -> config.withEntitySizeY(Double.parseDouble(value));
                    case "entitySizeZ" -> config.withEntitySizeZ(Double.parseDouble(value));
                    case "width" -> config.withWidth(Integer.parseInt(value));
                    case "height" -> config.withHeight(Integer.parseInt(value));
                    case "patchResolution" -> config.withPatchResolution(Integer.parseInt(value));
                    case "terrainShellDepth" -> config.withTerrainShellDepth(Integer.parseInt(value));
                    case "maxRange" -> config.withMaxRange(Double.parseDouble(value));
                    case "fovDegrees" -> config.withFovDegrees(Double.parseDouble(value));
                    case "maxTargets" -> config.withMaxTargets(Integer.parseInt(value));
                    case "maxSamplesPerTarget" -> config.withMaxSamplesPerTarget(Integer.parseInt(value));
                    case "maxOcclusionRays" -> config.withMaxOcclusionRays(Integer.parseInt(value));
                    case "warmupFrames" -> config.withWarmupFrames(Integer.parseInt(value));
                    case "frames" -> config.withFrames(Integer.parseInt(value));
                    case "opaqueThreshold" -> config.withOpaqueThreshold(Double.parseDouble(value));
                    case "budgetMs" -> config.withBudgetMs(Double.parseDouble(value));
                    case "moveEntities" -> config.withMoveEntities(Boolean.parseBoolean(value));
                    case "seed" -> config.withSeed(Long.parseLong(value));
                    default -> throw new IllegalArgumentException("unknown option --" + name);
                };
            }
            config.validate();
            return config;
        }

        private String summary() {
            return "terrainVoxelRadius=" + terrainVoxelRadius
                    + " seekers=" + seekers
                    + " entities=" + entities
                    + " entitySize=" + entitySizeX + "x" + entitySizeY + "x" + entitySizeZ
                    + " width=" + width
                    + " height=" + height
                    + " patchResolution=" + patchResolution
                    + " terrainShellDepth=" + terrainShellDepth
                    + " maxRange=" + maxRange
                    + " fovDegrees=" + fovDegrees
                    + " maxTargets=" + maxTargets
                    + " maxSamplesPerTarget=" + maxSamplesPerTarget
                    + " maxOcclusionRays=" + maxOcclusionRays
                    + " warmupFrames=" + warmupFrames
                    + " frames=" + frames
                    + " opaqueThreshold=" + opaqueThreshold
                    + " budgetMs=" + budgetMs
                    + " moveEntities=" + moveEntities
                    + " seed=" + seed;
        }

        private void validate() {
            requirePositive("terrainVoxelRadius", terrainVoxelRadius);
            requirePositive("seekers", seekers);
            requirePositive("entities", entities);
            requirePositive("entitySizeX", entitySizeX);
            requirePositive("entitySizeY", entitySizeY);
            requirePositive("entitySizeZ", entitySizeZ);
            requirePositive("width", width);
            requirePositive("height", height);
            requirePositive("patchResolution", patchResolution);
            requirePositive("terrainShellDepth", terrainShellDepth);
            requirePositive("maxTargets", maxTargets);
            requirePositive("maxSamplesPerTarget", maxSamplesPerTarget);
            requirePositive("frames", frames);
            if (budgetMs <= 0.0) {
                throw new IllegalArgumentException("budgetMs must be positive");
            }
        }

        private static void requirePositive(String name, int value) {
            if (value <= 0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }

        private static void requirePositive(String name, double value) {
            if (value <= 0.0) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }

        private BodyBounds entityBounds() {
            return new BodyBounds(
                    new Vec3d(-entitySizeX * 0.5, -entitySizeY * 0.5, -entitySizeZ * 0.5),
                    new Vec3d(entitySizeX * 0.5, entitySizeY * 0.5, entitySizeZ * 0.5)
            );
        }

        private Config withTerrainVoxelRadius(int value) { return new Config(value, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withSeekers(int value) { return new Config(terrainVoxelRadius, value, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withEntities(int value) { return new Config(terrainVoxelRadius, seekers, value, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withEntitySizeX(double value) { return new Config(terrainVoxelRadius, seekers, entities, value, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withEntitySizeY(double value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, value, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withEntitySizeZ(double value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, value, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withWidth(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, value, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withHeight(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, value, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withPatchResolution(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, value, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withTerrainShellDepth(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, value, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withMaxRange(double value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, value, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withFovDegrees(double value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, value, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withMaxTargets(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, value, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withMaxSamplesPerTarget(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, value, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withMaxOcclusionRays(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, value, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withWarmupFrames(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, value, frames, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withFrames(int value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, value, opaqueThreshold, budgetMs, moveEntities, seed); }
        private Config withOpaqueThreshold(double value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, value, budgetMs, moveEntities, seed); }
        private Config withBudgetMs(double value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, value, moveEntities, seed); }
        private Config withMoveEntities(boolean value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, value, seed); }
        private Config withSeed(long value) { return new Config(terrainVoxelRadius, seekers, entities, entitySizeX, entitySizeY, entitySizeZ, width, height, patchResolution, terrainShellDepth, maxRange, fovDegrees, maxTargets, maxSamplesPerTarget, maxOcclusionRays, warmupFrames, frames, opaqueThreshold, budgetMs, moveEntities, value); }
    }
}
