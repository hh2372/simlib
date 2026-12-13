package com.verr1.simlib.core.world;


import com.verr1.simlib.core.sensor.SensorMaterialCode;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;

import java.util.Arrays;
import java.util.Collection;

/**
 * One 512x512-block region of the flat height field: 256x256 2m columns stored as a dense
 * fixed-size array. Regions are immutable once published; the owning {@link FlatHeightField}
 * replaces whole regions copy-on-write so concurrent readers never see partial terrain.
 */
final class FlatHeightFieldRegion {
    static final int REGION_SUBCELLS = 256;
    static final int REGION_BLOCKS = 512;
    static final int TILE16_PER_SIDE = REGION_SUBCELLS / 8;
    static final int TILE64_PER_SIDE = TILE16_PER_SIDE / 4;

    private static final int SUBCELL_SIZE = 2;
    private static final int CELL_SIZE = LodTerrainChunk.DEFAULT_CELL_SIZE;

    final int regionX;
    final int regionZ;
    private final int[] columns;
    private final short[] surfaceProperties;
    private final int[] exactColumnOffsets;
    private final short[] exactSubcellYs;
    private final short[] exactSubcellProperties;
    private final boolean exactSubcellsAvailable;
    private final short[] tileMax16;
    private final short[] tileMax64;
    private final short maxSubcellY;

    private FlatHeightFieldRegion(
            int regionX,
            int regionZ,
            int[] columns,
            short[] surfaceProperties,
            int[] exactColumnOffsets,
            short[] exactSubcellYs,
            short[] exactSubcellProperties,
            boolean exactSubcellsAvailable
    ) {
        this.regionX = regionX;
        this.regionZ = regionZ;
        this.columns = columns;
        this.surfaceProperties = surfaceProperties;
        this.exactColumnOffsets = exactColumnOffsets;
        this.exactSubcellYs = exactSubcellYs;
        this.exactSubcellProperties = exactSubcellProperties;
        this.exactSubcellsAvailable = exactSubcellsAvailable;
        this.tileMax16 = new short[TILE16_PER_SIDE * TILE16_PER_SIDE];
        this.tileMax64 = new short[TILE64_PER_SIDE * TILE64_PER_SIDE];
        Arrays.fill(tileMax16, FlatHeightField.NO_TERRAIN);
        Arrays.fill(tileMax64, FlatHeightField.NO_TERRAIN);
        buildTiles();
        short maxY = FlatHeightField.NO_TERRAIN;
        for (short tileMax : tileMax64) {
            maxY = (short) Math.max(maxY, tileMax);
        }
        // Exact islands are authoritative, including canopy masks at their cell position.
        for (short exactY : exactSubcellYs) {
            maxY = (short) Math.max(maxY, exactY);
        }
        this.maxSubcellY = maxY;
    }

    /** Builds one region from the renderable terrain cells whose chunks fall inside it. */
    static FlatHeightFieldRegion build(int regionX, int regionZ, Collection<LodTerrainCell> cells) {
        int originX = regionX * REGION_SUBCELLS;
        int originZ = regionZ * REGION_SUBCELLS;
        int[] cols = new int[REGION_SUBCELLS * REGION_SUBCELLS * 2];
        float[] opqs = new float[cols.length];
        byte[] materials = new byte[cols.length];
        long expectedExact = 0L;
        for (int i = 0; i < cols.length; i += 2) {
            cols[i] = FlatHeightField.packColumn(FlatHeightField.NO_TERRAIN, FlatHeightField.NO_TERRAIN);
            cols[i + 1] = FlatHeightField.packColumn(
                    FlatHeightField.NO_OVERHANG_MIN, FlatHeightField.NO_OVERHANG_MAX
            );
            opqs[i] = 0.0f;
            opqs[i + 1] = 0.0f;
            materials[i] = (byte) SensorMaterialCode.ROCK;
            materials[i + 1] = (byte) SensorMaterialCode.ROCK;
        }
        for (LodTerrainCell cell : cells) {
            if (cell.isRenderable()) {
                expectedExact += Integer.bitCount(cell.subcellMask());
            }
        }
        ExactSubcellTable exactSubcells = new ExactSubcellTable(expectedExact);
        for (LodTerrainCell cell : cells) {
            addCell(cell, originX, originZ, cols, opqs, materials);
            addExactSubcells(cell, exactSubcells);
        }
        ExactColumnTable exactColumns = ExactColumnTable.build(
                exactSubcells, originX, originZ
        );
        return new FlatHeightFieldRegion(
                regionX, regionZ, cols, packProperties(opqs, materials),
                exactColumns.offsets, exactColumns.ys, exactColumns.properties, true
        );
    }

    /** Builds one region from a dense legacy array slice (simulation benchmarks). */
    static FlatHeightFieldRegion ofDense(
            int regionX,
            int regionZ,
            int[] columns,
            short[] surfaceProperties
    ) {
        return new FlatHeightFieldRegion(
                regionX, regionZ, columns, surfaceProperties,
                new int[0], new short[0], new short[0], false
        );
    }

    /** Local dense column index for a world subcell, or -1 when outside this region. */
    int localIndex(int subX, int subZ) {
        int lx = subX - regionX * REGION_SUBCELLS;
        int lz = subZ - regionZ * REGION_SUBCELLS;
        if (lx < 0 || lx >= REGION_SUBCELLS || lz < 0 || lz >= REGION_SUBCELLS) {
            return -1;
        }
        return (lz * REGION_SUBCELLS + lx) * 2;
    }

    short terrainYMinAt(int localIndex) {
        return FlatHeightField.terrainYMin(columns, localIndex);
    }

    short terrainYMaxAt(int localIndex) {
        return FlatHeightField.terrainYMax(columns, localIndex);
    }

    short overhangMinAt(int localIndex) {
        return FlatHeightField.overhangMin(columns, localIndex);
    }

    short overhangMaxAt(int localIndex) {
        return FlatHeightField.overhangMax(columns, localIndex);
    }

    float opaqueRatioAt(int localIndex, boolean upper) {
        if (surfaceProperties.length == 0 || localIndex < 0) {
            return 0.0f;
        }
        int propertyIndex = localIndex + (upper ? 1 : 0);
        return propertyIndex < surfaceProperties.length
                ? decodeOpacity(surfaceProperties[propertyIndex])
                : 0.0f;
    }

    boolean hasExactSubcells() {
        return exactSubcellsAvailable;
    }

    float exactOpaqueRatioAt(int localIndex, int subcellY) {
        return decodeOpacity(exactPropertyAt(localIndex, subcellY));
    }

    short exactPropertyAt(int localIndex, int subcellY) {
        if (!exactSubcellsAvailable || exactSubcellYs.length == 0
                || localIndex < 0 || localIndex >= columns.length || (localIndex & 1) != 0
                || subcellY < EXACT_Y_MIN || subcellY > EXACT_Y_MAX) {
            return 0;
        }
        int column = localIndex >>> 1;
        int low = exactColumnOffsets[column];
        int high = exactColumnOffsets[column + 1] - 1;
        if (low > high || subcellY < exactSubcellYs[low] || subcellY > exactSubcellYs[high]) {
            return 0;
        }
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int candidateY = exactSubcellYs[middle];
            if (candidateY < subcellY) {
                low = middle + 1;
            } else if (candidateY > subcellY) {
                high = middle - 1;
            } else {
                return exactSubcellProperties[middle];
            }
        }
        return 0;
    }

    String materialAt(int localIndex, boolean upper) {
        int propertyIndex = localIndex + (upper ? 1 : 0);
        return propertyIndex < surfaceProperties.length
                ? SensorMaterialCode.decode(decodeMaterial(surfaceProperties[propertyIndex]))
                : SensorMaterialProfile.DEFAULT_ID;
    }

    short tileMax16At(int localTileX, int localTileZ) {
        return tileMax16[localTileZ * TILE16_PER_SIDE + localTileX];
    }

    short tileMax64At(int localTileX, int localTileZ) {
        return tileMax64[localTileZ * TILE64_PER_SIDE + localTileX];
    }

    short maxSubcellY() {
        return maxSubcellY;
    }

    long estimatedBytes() {
        return (long) columns.length * Integer.BYTES
                + (long) surfaceProperties.length * Short.BYTES
                + (long) exactColumnOffsets.length * Integer.BYTES
                + (long) exactSubcellYs.length * Short.BYTES
                + (long) exactSubcellProperties.length * Short.BYTES
                + (long) tileMax16.length * Short.BYTES
                + (long) tileMax64.length * Short.BYTES;
    }

    private void buildTiles() {
        for (int lz = 0; lz < REGION_SUBCELLS; lz++) {
            for (int lx = 0; lx < REGION_SUBCELLS; lx++) {
                int ci = (lz * REGION_SUBCELLS + lx) * 2;
                short colMax = FlatHeightField.terrainYMax(columns, ci);
                short overhangMax = FlatHeightField.overhangMax(columns, ci);
                if (overhangMax != FlatHeightField.NO_OVERHANG_MAX && overhangMax > colMax) {
                    colMax = overhangMax;
                }
                if (colMax == FlatHeightField.NO_TERRAIN) {
                    continue;
                }
                int tile16Index = (lz >> 3) * TILE16_PER_SIDE + (lx >> 3);
                if (colMax > tileMax16[tile16Index]) {
                    tileMax16[tile16Index] = colMax;
                }
            }
        }
        for (int tz = 0; tz < TILE16_PER_SIDE; tz++) {
            for (int tx = 0; tx < TILE16_PER_SIDE; tx++) {
                short value = tileMax16[tz * TILE16_PER_SIDE + tx];
                if (value == FlatHeightField.NO_TERRAIN) {
                    continue;
                }
                int tile64Index = (tz >> 2) * TILE64_PER_SIDE + (tx >> 2);
                if (value > tileMax64[tile64Index]) {
                    tileMax64[tile64Index] = value;
                }
            }
        }
    }

    private static void addExactSubcells(LodTerrainCell cell, ExactSubcellTable exactSubcells) {
        if (!cell.isRenderable()) {
            return;
        }
        int baseSubcellX = Math.floorDiv(cell.chunkX() * 16 + cell.localCellX() * CELL_SIZE, SUBCELL_SIZE);
        int baseSubcellY = Math.floorDiv(cell.cellY() * CELL_SIZE, SUBCELL_SIZE);
        int baseSubcellZ = Math.floorDiv(cell.chunkZ() * 16 + cell.localCellZ() * CELL_SIZE, SUBCELL_SIZE);
        int mask = cell.subcellMask();
        float effectiveOpacity = cell.type() == LodTerrainCell.Type.SURFACE
                || cell.type() == LodTerrainCell.Type.PARTIAL
                || cell.type() == LodTerrainCell.Type.FLUID
                ? 1.0f
                : cell.opaqueRatio();
        for (int sx = 0; sx < 2; sx++) {
            for (int sy = 0; sy < 2; sy++) {
                for (int sz = 0; sz < 2; sz++) {
                    int bit = sx | (sy << 1) | (sz << 2);
                    if ((mask & (1 << bit)) == 0) {
                        continue;
                    }
                    exactSubcells.put(
                            baseSubcellX + sx,
                            baseSubcellY + sy,
                            baseSubcellZ + sz,
                            effectiveOpacity,
                            cell.materialId()
                    );
                }
            }
        }
    }

    private static void addCell(
            LodTerrainCell cell,
            int originX,
            int originZ,
            int[] columns,
            float[] opaqueRatios,
            byte[] materials
    ) {
        if (!cell.isRenderable()) {
            return;
        }
        int cellOriginX = cell.chunkX() * 16 + cell.localCellX() * CELL_SIZE;
        int cellOriginZ = cell.chunkZ() * 16 + cell.localCellZ() * CELL_SIZE;
        int subcellMask = cell.subcellMask();
        int cellBaseY = cell.cellY() * CELL_SIZE;

        for (int sz = 0; sz < 2; sz++) {
            for (int sx = 0; sx < 2; sx++) {
                int bitBase = sx | (sz << 2);
                short minY = Short.MAX_VALUE;
                short maxY = Short.MIN_VALUE;
                for (int sy = 0; sy < 2; sy++) {
                    if (((subcellMask >> (bitBase | (sy << 1))) & 1) == 0) {
                        continue;
                    }
                    int subY = Math.floorDiv(cellBaseY, SUBCELL_SIZE) + sy;
                    minY = (short) Math.min((int) minY, subY);
                    maxY = (short) Math.max((int) maxY, subY);
                }
                if (minY == Short.MAX_VALUE) {
                    continue;
                }

                if (cell.type() == LodTerrainCell.Type.CANOPY && cell.surfaceYMin() > cellBaseY) {
                    minY = clampToShort(Math.floorDiv(cell.surfaceYMin(), SUBCELL_SIZE));
                    maxY = clampToShort(Math.floorDiv(cell.surfaceYMax(), SUBCELL_SIZE));
                }

                int subX = cellOriginX / SUBCELL_SIZE + sx;
                int subZ = cellOriginZ / SUBCELL_SIZE + sz;
                int idx = (subZ - originZ) * REGION_SUBCELLS + (subX - originX);
                if (idx < 0 || idx >= REGION_SUBCELLS * REGION_SUBCELLS) {
                    continue;
                }
                idx *= 2;
                float effectiveOpacity = cell.type() == LodTerrainCell.Type.SURFACE
                        || cell.type() == LodTerrainCell.Type.PARTIAL
                        || cell.type() == LodTerrainCell.Type.FLUID
                        ? 1.0f
                        : cell.opaqueRatio();
                mergeColumn(columns, opaqueRatios, idx, minY, maxY, effectiveOpacity);
                assignDominantMaterial(
                        columns, opaqueRatios, materials, idx, minY, maxY,
                        effectiveOpacity, SensorMaterialCode.encode(cell.materialId())
                );
            }
        }
    }

    private static void assignDominantMaterial(
            int[] columns,
            float[] opacities,
            byte[] materials,
            int index,
            short minY,
            short maxY,
            float candidateOpacity,
            int materialCode
    ) {
        if (overlaps(FlatHeightField.terrainYMin(columns, index), FlatHeightField.terrainYMax(columns, index), minY, maxY)
                && candidateOpacity + 1.0e-6f >= intervalOpacity(opacities, index, false)) {
            materials[index] = (byte) materialCode;
        }
        if (FlatHeightField.overhangMin(columns, index) != FlatHeightField.NO_OVERHANG_MIN
                && overlaps(FlatHeightField.overhangMin(columns, index), FlatHeightField.overhangMax(columns, index), minY, maxY)
                && candidateOpacity + 1.0e-6f >= intervalOpacity(opacities, index, true)) {
            materials[index + 1] = (byte) materialCode;
        }
    }

    private static boolean overlaps(short aMin, short aMax, short bMin, short bMax) {
        return aMin != FlatHeightField.NO_TERRAIN && aMax >= bMin && bMax >= aMin;
    }

    private static void mergeColumn(
            int[] columns,
            float[] opaqueRatios,
            int index,
            short intervalMin,
            short intervalMax,
            float opaqueRatio
    ) {
        if (intervalMin == FlatHeightField.NO_TERRAIN || intervalMax == FlatHeightField.NO_TERRAIN) {
            return;
        }
        float opacity = Math.max(0.0f, Math.min(1.0f, opaqueRatio));
        short groundMin = FlatHeightField.terrainYMin(columns, index);
        short groundMax = FlatHeightField.terrainYMax(columns, index);
        if (groundMin == FlatHeightField.NO_TERRAIN) {
            setGround(columns, opaqueRatios, index, intervalMin, intervalMax, opacity);
            return;
        }

        short upperMin = FlatHeightField.overhangMin(columns, index);
        short upperMax = FlatHeightField.overhangMax(columns, index);
        if (intervalsTouch(groundMin, groundMax, intervalMin, intervalMax)) {
            setGround(
                    columns, opaqueRatios, index,
                    (short) Math.min((int) groundMin, (int) intervalMin),
                    (short) Math.max((int) groundMax, (int) intervalMax),
                    Math.max(intervalOpacity(opaqueRatios, index, false), opacity)
            );
            mergeGroundAndUpperIfTouching(columns, opaqueRatios, index);
            return;
        }

        if (upperMin == FlatHeightField.NO_OVERHANG_MIN) {
            if (intervalMax < groundMin) {
                setUpper(
                        columns, opaqueRatios, index,
                        groundMin, groundMax, intervalOpacity(opaqueRatios, index, false)
                );
                setGround(columns, opaqueRatios, index, intervalMin, intervalMax, opacity);
            } else {
                setUpper(columns, opaqueRatios, index, intervalMin, intervalMax, opacity);
            }
            return;
        }

        if (intervalsTouch(upperMin, upperMax, intervalMin, intervalMax)) {
            setUpper(
                    columns, opaqueRatios, index,
                    (short) Math.min((int) upperMin, (int) intervalMin),
                    (short) Math.max((int) upperMax, (int) intervalMax),
                    Math.max(intervalOpacity(opaqueRatios, index, true), opacity)
            );
            mergeGroundAndUpperIfTouching(columns, opaqueRatios, index);
            return;
        }

        float groundOpacity = intervalOpacity(opaqueRatios, index, false);
        float upperOpacity = intervalOpacity(opaqueRatios, index, true);
        if (intervalMax < groundMin) {
            int newGroundGap = groundMin - intervalMax - 1;
            int existingGap = upperMin - groundMax - 1;
            if (newGroundGap <= existingGap) {
                setGround(columns, opaqueRatios, index, intervalMin, groundMax, Math.max(opacity, groundOpacity));
            } else {
                setGround(columns, opaqueRatios, index, intervalMin, intervalMax, opacity);
                setUpper(columns, opaqueRatios, index, groundMin, upperMax, Math.max(groundOpacity, upperOpacity));
            }
        } else if (intervalMin > upperMax) {
            int existingGap = upperMin - groundMax - 1;
            int upperNewGap = intervalMin - upperMax - 1;
            if (upperNewGap <= existingGap) {
                setUpper(columns, opaqueRatios, index, upperMin, intervalMax, Math.max(upperOpacity, opacity));
            } else {
                setGround(columns, opaqueRatios, index, groundMin, upperMax, Math.max(groundOpacity, upperOpacity));
                setUpper(columns, opaqueRatios, index, intervalMin, intervalMax, opacity);
            }
        } else {
            int groundNewGap = intervalMin - groundMax - 1;
            int newUpperGap = upperMin - intervalMax - 1;
            if (groundNewGap <= newUpperGap) {
                setGround(columns, opaqueRatios, index, groundMin, intervalMax, Math.max(groundOpacity, opacity));
            } else {
                setUpper(columns, opaqueRatios, index, intervalMin, upperMax, Math.max(opacity, upperOpacity));
            }
        }
    }

    private static boolean intervalsTouch(short firstMin, short firstMax, short secondMin, short secondMax) {
        return (int) firstMax + 1 >= secondMin && (int) secondMax + 1 >= firstMin;
    }

    private static void mergeGroundAndUpperIfTouching(int[] columns, float[] opaqueRatios, int index) {
        short groundMin = FlatHeightField.terrainYMin(columns, index);
        short groundMax = FlatHeightField.terrainYMax(columns, index);
        short upperMin = FlatHeightField.overhangMin(columns, index);
        short upperMax = FlatHeightField.overhangMax(columns, index);
        if (upperMin == FlatHeightField.NO_OVERHANG_MIN || !intervalsTouch(groundMin, groundMax, upperMin, upperMax)) {
            return;
        }
        float opacity = Math.max(
                intervalOpacity(opaqueRatios, index, false),
                intervalOpacity(opaqueRatios, index, true)
        );
        setGround(columns, opaqueRatios, index, groundMin, upperMax, opacity);
        columns[index + 1] = FlatHeightField.packColumn(FlatHeightField.NO_OVERHANG_MIN, FlatHeightField.NO_OVERHANG_MAX);
        setIntervalOpacity(opaqueRatios, index, true, 0.0f);
    }

    private static void setGround(
            int[] columns, float[] opaqueRatios, int index,
            short min, short max, float opacity
    ) {
        columns[index] = FlatHeightField.packColumn(min, max);
        setIntervalOpacity(opaqueRatios, index, false, opacity);
    }

    private static void setUpper(
            int[] columns, float[] opaqueRatios, int index,
            short min, short max, float opacity
    ) {
        columns[index + 1] = FlatHeightField.packColumn(min, max);
        setIntervalOpacity(opaqueRatios, index, true, opacity);
    }

    private static void setIntervalOpacity(float[] opaqueRatios, int index, boolean upper, float opacity) {
        int opacityIndex = opaqueRatios.length == 0
                ? -1
                : (opaqueRatios.length > index + 1 ? index + (upper ? 1 : 0) : index / 2);
        if (opacityIndex >= 0 && opacityIndex < opaqueRatios.length) {
            opaqueRatios[opacityIndex] = opacity;
        }
    }

    private static float intervalOpacity(float[] opaqueRatios, int index, boolean upper) {
        if (opaqueRatios.length == 0) {
            return 0.0f;
        }
        int opacityIndex = opaqueRatios.length > index + 1 ? index + (upper ? 1 : 0) : index / 2;
        return opacityIndex >= 0 && opacityIndex < opaqueRatios.length ? opaqueRatios[opacityIndex] : 0.0f;
    }

    private static short clampToShort(int value) {
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }

    private static short[] packProperties(float[] opacities, byte[] materials) {
        short[] result = new short[opacities.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = packProperty(opacities[i], Byte.toUnsignedInt(materials[i]));
        }
        return result;
    }

    private static short packProperty(float opacity, int materialCode) {
        int quantized = Math.round(Math.max(0.0f, Math.min(1.0f, opacity)) * 255.0f);
        return (short) (quantized | ((materialCode & 0xff) << 8));
    }

    private static float decodeOpacity(short property) {
        return (property & 0xff) / 255.0f;
    }

    private static int decodeMaterial(short property) {
        return (property >>> 8) & 0xff;
    }

    private static final int EXACT_XZ_BITS = 26;
    private static final int EXACT_Y_BITS = 12;
    private static final int EXACT_XZ_MIN = -(1 << (EXACT_XZ_BITS - 1));
    private static final int EXACT_XZ_MAX = (1 << (EXACT_XZ_BITS - 1)) - 1;
    private static final int EXACT_Y_MIN = -(1 << (EXACT_Y_BITS - 1));
    private static final int EXACT_Y_MAX = (1 << (EXACT_Y_BITS - 1)) - 1;
    private static final long EXACT_XZ_MASK = (1L << EXACT_XZ_BITS) - 1L;
    private static final long EXACT_Y_MASK = (1L << EXACT_Y_BITS) - 1L;

    private static boolean canPackExactSubcell(int x, int y, int z) {
        return x >= EXACT_XZ_MIN && x <= EXACT_XZ_MAX
                && y >= EXACT_Y_MIN && y <= EXACT_Y_MAX
                && z >= EXACT_XZ_MIN && z <= EXACT_XZ_MAX;
    }

    private static long packExactSubcell(int x, int y, int z) {
        if (!canPackExactSubcell(x, y, z)) {
            throw new IllegalArgumentException("terrain subcell is outside exact hybrid range: " + x + ", " + y + ", " + z);
        }
        return ((long) x & EXACT_XZ_MASK) << (EXACT_Y_BITS + EXACT_XZ_BITS)
                | ((long) y & EXACT_Y_MASK) << EXACT_XZ_BITS
                | ((long) z & EXACT_XZ_MASK);
    }

    private static int unpackExactX(long key) {
        return signExtend((key >>> (EXACT_Y_BITS + EXACT_XZ_BITS)) & EXACT_XZ_MASK, EXACT_XZ_BITS);
    }

    private static int unpackExactY(long key) {
        return signExtend((key >>> EXACT_XZ_BITS) & EXACT_Y_MASK, EXACT_Y_BITS);
    }

    private static int unpackExactZ(long key) {
        return signExtend(key & EXACT_XZ_MASK, EXACT_XZ_BITS);
    }

    private static int signExtend(long value, int bits) {
        long signBit = 1L << (bits - 1);
        return (int) ((value ^ signBit) - signBit);
    }

    private static int mixToIndex(long value, int mask) {
        value ^= value >>> 33;
        value *= 0xff51afd7ed558ccdl;
        value ^= value >>> 33;
        value *= 0xc4ceb9fe1a85ec53l;
        value ^= value >>> 33;
        return ((int) value) & mask;
    }

    /** Primitive open-addressed table used while building the region's exact 2m occupancy. */
    private static final class ExactSubcellTable {
        final long[] keys;
        final short[] properties;
        final byte[] used;

        ExactSubcellTable(long expectedEntries) {
            long target = Math.max(2L, expectedEntries + expectedEntries / 2L + 1L);
            int capacity = 2;
            while (capacity < target) {
                if (capacity >= (1 << 30)) {
                    throw new IllegalArgumentException("too many exact terrain subcells: " + expectedEntries);
                }
                capacity <<= 1;
            }
            keys = new long[capacity];
            properties = new short[capacity];
            used = new byte[capacity];
        }

        void put(int x, int y, int z, float opaqueRatio, String materialId) {
            long key = packExactSubcell(x, y, z);
            int mask = keys.length - 1;
            int index = mixToIndex(key, mask);
            while (used[index] != 0) {
                if (keys[index] == key) {
                    float existingOpacity = decodeOpacity(properties[index]);
                    if (opaqueRatio >= existingOpacity) {
                        properties[index] = packProperty(
                                opaqueRatio, SensorMaterialCode.encode(materialId)
                        );
                    }
                    return;
                }
                index = (index + 1) & mask;
            }
            used[index] = 1;
            keys[index] = key;
            properties[index] = packProperty(opaqueRatio, SensorMaterialCode.encode(materialId));
        }
    }

    /**
     * Immutable column-local exact occupancy. A ray already knows its XZ column, so this avoids
     * probing the region-wide hash table for every traversed 2m voxel.
     */
    private static final class ExactColumnTable {
        final int[] offsets;
        final short[] ys;
        final short[] properties;

        private ExactColumnTable(int[] offsets, short[] ys, short[] properties) {
            this.offsets = offsets;
            this.ys = ys;
            this.properties = properties;
        }

        static ExactColumnTable build(
                ExactSubcellTable source,
                int originX,
                int originZ
        ) {
            int columnCount = REGION_SUBCELLS * REGION_SUBCELLS;
            int[] offsets = new int[columnCount + 1];
            int entryCount = 0;
            for (int index = 0; index < source.used.length; index++) {
                if (source.used[index] == 0) {
                    continue;
                }
                int column = columnIndex(source.keys[index], originX, originZ);
                if (column >= 0) {
                    offsets[column + 1]++;
                    entryCount++;
                }
            }
            for (int column = 0; column < columnCount; column++) {
                offsets[column + 1] += offsets[column];
            }

            int[] entries = new int[entryCount];
            int[] cursors = Arrays.copyOf(offsets, columnCount);
            for (int index = 0; index < source.used.length; index++) {
                if (source.used[index] == 0) {
                    continue;
                }
                long key = source.keys[index];
                int column = columnIndex(key, originX, originZ);
                if (column < 0) {
                    continue;
                }
                int destination = cursors[column]++;
                int sortableY = unpackExactY(key) - EXACT_Y_MIN;
                entries[destination] = (sortableY << 16) | Short.toUnsignedInt(source.properties[index]);
            }
            for (int column = 0; column < columnCount; column++) {
                Arrays.sort(entries, offsets[column], offsets[column + 1]);
            }
            short[] ys = new short[entryCount];
            short[] properties = new short[entryCount];
            for (int index = 0; index < entryCount; index++) {
                ys[index] = (short) ((entries[index] >>> 16) + EXACT_Y_MIN);
                properties[index] = (short) entries[index];
            }
            return new ExactColumnTable(offsets, ys, properties);
        }

        private static int columnIndex(
                long key,
                int originX,
                int originZ
        ) {
            int localX = unpackExactX(key) - originX;
            int localZ = unpackExactZ(key) - originZ;
            if (localX < 0 || localX >= REGION_SUBCELLS || localZ < 0 || localZ >= REGION_SUBCELLS) {
                return -1;
            }
            return localZ * REGION_SUBCELLS + localX;
        }

    }
}
