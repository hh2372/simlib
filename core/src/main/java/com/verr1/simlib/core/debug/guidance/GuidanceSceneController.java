package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.debug.LodDebugWebServer;
import com.verr1.simlib.core.world.LodWorld;
import com.verr1.simlib.core.world.LodWorldServer;

import java.util.Objects;

/**
 * Runtime-toggleable guidance scene for the debug web server. OFF keeps the normal world
 * logic untouched; ON bakes the noise terrain into <em>this server's own terrain root</em>
 * (so it loads through exactly the same .slor path as any normal world), then spawns the
 * default vessels and starts the live missile/vessel driver.
 */
public final class GuidanceSceneController implements LodDebugWebServer.GuidanceScene, AutoCloseable {
    private static final int LOAD_BLOCK_RADIUS = 4096;
    /**
     * Compact the loaded terrain chunks out of memory after the .slor load (height field
     * stays): the guidance world (256-chunk radius, 262k chunks) drops from ~2.2 GB of
     * resident shells to its ~0.6 GB height field. Disable with
     * {@code -Dsimlib.guidance.compactAfterLoad=false}.
     */
    private static final boolean COMPACT_AFTER_LOAD = Boolean.parseBoolean(
            System.getProperty("simlib.guidance.compactAfterLoad", "true"));

    private final LodWorldServer lodServer;
    private final GuidanceRangeConfig config;
    private volatile GuidanceLiveDriver driver;
    private volatile boolean running;

    public GuidanceSceneController(LodWorldServer lodServer) {
        this(lodServer, GuidanceRangeConfig.defaults());
    }

    public GuidanceSceneController(LodWorldServer lodServer, GuidanceRangeConfig config) {
        this.lodServer = Objects.requireNonNull(lodServer, "lodServer");
        // Every finished live flight is saved as a test case into the runs directory;
        // default it so the in-game scene records even without explicit configuration.
        GuidanceRangeConfig base = Objects.requireNonNull(config, "config");
        if (base.runsDirectory() == null) {
            base = base.withRunsDirectory(java.nio.file.Path.of(".tmp", "guidance-runs"));
        }
        this.config = base.withTerrainRoot(lodServer.terrainRoot());
    }

    @Override
    public synchronized boolean start() {
        if (running) {
            return false;
        }
        // Load the cached .slor world only when it matches the current bake model
        // (version/seed/radius marker); a stale or missing cache is re-baked first, so the
        // viewer always sees the current relief and man-made structures. The baked files
        // live in the server's terrain root, so a later start() reloads them without
        // re-baking and the viewer streams the same manifest/tile endpoints as any world.
        int loaded = 0;
        if (GuidanceWorldBaker.isCurrentBake(config)) {
            loaded = lodServer.loadCachedTerrainChunksInBlockRadius(
                    config.worldId(), LOAD_BLOCK_RADIUS);
        }
        if (loaded == 0) {
            GuidanceWorldBaker.bake(config);
            loaded = lodServer.loadCachedTerrainChunksInBlockRadius(
                    config.worldId(), LOAD_BLOCK_RADIUS);
        }
        if (COMPACT_AFTER_LOAD) {
            LodWorld.TerrainCompactResult compact = lodServer.engine().compactTerrainMemory(config.worldId());
            if (compact != null) {
                System.getLogger("simlib.guidance").log(System.Logger.Level.INFO,
                        "guidance terrain compacted: evicted=" + compact.evictedChunks()
                                + " persisted=" + compact.persistedChunks());
            }
        }
        GuidanceRangeScenario scenario = GuidanceRangeScenario.bind(config, lodServer.engine());
        // The terrain was just loaded from the .slor cache above (baked on first use):
        // mark it built so the first launch does not regenerate 262k chunks on the tick
        // thread (the multi-second "first launch stall").
        scenario.markTerrainBuilt();
        GuidanceLiveDriver newDriver = new GuidanceLiveDriver(scenario);
        newDriver.spawnDefaultVessels();
        // Pre-warm the lazy query indexes here (the mode toggle already takes seconds and
        // the UI shows "starting..."), so the first missile launch does not stall the world.
        newDriver.warmup();
        newDriver.start();
        driver = newDriver;
        running = true;
        return true;
    }

    @Override
    public synchronized boolean stop() {
        if (!running) {
            return false;
        }
        GuidanceLiveDriver previous = driver;
        driver = null;
        running = false;
        if (previous != null) {
            previous.close();
        }
        // Drop the in-memory world (the .slor files stay, so a later start() reloads).
        lodServer.engine().removeWorld(config.worldId());
        return true;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public String worldId() {
        return config.worldId();
    }

    @Override
    public LodDebugWebServer.GuidanceLiveHandler liveHandler() {
        GuidanceLiveDriver current = driver;
        return running && current != null ? new GuidanceLiveWebHandler(current) : null;
    }

    public GuidanceRangeConfig config() {
        return config;
    }

    @Override
    public void close() {
        stop();
    }
}
