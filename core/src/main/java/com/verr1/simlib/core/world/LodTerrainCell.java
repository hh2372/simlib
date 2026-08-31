package com.verr1.simlib.core.world;


import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.util.Objects;

public record LodTerrainCell(
        int chunkX,
        int chunkZ,
        int localCellX,
        int cellY,
        int localCellZ,
        Type type,
        float solidRatio,
        float opaqueRatio,
        float surfaceCoverage,
        int surfaceYMin,
        int surfaceYMax,
        float skyVisibleRatio,
        int subcellMask,
        String materialId
) {
    public LodTerrainCell(
            int chunkX,
            int chunkZ,
            int localCellX,
            int cellY,
            int localCellZ,
            Type type,
            float solidRatio,
            float opaqueRatio,
            float surfaceCoverage,
            int surfaceYMin,
            int surfaceYMax,
            float skyVisibleRatio,
            int subcellMask
    ) {
        this(
                chunkX, chunkZ, localCellX, cellY, localCellZ, type,
                solidRatio, opaqueRatio, surfaceCoverage, surfaceYMin, surfaceYMax,
                skyVisibleRatio, subcellMask, defaultMaterial(type)
        );
    }

    public LodTerrainCell(
            int chunkX,
            int chunkZ,
            int localCellX,
            int cellY,
            int localCellZ,
            Type type,
            float solidRatio,
            float opaqueRatio,
            float surfaceCoverage,
            int surfaceYMin,
            int surfaceYMax,
            float skyVisibleRatio
    ) {
        this(
                chunkX, chunkZ, localCellX, cellY, localCellZ, type,
                solidRatio, opaqueRatio, surfaceCoverage, surfaceYMin, surfaceYMax,
                skyVisibleRatio, type == Type.EMPTY ? 0 : 0xff, defaultMaterial(type)
        );
    }

    public LodTerrainCell {
        if (localCellX < 0 || localCellX > 3) {
            throw new IllegalArgumentException("localCellX must be 0..3");
        }
        if (localCellZ < 0 || localCellZ > 3) {
            throw new IllegalArgumentException("localCellZ must be 0..3");
        }
        Objects.requireNonNull(type, "type");
        materialId = materialId == null || materialId.isBlank()
                ? defaultMaterial(type)
                : materialId;
        solidRatio = clamp01(solidRatio);
        opaqueRatio = clamp01(opaqueRatio);
        surfaceCoverage = clamp01(surfaceCoverage);
        skyVisibleRatio = clamp01(skyVisibleRatio);
        subcellMask &= 0xff;
    }

    public static LodBlockPos blockPosition(int chunkX, int localCellX, int cellY, int chunkZ, int localCellZ) {
        return new LodBlockPos(chunkX * 4 + localCellX, cellY, chunkZ * 4 + localCellZ);
    }

    public LodBlockPos blockPosition() {
        return blockPosition(chunkX, localCellX, cellY, chunkZ, localCellZ);
    }

    public double minX() {
        return chunkX * 16.0 + localCellX * LodTerrainChunk.DEFAULT_CELL_SIZE;
    }

    public double minY() {
        return cellY * (double) LodTerrainChunk.DEFAULT_CELL_SIZE;
    }

    public double minZ() {
        return chunkZ * 16.0 + localCellZ * LodTerrainChunk.DEFAULT_CELL_SIZE;
    }

    public double maxX() {
        return minX() + LodTerrainChunk.DEFAULT_CELL_SIZE;
    }

    public double maxY() {
        return minY() + LodTerrainChunk.DEFAULT_CELL_SIZE;
    }

    public double maxZ() {
        return minZ() + LodTerrainChunk.DEFAULT_CELL_SIZE;
    }

    public boolean isRenderable() {
        return type != Type.EMPTY;
    }

    public LodBlock asGrayBlock() {
        if (!isRenderable()) {
            return LodBlock.air();
        }
        float opacity = switch (type) {
            case SOLID -> 0.82f;
            case SURFACE -> 0.68f;
            case PARTIAL -> 0.46f;
            case CANOPY -> 0.34f;
            case FLUID -> 0.30f;
            case EMPTY -> 0.0f;
        };
        return new LodBlock(16.0f, solidRatio, opacity, opaqueRatio);
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static String defaultMaterial(Type type) {
        return switch (type) {
            case CANOPY -> SensorMaterialProfile.VEGETATION_ID;
            case FLUID -> SensorMaterialProfile.WATER_ID;
            case EMPTY, SOLID, SURFACE, PARTIAL -> SensorMaterialProfile.ROCK_ID;
        };
    }

    public enum Type {
        EMPTY,
        SOLID,
        SURFACE,
        PARTIAL,
        CANOPY,
        // Appended after CANOPY so existing SLOB cell type ordinals keep their meaning.
        FLUID
    }
}
