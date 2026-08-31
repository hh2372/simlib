package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.LodTerrainFileStore;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Bakes the guidance-range noise terrain into standard LOD terrain files (.slor region
 * files), so the test world loads through exactly the same path as a real Minecraft
 * world: {@code LodWorldEngine.loadCachedTerrainChunksInBlockRadius}. Run once via
 * {@code gradlew :core:runGuidanceWorldBake}, then start the live preview.
 */
public final class GuidanceWorldBaker {
    private GuidanceWorldBaker() {
    }

    /** Writes all terrain chunks for the configured radius; returns the chunk count. */
    /**
     * Bake model version: bump whenever the height model, structures, seed semantics or
     * chunk layout change, so stale .slor caches (which made the viewer show old
     * low-relief terrain without the current islands/bridges/ports) are re-baked instead
     * of silently loaded.
     */
    public static final int BAKE_VERSION = 1;
    private static final String BAKE_MARKER_FILE = "bake-version.txt";

    public static int bake(GuidanceRangeConfig config) {
        Objects.requireNonNull(config, "config");
        NoiseHeightField heightField = new NoiseHeightField(
                config.terrainSeed(), 64.0, 0.62, 50.0, 420.0, 4
        );
        GuidanceStructures structures = GuidanceStructures.generate(
                heightField, config.terrainRadiusChunks() * 16.0 * 0.75
        );
        int radius = config.terrainRadiusChunks();
        int saved = 0;
        try (LodTerrainFileStore store = new LodTerrainFileStore(config.terrainRoot())) {
            List<LodTerrainChunk> batch = new ArrayList<>(4096);
            for (int cx = -radius; cx < radius; cx++) {
                for (int cz = -radius; cz < radius; cz++) {
                    batch.add(GuidanceRangeScenario.terrainChunk(
                            config.worldId(), heightField, structures, cx, cz
                    ));
                    saved++;
                }
                // Flush per row of chunkX to bound memory; saveAll groups by region file
                // so each region is written once instead of read-modify-write per chunk.
                if (batch.size() >= 4096) {
                    store.saveAll(config.worldId(), batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                store.saveAll(config.worldId(), batch);
            }
        }
        writeBakeMarker(config);
        return saved;
    }

    private static java.nio.file.Path markerPath(GuidanceRangeConfig config) {
        return config.terrainRoot().resolve(config.worldId()).resolve(BAKE_MARKER_FILE);
    }

    private static String markerContent(GuidanceRangeConfig config) {
        return BAKE_VERSION + " seed=" + config.terrainSeed()
                + " radius=" + config.terrainRadiusChunks();
    }

    private static void writeBakeMarker(GuidanceRangeConfig config) {
        try {
            java.nio.file.Files.createDirectories(markerPath(config).getParent());
            java.nio.file.Files.writeString(markerPath(config), markerContent(config),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** True when the on-disk bake exists and matches the current model version/seed/radius. */
    public static boolean isCurrentBake(GuidanceRangeConfig config) {
        try {
            return java.nio.file.Files.isRegularFile(markerPath(config))
                    && java.nio.file.Files.readString(markerPath(config),
                            java.nio.charset.StandardCharsets.UTF_8)
                    .trim().equals(markerContent(config));
        } catch (java.io.IOException e) {
            return false;
        }
    }

    public static void main(String[] args) {
        String worldId = option(args, "world", "guidance-range");
        long seed = Long.parseLong(option(args, "seed", "3735928559"));
        int radiusChunks = Integer.parseInt(option(args, "radius", "256"));
        Path terrainRoot = Path.of(option(args, "terrainRoot", ".tmp/guidance-terrain"));
        GuidanceRangeConfig config = new GuidanceRangeConfig(
                worldId, seed, radiusChunks, 0.1, terrainRoot, null, false
        );
        long started = System.nanoTime();
        int saved = bake(config);
        System.out.println("guidance world baked: world=" + worldId
                + " chunks=" + saved
                + " radiusChunks=" + radiusChunks
                + " seed=" + seed
                + " terrainRoot=" + terrainRoot.toAbsolutePath().normalize()
                + " ms=" + (System.nanoTime() - started) / 1_000_000);
    }

    private static String option(String[] args, String name, String fallback) {
        for (String arg : args) {
            if (arg.startsWith("--" + name + "=")) {
                return arg.substring(name.length() + 3);
            }
        }
        return fallback;
    }
}
