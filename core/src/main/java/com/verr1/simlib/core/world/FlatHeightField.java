package com.verr1.simlib.core.world;


import com.verr1.simlib.core.sensor.SensorMaterialCode;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Compact flat height field for terrain occlusion, stored as a map of fixed-size
 * 512x512-block regions. Each 2m XZ column stores ground surface height plus one overhang
 * interval; a sparse world only allocates the regions it actually touches, and a single
 * column edit only rebuilds its own region.
 */
public final class FlatHeightField {
    public static final short NO_TERRAIN = Short.MIN_VALUE;
    public static final short NO_OVERHANG_MIN = 32767;
    public static final short NO_OVERHANG_MAX = Short.MIN_VALUE;
    private static final int SUBCELL_SIZE = 2;
    private static final int CELL_SIZE = LodTerrainChunk.DEFAULT_CELL_SIZE;
    private static final int LOCAL_BITS = 17;
    private static final int LOCAL_MASK = (1 << LOCAL_BITS) - 1;
    private static final int MAX_REGION_ORDINAL = 1 << 14;
    private static final AtomicLong REGION_OVERFLOW_WARNINGS = new AtomicLong();
    private static final System.Logger LOGGER = System.getLogger(FlatHeightField.class.getName());

    /** Union bounds of all non-empty regions, in 2m subcells. Used as a fast-reject box. */
    public final int originSubcellX;
    public final int originSubcellZ;
    public final int sizeX;
    public final int sizeZ;

    private final Map<Long, FlatHeightFieldRegion> regions;
    private final FlatHeightFieldRegion[] regionByOrdinal;
    private final Map<Long, Integer> ordinalByKey;
    private final boolean exactSubcellsAvailable;

    /** Legacy dense-array constructor used by simulation benchmarks. */
    public FlatHeightField(
            int originSubcellX,
            int originSubcellZ,
            int sizeX,
            int sizeZ,
            int[] columns,
            float[] opaqueRatios
    ) {
        this(
                originSubcellX, originSubcellZ, sizeX, sizeZ,
                sliceLegacyRegions(
                        originSubcellX, originSubcellZ, sizeX, sizeZ,
                        columns, legacyProperties(columns, opaqueRatios)
                )
        );
    }

    private FlatHeightField(
            int originSubcellX,
            int originSubcellZ,
            int sizeX,
            int sizeZ,
            Map<Long, FlatHeightFieldRegion> regions
    ) {
        this.originSubcellX = originSubcellX;
        this.originSubcellZ = originSubcellZ;
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.regions = Map.copyOf(regions);
        List<Long> orderedKeys = new ArrayList<>(regions.keySet());
        orderedKeys.sort(Comparator
                .comparingLong((Long key) -> (int) (key & 0xFFFFFFFFL))
                .thenComparingLong(key -> key >>> 32));
        this.regionByOrdinal = new FlatHeightFieldRegion[orderedKeys.size()];
        this.ordinalByKey = new HashMap<>(orderedKeys.size());
        boolean anyExact = false;
        for (int ordinal = 0; ordinal < orderedKeys.size(); ordinal++) {
            long key = orderedKeys.get(ordinal);
            FlatHeightFieldRegion region = regions.get(key);
            regionByOrdinal[ordinal] = region;
            ordinalByKey.put(key, ordinal);
            anyExact |= region.hasExactSubcells();
        }
        this.exactSubcellsAvailable = anyExact;
    }

    public static FlatHeightField empty() {
        return new FlatHeightField(0, 0, 0, 0, Map.of());
    }

    public boolean isEmpty() {
        return regions.isEmpty();
    }

    public static FlatHeightField build(Collection<LodTerrainCell> terrainCells) {
        return buildFromSource(terrainCells::forEach);
    }

    public static FlatHeightField buildFromChunks(Collection<LodTerrainChunk> terrainChunks) {
        return buildFromSource(consumer -> {
            for (LodTerrainChunk chunk : terrainChunks) {
                chunk.cells().forEach(consumer);
            }
        });
    }

    private static FlatHeightField buildFromSource(CellSource source) {
        Bounds bounds = new Bounds();
        source.forEach(cell -> includeBounds(cell, bounds));
        if (bounds.empty()) {
            return empty();
        }
        int minRegionX = Math.floorDiv(bounds.minSubX, FlatHeightFieldRegion.REGION_SUBCELLS);
        int maxRegionX = Math.floorDiv(bounds.maxSubX, FlatHeightFieldRegion.REGION_SUBCELLS);
        int minRegionZ = Math.floorDiv(bounds.minSubZ, FlatHeightFieldRegion.REGION_SUBCELLS);
        int maxRegionZ = Math.floorDiv(bounds.maxSubZ, FlatHeightFieldRegion.REGION_SUBCELLS);
        Map<Long, List<LodTerrainCell>> cellsByRegion = new HashMap<>();
        source.forEach(cell -> {
            if (!cell.isRenderable()) {
                return;
            }
            int cellOriginX = cell.chunkX() * 16 + cell.localCellX() * CELL_SIZE;
            int cellOriginZ = cell.chunkZ() * 16 + cell.localCellZ() * CELL_SIZE;
            int subcellMask = cell.subcellMask();
            for (int sz = 0; sz < 2; sz++) {
                for (int sx = 0; sx < 2; sx++) {
                    if (!columnOccupied(subcellMask, sx, sz)) {
                        continue;
                    }
                    int subX = cellOriginX / SUBCELL_SIZE + sx;
                    int subZ = cellOriginZ / SUBCELL_SIZE + sz;
                    int regionX = Math.floorDiv(subX, FlatHeightFieldRegion.REGION_SUBCELLS);
                    int regionZ = Math.floorDiv(subZ, FlatHeightFieldRegion.REGION_SUBCELLS);
                    cellsByRegion.computeIfAbsent(regionKey(regionX, regionZ), ignored -> new ArrayList<>())
                            .add(cell);
                    break;
                }
            }
        });
        Map<Long, FlatHeightFieldRegion> regionMap = new HashMap<>();
        for (Map.Entry<Long, List<LodTerrainCell>> entry : cellsByRegion.entrySet()) {
            int regionX = (int) (entry.getKey() >>> 32);
            int regionZ = (int) (long) entry.getKey();
            regionMap.put(entry.getKey(), FlatHeightFieldRegion.build(regionX, regionZ, entry.getValue()));
        }
        return new FlatHeightField(
                minRegionX * FlatHeightFieldRegion.REGION_SUBCELLS,
                minRegionZ * FlatHeightFieldRegion.REGION_SUBCELLS,
                (maxRegionX - minRegionX + 1) * FlatHeightFieldRegion.REGION_SUBCELLS,
                (maxRegionZ - minRegionZ + 1) * FlatHeightFieldRegion.REGION_SUBCELLS,
                regionMap
        );
    }

    private static void includeBounds(LodTerrainCell cell, Bounds bounds) {
        if (!cell.isRenderable()) {
            return;
        }
        int cellOriginX = cell.chunkX() * 16 + cell.localCellX() * CELL_SIZE;
        int cellOriginZ = cell.chunkZ() * 16 + cell.localCellZ() * CELL_SIZE;
        int subcellMask = cell.subcellMask();
        bounds.occupiedSubcells += Integer.bitCount(subcellMask);
        for (int sz = 0; sz < 2; sz++) {
            for (int sx = 0; sx < 2; sx++) {
                if (!columnOccupied(subcellMask, sx, sz)) {
                    continue;
                }
                bounds.include(cellOriginX / SUBCELL_SIZE + sx, cellOriginZ / SUBCELL_SIZE + sz);
            }
        }
    }

    private static Map<Long, FlatHeightFieldRegion> sliceLegacyRegions(
            int originX,
            int originZ,
            int sizeX,
            int sizeZ,
            int[] columns,
            short[] properties
    ) {
        int minRegionX = Math.floorDiv(originX, FlatHeightFieldRegion.REGION_SUBCELLS);
        int maxRegionX = Math.floorDiv(originX + sizeX - 1, FlatHeightFieldRegion.REGION_SUBCELLS);
        int minRegionZ = Math.floorDiv(originZ, FlatHeightFieldRegion.REGION_SUBCELLS);
        int maxRegionZ = Math.floorDiv(originZ + sizeZ - 1, FlatHeightFieldRegion.REGION_SUBCELLS);
        Map<Long, FlatHeightFieldRegion> result = new HashMap<>();
        for (int regionZ = minRegionZ; regionZ <= maxRegionZ; regionZ++) {
            for (int regionX = minRegionX; regionX <= maxRegionX; regionX++) {
                int[] cols = new int[FlatHeightFieldRegion.REGION_SUBCELLS * FlatHeightFieldRegion.REGION_SUBCELLS * 2];
                short[] props = new short[cols.length];
                boolean any = false;
                for (int lz = 0; lz < FlatHeightFieldRegion.REGION_SUBCELLS; lz++) {
                    int subZ = regionZ * FlatHeightFieldRegion.REGION_SUBCELLS + lz;
                    int dz = subZ - originZ;
                    if (dz < 0 || dz >= sizeZ) {
                        continue;
                    }
                    for (int lx = 0; lx < FlatHeightFieldRegion.REGION_SUBCELLS; lx++) {
                        int subX = regionX * FlatHeightFieldRegion.REGION_SUBCELLS + lx;
                        int dx = subX - originX;
                        if (dx < 0 || dx >= sizeX) {
                            continue;
                        }
                        int local = (lz * FlatHeightFieldRegion.REGION_SUBCELLS + lx) * 2;
                        int legacy = (dz * sizeX + dx) * 2;
                        cols[local] = columns[legacy];
                        cols[local + 1] = columns[legacy + 1];
                        props[local] = properties[legacy];
                        props[local + 1] = properties[legacy + 1];
                        any = true;
                    }
                }
                if (any) {
                    result.put(
                            regionKey(regionX, regionZ),
                            FlatHeightFieldRegion.ofDense(regionX, regionZ, cols, props)
                    );
                }
            }
        }
        return result;
    }

    /**
     * Column handle: {@code (regionOrdinal << 17) | localColumnIndex}. Local column indices
     * need 17 bits (max {@code 131070}); ordinals are stable within one immutable field.
     */
    public int colIndex(int subX, int subZ) {
        int regionX = Math.floorDiv(subX, FlatHeightFieldRegion.REGION_SUBCELLS);
        int regionZ = Math.floorDiv(subZ, FlatHeightFieldRegion.REGION_SUBCELLS);
        Integer ordinal = ordinalByKey.get(regionKey(regionX, regionZ));
        if (ordinal == null) {
            return -1;
        }
        if (ordinal >= MAX_REGION_ORDINAL) {
            if (REGION_OVERFLOW_WARNINGS.incrementAndGet() == 1L) {
                LOGGER.log(System.Logger.Level.WARNING,
                        "flat height field exceeded " + MAX_REGION_ORDINAL + " regions; distant columns are dropped");
            }
            return -1;
        }
        int local = regionByOrdinal[ordinal].localIndex(subX, subZ);
        if (local < 0) {
            return -1;
        }
        return (ordinal << LOCAL_BITS) | local;
    }

    FlatHeightFieldRegion regionOf(int columnHandle) {
        if (columnHandle < 0) {
            return null;
        }
        int ordinal = columnHandle >>> LOCAL_BITS;
        return ordinal < regionByOrdinal.length ? regionByOrdinal[ordinal] : null;
    }

    int localOf(int columnHandle) {
        return columnHandle & LOCAL_MASK;
    }

    FlatHeightFieldRegion regionAt(int regionX, int regionZ) {
        return regions.get(regionKey(regionX, regionZ));
    }

    Collection<FlatHeightFieldRegion> regions() {
        return regions.values();
    }

    Map<Long, FlatHeightFieldRegion> regionSnapshot() {
        return new HashMap<>(regions);
    }

    /** Copy-on-write replacement of a subset of regions; the returned field is immutable. */
    FlatHeightField withRegions(Map<Long, FlatHeightFieldRegion> nextRegions) {
        if (nextRegions.isEmpty()) {
            return empty();
        }
        int minRegionX = Integer.MAX_VALUE;
        int maxRegionX = Integer.MIN_VALUE;
        int minRegionZ = Integer.MAX_VALUE;
        int maxRegionZ = Integer.MIN_VALUE;
        for (long key : nextRegions.keySet()) {
            int regionX = (int) (key >>> 32);
            int regionZ = (int) key;
            minRegionX = Math.min(minRegionX, regionX);
            maxRegionX = Math.max(maxRegionX, regionX);
            minRegionZ = Math.min(minRegionZ, regionZ);
            maxRegionZ = Math.max(maxRegionZ, regionZ);
        }
        return new FlatHeightField(
                minRegionX * FlatHeightFieldRegion.REGION_SUBCELLS,
                minRegionZ * FlatHeightFieldRegion.REGION_SUBCELLS,
                (maxRegionX - minRegionX + 1) * FlatHeightFieldRegion.REGION_SUBCELLS,
                (maxRegionZ - minRegionZ + 1) * FlatHeightFieldRegion.REGION_SUBCELLS,
                nextRegions
        );
    }

    public float opaqueRatio(int subX, int subZ) {
        int handle = colIndex(subX, subZ);
        if (handle < 0) {
            return 0.0f;
        }
        return Math.max(opaqueRatio(handle, false), opaqueRatio(handle, true));
    }

    public float opaqueRatio(int columnHandle, boolean upper) {
        FlatHeightFieldRegion region = regionOf(columnHandle);
        return region == null ? 0.0f : region.opaqueRatioAt(localOf(columnHandle), upper);
    }

    public String materialIdAt(double worldX, double worldY, double worldZ) {
        int subX = Math.floorDiv((int) Math.floor(worldX), SUBCELL_SIZE);
        int subY = Math.floorDiv((int) Math.floor(worldY), SUBCELL_SIZE);
        int subZ = Math.floorDiv((int) Math.floor(worldZ), SUBCELL_SIZE);
        int handle = colIndex(subX, subZ);
        if (handle < 0) {
            return SensorMaterialProfile.DEFAULT_ID;
        }
        FlatHeightFieldRegion region = regionOf(handle);
        int local = localOf(handle);
        if (region.hasExactSubcells()) {
            short property = region.exactPropertyAt(local, subY);
            if (property != 0) {
                return SensorMaterialCode.decode(decodeMaterial(property));
            }
        }
        boolean upper = false;
        if (subY < region.terrainYMinAt(local) || subY > region.terrainYMaxAt(local)) {
            upper = subY >= region.overhangMinAt(local) && subY <= region.overhangMaxAt(local);
        }
        return region.materialAt(local, upper);
    }

    public boolean hasExactSubcells() {
        return exactSubcellsAvailable;
    }

    public float exactOpaqueRatio(int subcellX, int subcellY, int subcellZ) {
        if (!exactSubcellsAvailable || !canPackExactSubcell(subcellX, subcellY, subcellZ)) {
            return 0.0f;
        }
        int handle = colIndex(subcellX, subcellZ);
        if (handle < 0) {
            return 0.0f;
        }
        return exactOpaqueRatio(handle, subcellY);
    }

    float exactOpaqueRatio(int columnHandle, int subcellY) {
        FlatHeightFieldRegion region = regionOf(columnHandle);
        return region == null ? 0.0f : region.exactOpaqueRatioAt(localOf(columnHandle), subcellY);
    }

    public short terrainYMinAt(int columnHandle) {
        FlatHeightFieldRegion region = regionOf(columnHandle);
        return region == null ? NO_TERRAIN : region.terrainYMinAt(localOf(columnHandle));
    }

    public short terrainYMaxAt(int columnHandle) {
        FlatHeightFieldRegion region = regionOf(columnHandle);
        return region == null ? NO_TERRAIN : region.terrainYMaxAt(localOf(columnHandle));
    }

    public short overhangMinAt(int columnHandle) {
        FlatHeightFieldRegion region = regionOf(columnHandle);
        return region == null ? NO_OVERHANG_MIN : region.overhangMinAt(localOf(columnHandle));
    }

    public short overhangMaxAt(int columnHandle) {
        FlatHeightFieldRegion region = regionOf(columnHandle);
        return region == null ? NO_OVERHANG_MAX : region.overhangMaxAt(localOf(columnHandle));
    }

    public long estimatedBytes() {
        long total = 0L;
        for (FlatHeightFieldRegion region : regions.values()) {
            total += region.estimatedBytes();
        }
        return total;
    }

    public static int packColumn(short low, short high) {
        return (low & 0xFFFF) | ((high & 0xFFFF) << 16);
    }

    public static short terrainYMin(int[] columns, int index) {
        return (short) (columns[index] & 0xFFFF);
    }

    public static short terrainYMax(int[] columns, int index) {
        return (short) ((columns[index] >>> 16) & 0xFFFF);
    }

    public static short overhangMin(int[] columns, int index) {
        return (short) (columns[index + 1] & 0xFFFF);
    }

    public static short overhangMax(int[] columns, int index) {
        return (short) ((columns[index + 1] >>> 16) & 0xFFFF);
    }

    private static long regionKey(int regionX, int regionZ) {
        return ((long) regionX << 32) | (regionZ & 0xFFFFFFFFL);
    }

    private static short[] legacyProperties(int[] columns, float[] opaqueRatios) {
        short[] result = new short[columns.length];
        for (int index = 0; index < result.length; index++) {
            int sourceIndex = opaqueRatios.length == columns.length ? index : index / 2;
            float opacity = sourceIndex < opaqueRatios.length ? opaqueRatios[sourceIndex] : 0.0f;
            result[index] = packProperty(opacity, SensorMaterialCode.ROCK);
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

    private static boolean canPackExactSubcell(int x, int y, int z) {
        return x >= EXACT_XZ_MIN && x <= EXACT_XZ_MAX
                && y >= EXACT_Y_MIN && y <= EXACT_Y_MAX
                && z >= EXACT_XZ_MIN && z <= EXACT_XZ_MAX;
    }

    private static boolean columnOccupied(int subcellMask, int sx, int sz) {
        int bitBase = sx | (sz << 2);
        return ((subcellMask >> bitBase) & 1) != 0
                || ((subcellMask >> (bitBase | (1 << 1))) & 1) != 0;
    }

    @FunctionalInterface
    private interface CellSource {
        void forEach(Consumer<LodTerrainCell> consumer);
    }

    private static final class Bounds {
        int minSubX = Integer.MAX_VALUE;
        int maxSubX = Integer.MIN_VALUE;
        int minSubZ = Integer.MAX_VALUE;
        int maxSubZ = Integer.MIN_VALUE;
        long occupiedSubcells;

        void include(int subX, int subZ) {
            minSubX = Math.min(minSubX, subX);
            maxSubX = Math.max(maxSubX, subX);
            minSubZ = Math.min(minSubZ, subZ);
            maxSubZ = Math.max(maxSubZ, subZ);
        }

        boolean empty() {
            return minSubX == Integer.MAX_VALUE;
        }
    }
}
