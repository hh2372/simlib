package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.LodWorldEngine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sea-scene guidance verification environment. Reuses the standard LOD world stack
 * (LodWorldEngine -> LodWorld, standard registration and query APIs): the scenario only
 * creates one world instance, generates noise terrain, registers vessels, advances a
 * logical clock and runs missile flights. No parallel world implementation is introduced.
 */
public final class GuidanceRangeScenario implements AutoCloseable {
    private static final double SEA_FLOOR_TOP = 60.0;

    private final GuidanceRangeConfig config;
    private final LodWorldEngine engine;
    private final LodWorld world;
    private final NoiseHeightField heightField;
    private final GuidanceStructures structures;
    private final GuidanceHeightModel heightModel;
    private final List<Vessel> vessels = new ArrayList<>();
    private final AtomicInteger launchCounter = new AtomicInteger();
    private long clockNanos;
    private boolean terrainBuilt;

    private GuidanceRangeScenario(GuidanceRangeConfig config, LodWorldEngine engine) {
        this.config = config;
        this.engine = engine;
        this.world = engine.world(config.worldId());
        this.heightField = new NoiseHeightField(
                config.terrainSeed(), 64.0, 0.62, 50.0, 420.0, 4
        );
        this.structures = GuidanceStructures.generate(
                heightField, config.terrainRadiusChunks() * 16.0 * 0.75
        );
        this.heightModel = new StructuredHeightModel(heightField, structures);
    }

    /** Creates the engine (terrain root may not exist yet) and an empty sea world. */
    public static GuidanceRangeScenario create(GuidanceRangeConfig config) {
        Objects.requireNonNull(config, "config");
        try {
            java.nio.file.Files.createDirectories(config.terrainRoot());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        LodWorldEngine engine = LodWorldEngine.create(config.terrainRoot());
        return new GuidanceRangeScenario(config, engine);
    }

    /**
     * Binds the scenario to an existing engine (e.g. the web preview server), so the
     * guidance world lives inside the standard LOD server stack and is visible to the
     * viewer. The caller owns the engine lifecycle.
     */
    public static GuidanceRangeScenario bind(GuidanceRangeConfig config, LodWorldEngine engine) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(engine, "engine");
        return new GuidanceRangeScenario(config, engine);
    }

    public GuidanceRangeConfig config() {
        return config;
    }

    public LodWorld world() {
        return world;
    }

    /** The engine this scenario is bound to (its terrain store backs persistence). */
    public LodWorldEngine engine() {
        return engine;
    }

    public long clockNanos() {
        return clockNanos;
    }

    public NoiseHeightField heightField() {
        return heightField;
    }

    /** Noise terrain plus man-made structures (bridge, port) as one height model. */
    public GuidanceHeightModel heightModel() {
        return heightModel;
    }

    public GuidanceStructures structures() {
        return structures;
    }

    public List<Vessel> vessels() {
        return List.copyOf(vessels);
    }

    /**
     * Marks the terrain as already present (e.g. loaded from the .slor cache by the
     * caller). Without this, a bound scenario's first {@code createFlight} would
     * regenerate and re-inject every chunk on the caller's thread — the multi-second
     * "first launch stall".
     */
    public synchronized void markTerrainBuilt() {
        terrainBuilt = true;
    }

    /** Generates sea floor + noise islands once; idempotent. */
    public synchronized void buildTerrain() {
        if (terrainBuilt) {
            return;
        }
        int radius = config.terrainRadiusChunks();
        List<LodTerrainChunk> chunks = new ArrayList<>((2 * radius) * (2 * radius));
        for (int cx = -radius; cx < radius; cx++) {
            for (int cz = -radius; cz < radius; cz++) {
                chunks.add(terrainChunk(cx, cz));
            }
        }
        world.loadTerrainChunks(chunks, engine.terrainStore());
        terrainBuilt = true;
    }

    /**
     * Loads the whole on-disk .slor bake of this world's id from the engine's terrain
     * store (the GuidanceWorldBake task writes it) instead of generating terrain. This
     * exercises the production persistence path: disk bytes -> chunk records ->
     * height field + HYBRID index, exactly like a server restart with a cache.
     *
     * @return number of chunks loaded from disk
     */
    public synchronized int loadTerrainFromStore() {
        if (terrainBuilt) {
            return 0;
        }
        List<LodTerrainChunk> loaded = engine.terrainStore().loadWorld(config.worldId());
        world.loadTerrainChunks(loaded, engine.terrainStore());
        terrainBuilt = true;
        return loaded.size();
    }

    public Vessel addVessel(VesselConfig vesselConfig) {
        Vessel vessel = new Vessel(vesselConfig);
        vessel.register(world);
        vessels.add(vessel);
        return vessel;
    }

    /** Advances the logical clock one step and moves every vessel. */
    public void tick() {
        clockNanos += (long) (config.dtSeconds() * 1_000_000_000L);
        for (Vessel vessel : vessels) {
            vessel.tick(world, config.dtSeconds());
        }
    }

    public List<VesselSnapshot> vesselSnapshots() {
        List<VesselSnapshot> snapshots = new ArrayList<>(vessels.size());
        for (Vessel vessel : vessels) {
            snapshots.add(vessel.snapshot());
        }
        return snapshots;
    }

    public Map<String, Vec3d> vesselGroundTruth() {
        Map<String, Vec3d> truth = new LinkedHashMap<>();
        for (Vessel vessel : vessels) {
            truth.put(vessel.id(), vessel.position());
        }
        return truth;
    }

    /** World-space block-ship AABBs for every vessel (ground truth for recordings). */
    public Map<String, VesselSnapshot> vesselSnapshotMap() {
        Map<String, VesselSnapshot> snapshots = new LinkedHashMap<>();
        for (Vessel vessel : vessels) {
            snapshots.put(vessel.id(), vessel.snapshot());
        }
        return snapshots;
    }

    /**
     * Runs one full missile flight synchronously: seeker update -> steer -> move ->
     * collision -> record, until hit, timeout, terrain crash or the safety frame cap.
     * Returns the recorder with the finished outcome (and exported files when configured).
     */
    public MissileRunRecorder launch(LaunchConfig launchConfig) {
        Objects.requireNonNull(launchConfig, "launchConfig");
        buildTerrain();
        SimMissileFlight flight = createFlight(launchConfig);
        boolean done = false;
        while (!done) {
            tick();
            done = flight.step(this);
        }
        // Synchronous runs (matrix / scenario suite / automation harness / tests) export
        // the standalone run document here; live flights are saved by the live driver as
        // test-case documents instead, so a flight never writes two files.
        MissileRunRecorder recorder = flight.recorder();
        if (config.runsDirectory() != null) {
            recorder.writeJson(config.runsDirectory());
            if (config.exportCsv()) {
                recorder.writeCsv(config.runsDirectory());
            }
        }
        return recorder;
    }

    /**
     * Creates an incremental flight driver bound to this world. A live driver ticks the
     * scenario and steps the flight frame by frame (instead of running synchronously),
     * mirroring the missile into the world as a visible physical entity.
     */
    public SimMissileFlight createFlight(LaunchConfig launchConfig) {
        Objects.requireNonNull(launchConfig, "launchConfig");
        buildTerrain();
        if (launchConfig.runLabel() == null || launchConfig.runLabel().isBlank()) {
            launchConfig = new LaunchConfig(
                    launchConfig.origin(), launchConfig.initialDirection(),
                    launchConfig.seekerKind(), launchConfig.missileSpeedMps(),
                    launchConfig.maxFlightSeconds(), launchConfig.preferredTargetId(),
                    launchConfig.radarConfig(), launchConfig.irConfig(),
                    "missile-" + launchCounter.incrementAndGet()
            );
        }
        return new SimMissileFlight(launchConfig, world, clockNanos(), config.dtSeconds());
    }


    private LodTerrainChunk terrainChunk(int chunkX, int chunkZ) {
        return terrainChunk(config.worldId(), heightField, structures, chunkX, chunkZ);
    }

    /** Generates one noise-terrain chunk; shared with the offline world baker. */
    static LodTerrainChunk terrainChunk(
            String worldId, NoiseHeightField heightField, int chunkX, int chunkZ
    ) {
        return terrainChunk(worldId, heightField, GuidanceStructures.EMPTY, chunkX, chunkZ);
    }

    /** Generates one noise-terrain chunk plus any man-made structure cells. */
    static LodTerrainChunk terrainChunk(
            String worldId, NoiseHeightField heightField,
            GuidanceStructures structures, int chunkX, int chunkZ
    ) {
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int lx = 0; lx < 4; lx++) {
            for (int lz = 0; lz < 4; lz++) {
                double blockX = chunkX * 16.0 + lx * 4.0 + 2.0;
                double blockZ = chunkZ * 16.0 + lz * 4.0 + 2.0;
                double height = heightField.terrainHeight(blockX, blockZ);
                double structureTop = structures.structureTop(blockX, blockZ);
                boolean structureAtSurface = structures.occupiesWaterSurface(blockX, blockZ);
                if (height <= SEA_FLOOR_TOP + 1.0) {
                    // Game-faithful water column: a thin rock slab at the varying sea-floor
                    // depth (deep channels dip to seaLevel-50) + the blue FLUID water
                    // surface (matches Minecraft water cells). A column occupied by a
                    // surface-breaking structure (pier, quay) drops the water surface cell:
                    // the structure cells emitted below replace it.
                    int seaFloorCellY = Math.max(0, ((int) Math.floor(height) - 4) / 4);
                    cells.add(new LodTerrainCell(
                            chunkX, chunkZ, lx, seaFloorCellY, lz,
                            LodTerrainCell.Type.SOLID, 1.0f, 1.0f, 1.0f,
                            seaFloorCellY * 4, seaFloorCellY * 4 + 4, 0.0f, 0xff,
                            com.verr1.simlib.core.sensor.SensorMaterialProfile.ROCK_ID
                    ));
                    if (!structureAtSurface) {
                        cells.add(new LodTerrainCell(
                                chunkX, chunkZ, lx, 15, lz,
                                LodTerrainCell.Type.FLUID, 1.0f, 0.0f, 1.0f,
                                (int) SEA_FLOOR_TOP, (int) SEA_FLOOR_TOP + 4, 1.0f, 0xff,
                                com.verr1.simlib.core.sensor.SensorMaterialProfile.WATER_ID
                        ));
                    }
                    continue;
                }
                int topCellY = (int) Math.ceil(height / 4.0);
                for (int cellY = 16; cellY < topCellY; cellY++) {
                    int yMin = cellY * 4;
                    int yMax = Math.min(yMin + 4, (int) Math.ceil(height));
                    if (yMax <= yMin) {
                        continue;
                    }
                    boolean topLayer = cellY == topCellY - 1;
                    cells.add(new LodTerrainCell(
                            chunkX, chunkZ, lx, cellY, lz,
                            topLayer ? LodTerrainCell.Type.SURFACE : LodTerrainCell.Type.SOLID,
                            1.0f, 1.0f, 1.0f,
                            yMin, yMax, topLayer ? 1.0f : 0.0f, 0xff,
                            topLayer
                                    ? com.verr1.simlib.core.sensor.SensorMaterialProfile.SOIL_ID
                                    : com.verr1.simlib.core.sensor.SensorMaterialProfile.ROCK_ID
                    ));
                }
            }
        }
        structures.appendCells(heightField, chunkX, chunkZ, cells);
        return new LodTerrainChunk(worldId, chunkX, chunkZ, 4, 1L, cells);
    }

    @Override
    public void close() {
        engine.close();
    }
}
