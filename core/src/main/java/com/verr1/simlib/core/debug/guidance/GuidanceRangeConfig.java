package com.verr1.simlib.core.debug.guidance;

import java.nio.file.Path;

/** Construction parameters for one guidance-range scenario instance. */
public record GuidanceRangeConfig(
        String worldId,
        long terrainSeed,
        int terrainRadiusChunks,
        double dtSeconds,
        Path terrainRoot,
        Path runsDirectory,
        boolean exportCsv
) {
    public GuidanceRangeConfig {
        worldId = worldId == null || worldId.isBlank() ? "guidance-range" : worldId;
        terrainRadiusChunks = Math.max(8, Math.min(512, terrainRadiusChunks));
        dtSeconds = Double.isFinite(dtSeconds) && dtSeconds > 0.0 ? dtSeconds : 0.025;
        terrainRoot = terrainRoot == null ? Path.of(".tmp", "simlib-lod", "terrain") : terrainRoot;
    }

    /** Default sea scene: 8.2 km terrain box (±256 chunks), 40 Hz logical clock. */
    public static GuidanceRangeConfig defaults() {
        return new GuidanceRangeConfig(
                "guidance-range", 0x51B1DEA5EAL, 256, 0.025, null, null, false
        );
    }

    public GuidanceRangeConfig withDtSeconds(double newDtSeconds) {
        return new GuidanceRangeConfig(
                worldId, terrainSeed, terrainRadiusChunks, newDtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }

    public GuidanceRangeConfig withRunsDirectory(Path runsDirectory) {
        return new GuidanceRangeConfig(
                worldId, terrainSeed, terrainRadiusChunks, dtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }

    public GuidanceRangeConfig withTerrainRadiusChunks(int radiusChunks) {
        return new GuidanceRangeConfig(
                worldId, terrainSeed, radiusChunks, dtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }

    public GuidanceRangeConfig withTerrainRoot(Path terrainRoot) {
        return new GuidanceRangeConfig(
                worldId, terrainSeed, terrainRadiusChunks, dtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }

    public GuidanceRangeConfig withTerrainSeed(long seed) {
        return new GuidanceRangeConfig(
                worldId, seed, terrainRadiusChunks, dtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }

    public GuidanceRangeConfig withWorldId(String newWorldId) {
        return new GuidanceRangeConfig(
                newWorldId == null || newWorldId.isBlank() ? "guidance-range" : newWorldId,
                terrainSeed, terrainRadiusChunks, dtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }

    public GuidanceRangeConfig withExportCsv(boolean exportCsv) {
        return new GuidanceRangeConfig(
                worldId, terrainSeed, terrainRadiusChunks, dtSeconds,
                terrainRoot, runsDirectory, exportCsv
        );
    }
}
