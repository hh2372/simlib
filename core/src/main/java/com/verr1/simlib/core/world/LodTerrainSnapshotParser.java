package com.verr1.simlib.core.world;


import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class LodTerrainSnapshotParser {
    private static final int CELL_SIZE = LodTerrainChunk.DEFAULT_CELL_SIZE;
    private static final int CELLS_PER_CHUNK_EDGE = 4;
    private static final int BLOCKS_PER_CELL = CELL_SIZE * CELL_SIZE * CELL_SIZE;

    private LodTerrainSnapshotParser() {
    }

    public static LodTerrainChunk parseChunk(LodTerrainSnapshot.Chunk snapshot) {
        SnapshotView view = SnapshotView.from(
                snapshot.chunkX(),
                snapshot.chunkZ(),
                snapshot.minBuildHeight(),
                snapshot.maxBuildHeightExclusive(),
                snapshot.sections(),
                true
        );
        List<LodTerrainCell> cells = new ArrayList<>();
        int minCellY = Math.floorDiv(snapshot.minBuildHeight(), CELL_SIZE);
        int maxCellY = Math.floorDiv(snapshot.maxBuildHeightExclusive() - 1, CELL_SIZE);
        for (int localCellX = 0; localCellX < CELLS_PER_CHUNK_EDGE; localCellX++) {
            for (int localCellZ = 0; localCellZ < CELLS_PER_CHUNK_EDGE; localCellZ++) {
                for (int cellY = minCellY; cellY <= maxCellY; cellY++) {
                    LodTerrainCell cell = parseCell(view, localCellX, cellY, localCellZ);
                    if (cell.isRenderable()) {
                        cells.add(cell);
                    }
                }
            }
        }
        return new LodTerrainChunk(
                snapshot.worldId(),
                snapshot.chunkX(),
                snapshot.chunkZ(),
                LodTerrainChunk.DEFAULT_CELL_SIZE,
                0L,
                cells
        );
    }

    public static LodTerrainCell parseCell(LodTerrainSnapshot.Cell snapshot) {
        SnapshotView view = SnapshotView.from(
                snapshot.chunkX(),
                snapshot.chunkZ(),
                snapshot.minBuildHeight(),
                snapshot.maxBuildHeightExclusive(),
                snapshot.sections(),
                false
        );
        return parseCell(view, snapshot.localCellX(), snapshot.cellY(), snapshot.localCellZ());
    }

    private static LodTerrainCell parseCell(SnapshotView view, int localCellX, int cellY, int localCellZ) {
        int minY = cellY * CELL_SIZE;
        int maxY = minY + CELL_SIZE - 1;
        int minBuildY = view.minBuildHeight();
        int maxBuildY = view.maxBuildHeightExclusive() - 1;
        int solid = 0;
        int opaque = 0;
        int leaves = 0;
        int fluids = 0;
        int surfaceColumns = 0;
        int skyVisibleColumns = 0;
        int[] subcellContentCounts = new int[8];
        int[] materialCounts = new int[LodTerrainSnapshot.BlockMaterial.values().length];
        int surfaceYMin = Integer.MAX_VALUE;
        int surfaceYMax = Integer.MIN_VALUE;
        for (int dx = 0; dx < CELL_SIZE; dx++) {
            int localX = localCellX * CELL_SIZE + dx;
            for (int dz = 0; dz < CELL_SIZE; dz++) {
                int localZ = localCellZ * CELL_SIZE + dz;
                int columnSurfaceY = Integer.MIN_VALUE;
                for (int y = Math.max(minY, minBuildY); y <= Math.min(maxY, maxBuildY); y++) {
                    LodTerrainSnapshot.BlockMaterial material = view.materialAt(localX, y, localZ);
                    if (material != LodTerrainSnapshot.BlockMaterial.AIR) {
                        materialCounts[material.ordinal()]++;
                    }
                    if (material.isGroundSolid()) {
                        solid++;
                        subcellContentCounts[subcellIndex(dx, y - minY, dz)]++;
                    }
                    if (material.isOccluding()) {
                        opaque++;
                    }
                    if (material == LodTerrainSnapshot.BlockMaterial.LEAVES) {
                        leaves++;
                        subcellContentCounts[subcellIndex(dx, y - minY, dz)]++;
                    }
                    if (material == LodTerrainSnapshot.BlockMaterial.FLUID) {
                        fluids++;
                        subcellContentCounts[subcellIndex(dx, y - minY, dz)]++;
                    }
                    if ((material.isGroundSolid()
                            && isSurface(view, localX, y, localZ, maxBuildY))
                            || (material == LodTerrainSnapshot.BlockMaterial.FLUID
                            && isFluidSurface(view, localX, y, localZ, maxBuildY))) {
                        columnSurfaceY = Math.max(columnSurfaceY, y);
                    }
                }
                if (columnSurfaceY != Integer.MIN_VALUE) {
                    surfaceColumns++;
                    surfaceYMin = Math.min(surfaceYMin, columnSurfaceY);
                    surfaceYMax = Math.max(surfaceYMax, columnSurfaceY);
                    if (view.completeSkyColumns() && canSeeSky(view, localX, columnSurfaceY + 1, localZ, maxBuildY)) {
                        skyVisibleColumns++;
                    }
                }
            }
        }
        float solidRatio = solid / (float) BLOCKS_PER_CELL;
        float opaqueRatio = opaque / (float) BLOCKS_PER_CELL;
        float leafRatio = leaves / (float) BLOCKS_PER_CELL;
        float fluidRatio = fluids / (float) BLOCKS_PER_CELL;
        float surfaceCoverage = surfaceColumns / 16.0f;
        float skyVisibleRatio = surfaceColumns == 0 ? 0.0f : skyVisibleColumns / (float) surfaceColumns;
        LodTerrainCell.Type type = classify(
                solid + leaves + fluids,
                solidRatio,
                leafRatio,
                fluidRatio,
                surfaceCoverage
        );
        int subcellMask = subcellMask(subcellContentCounts, type);
        if (surfaceYMin == Integer.MAX_VALUE) {
            surfaceYMin = minY;
            surfaceYMax = maxY;
        }
        return new LodTerrainCell(
                view.chunkX(),
                view.chunkZ(),
                localCellX,
                cellY,
                localCellZ,
                type,
                solidRatio,
                opaqueRatio,
                surfaceCoverage,
                surfaceYMin,
                surfaceYMax,
                skyVisibleRatio,
                subcellMask,
                dominantSensorMaterial(materialCounts, type)
        );
    }

    private static String dominantSensorMaterial(
            int[] materialCounts,
            LodTerrainCell.Type type
    ) {
        LodTerrainSnapshot.BlockMaterial dominant = LodTerrainSnapshot.BlockMaterial.AIR;
        int best = 0;
        for (LodTerrainSnapshot.BlockMaterial candidate : LodTerrainSnapshot.BlockMaterial.values()) {
            int count = materialCounts[candidate.ordinal()];
            if (candidate != LodTerrainSnapshot.BlockMaterial.AIR && count > best) {
                dominant = candidate;
                best = count;
            }
        }
        return switch (dominant) {
            case LEAVES -> SensorMaterialProfile.VEGETATION_ID;
            case FLUID -> SensorMaterialProfile.WATER_ID;
            case SOLID -> type == LodTerrainCell.Type.SURFACE
                    ? SensorMaterialProfile.SOIL_ID
                    : SensorMaterialProfile.ROCK_ID;
            case OTHER, AIR -> SensorMaterialProfile.DEFAULT_ID;
        };
    }

    private static int subcellIndex(int dx, int dy, int dz) {
        return (dx >> 1) | ((dy >> 1) << 1) | ((dz >> 1) << 2);
    }

    private static int subcellMask(int[] subcellContentCounts, LodTerrainCell.Type type) {
        if (type == LodTerrainCell.Type.EMPTY) {
            return 0;
        }
        int mask = 0;
        for (int i = 0; i < subcellContentCounts.length; i++) {
            if (subcellContentCounts[i] > 0) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    private static boolean isSurface(SnapshotView view, int localX, int y, int localZ, int maxBuildY) {
        if (y >= maxBuildY) {
            return true;
        }
        return !view.materialAt(localX, y + 1, localZ).isGroundSolid();
    }

    private static boolean isFluidSurface(
            SnapshotView view,
            int localX,
            int y,
            int localZ,
            int maxBuildY
    ) {
        return y >= maxBuildY
                || view.materialAt(localX, y + 1, localZ)
                != LodTerrainSnapshot.BlockMaterial.FLUID;
    }

    private static boolean canSeeSky(SnapshotView view, int localX, int fromY, int localZ, int maxBuildY) {
        for (int y = fromY; y <= maxBuildY; y++) {
            if (view.materialAt(localX, y, localZ).isOccluding()) {
                return false;
            }
        }
        return true;
    }

    private static LodTerrainCell.Type classify(
            int contentBlocks,
            float solidRatio,
            float leafRatio,
            float fluidRatio,
            float surfaceCoverage
    ) {
        // A 4x4x4 cell containing one newly placed block has a ratio of only 1/64.
        // Treating every ratio below 5% as empty silently discarded such live edits from
        // both the IR background and the viewer. Occupancy is already represented by the
        // exact 2m subcell mask, so only a genuinely content-free cell is empty.
        if (contentBlocks == 0) {
            return LodTerrainCell.Type.EMPTY;
        }
        if (fluidRatio >= solidRatio && fluidRatio >= leafRatio) {
            return LodTerrainCell.Type.FLUID;
        }
        if (leafRatio > 0.35f && surfaceCoverage < 0.25f) {
            return LodTerrainCell.Type.CANOPY;
        }
        if (surfaceCoverage > 0.25f) {
            return LodTerrainCell.Type.SURFACE;
        }
        if (solidRatio > 0.85f) {
            return LodTerrainCell.Type.SOLID;
        }
        return LodTerrainCell.Type.PARTIAL;
    }

    private record SnapshotView(
            int chunkX,
            int chunkZ,
            int minBuildHeight,
            int maxBuildHeightExclusive,
            Map<Integer, LodTerrainSnapshot.Section> sections,
            boolean completeSkyColumns
    ) {
        static SnapshotView from(
                int chunkX,
                int chunkZ,
                int minBuildHeight,
                int maxBuildHeightExclusive,
                List<LodTerrainSnapshot.Section> sections,
                boolean completeSkyColumns
        ) {
            Map<Integer, LodTerrainSnapshot.Section> bySectionY = new HashMap<>();
            for (LodTerrainSnapshot.Section section : sections) {
                bySectionY.put(section.sectionY(), section);
            }
            return new SnapshotView(
                    chunkX,
                    chunkZ,
                    minBuildHeight,
                    maxBuildHeightExclusive,
                    bySectionY,
                    completeSkyColumns
            );
        }

        LodTerrainSnapshot.BlockMaterial materialAt(int localX, int y, int localZ) {
            if (y < minBuildHeight || y >= maxBuildHeightExclusive) {
                return LodTerrainSnapshot.BlockMaterial.AIR;
            }
            LodTerrainSnapshot.Section section = sections.get(Math.floorDiv(y, 16));
            if (section == null) {
                return LodTerrainSnapshot.BlockMaterial.AIR;
            }
            return section.materialAt(localX, Math.floorMod(y, 16), localZ);
        }
    }
}
