package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.world.LodTerrainCell;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Deterministic man-made structures for the guidance range: a bridge with piers crossing
 * a natural strait, plus a coastal port (quay platform, two breakwater arms and three
 * dock fingers). Placement is derived from the noise height model by deterministic scans,
 * so a given seed always produces the same layout; when the scan finds no suitable site
 * (seed-dependent) the corresponding structure is simply absent.
 *
 * <p>Structures are plain axis-aligned boxes. Baked terrain chunks emit them as real
 * SOLID/SURFACE cells (overhangs preserved: the bridge deck keeps the water cells below
 * it, piers replace the water column they stand in). Height-model queries
 * ({@link #structureTop}) report the highest box top per column, which is conservative
 * for overhangs: the simplified harness model treats the bridge deck as solid cover,
 * while missiles in the real baked world can still pass under it.
 */
public final class GuidanceStructures {

    /** One structure volume: axis-aligned box with a sensor material. */
    public record Box(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            String materialId, String kind
    ) {
        public boolean containsColumn(double x, double z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    public static final GuidanceStructures EMPTY = new GuidanceStructures(List.of());

    private static final double DECK_CLEARANCE = 10.0;
    private static final double DECK_THICKNESS = 4.0;
    private static final double PIER_SIZE = 8.0;
    private static final double PIER_SPACING = 32.0;
    private static final double QUAY_TOP = 3.0;
    private static final double BREAKWATER_TOP = 4.0;

    private final List<Box> boxes;

    public GuidanceStructures(List<Box> boxes) {
        this.boxes = List.copyOf(Objects.requireNonNull(boxes, "boxes"));
    }

    public List<Box> boxes() {
        return boxes;
    }

    public boolean isEmpty() {
        return boxes.isEmpty();
    }

    /** Highest structure top at column (x, z), or {@link Double#NaN} when none. */
    public double structureTop(double x, double z) {
        double top = Double.NaN;
        for (Box box : boxes) {
            if (box.containsColumn(x, z)) {
                top = Double.isNaN(top) ? box.maxY() : Math.max(top, box.maxY());
            }
        }
        return top;
    }

    /**
     * True when a box in this column occupies the water surface band (60–64 m): piers,
     * quays and breakwaters replace the water surface cell there, while an overhanging
     * bridge deck (bottom above the band) keeps the water below it.
     */
    public boolean occupiesWaterSurface(double x, double z) {
        for (Box box : boxes) {
            if (box.containsColumn(x, z) && box.minY() < 64.0 && box.maxY() > 60.0) {
                return true;
            }
        }
        return false;
    }

    /** Boxes whose footprint contains the column, ordered bottom to top. */
    public List<Box> columnBoxes(double x, double z) {
        List<Box> hit = new ArrayList<>(2);
        for (Box box : boxes) {
            if (box.containsColumn(x, z)) {
                hit.add(box);
            }
        }
        hit.sort((a, b) -> Double.compare(a.minY(), b.minY()));
        return hit;
    }

    /**
     * Generates the deterministic structure layout for a noise field. The bridge takes
     * the first strait found by the raster scan (row-major, -z to +z); the port takes
     * the first open coast; they never overlap (the port scan rejects sites near the
     * bridge).
     */
    public static GuidanceStructures generate(GuidanceHeightModel noise, double domainRadius) {
        Objects.requireNonNull(noise, "noise");
        List<Box> boxes = new ArrayList<>();
        double[] bridge = findStrait(noise, domainRadius);
        if (bridge != null) {
            addBridge(noise, boxes, bridge[0], bridge[1], bridge[2]);
        }
        double[] port = findOpenCoast(noise, domainRadius, bridge);
        if (port != null) {
            addPort(noise, boxes, port[0], port[1]);
        }
        return new GuidanceStructures(boxes);
    }

    /**
     * Scans rows along +X for a land-water-land pattern with a water gap in
     * [80, 320] m and genuine depth inside the gap. Returns {gapStartX, gapEndX, rowZ}
     * or null.
     */
    private static double[] findStrait(GuidanceHeightModel noise, double radius) {
        double seaLevel = noise.seaLevel();
        for (double rowZ = -radius * 0.8; rowZ <= radius * 0.8; rowZ += 96.0) {
            double landEndX = Double.NaN;
            boolean inWater = false;
            double gapStartX = Double.NaN;
            for (double x = -radius; x <= radius; x += 16.0) {
                boolean land = noise.isLand(x, rowZ);
                if (!inWater) {
                    if (land) {
                        landEndX = x;
                    } else if (!Double.isNaN(landEndX)) {
                        inWater = true;
                        gapStartX = x;
                    }
                } else if (land) {
                    double gap = x - gapStartX;
                    if (gap >= 80.0 && gap <= 320.0
                            && gapIsDeep(noise, gapStartX, x, rowZ, seaLevel)) {
                        return new double[]{gapStartX, x, rowZ};
                    }
                    inWater = false;
                    landEndX = x;
                }
            }
        }
        return null;
    }

    private static boolean gapIsDeep(
            GuidanceHeightModel noise, double startX, double endX, double z, double seaLevel
    ) {
        int deep = 0;
        int total = 0;
        for (double x = startX; x <= endX; x += 16.0) {
            total++;
            if (noise.terrainHeight(x, z) < seaLevel - 6.0) {
                deep++;
            }
        }
        return total > 0 && deep * 2 >= total;
    }

    private static void addBridge(
            GuidanceHeightModel noise, List<Box> boxes, double gapStartX, double gapEndX, double rowZ
    ) {
        double seaLevel = noise.seaLevel();
        double westTop = noise.terrainHeight(gapStartX - 16.0, rowZ);
        double eastTop = noise.terrainHeight(gapEndX + 16.0, rowZ);
        double deckBottom = Math.max(Math.max(westTop, eastTop), seaLevel + 4.0) + DECK_CLEARANCE;
        boxes.add(new Box(
                gapStartX - 24.0, deckBottom, rowZ - 5.0,
                gapEndX + 24.0, deckBottom + DECK_THICKNESS, rowZ + 5.0,
                SensorMaterialProfile.COMPOSITE_ID, "bridge-deck"
        ));
        for (double x = gapStartX + 8.0; x <= gapEndX - 8.0; x += PIER_SPACING) {
            if (noise.isLand(x, rowZ)) {
                continue;
            }
            double seabed = noise.terrainHeight(x, rowZ);
            boxes.add(new Box(
                    x - PIER_SIZE * 0.5, seabed, rowZ - PIER_SIZE * 0.5,
                    x + PIER_SIZE * 0.5, deckBottom, rowZ + PIER_SIZE * 0.5,
                    SensorMaterialProfile.ROCK_ID, "bridge-pier"
            ));
        }
    }

    /**
     * Scans a coarse grid for a land cell with open deep water to its +Z side.
     * Returns {landX, landZ} or null; sites within 300 m of the bridge are rejected.
     */
    private static double[] findOpenCoast(
            GuidanceHeightModel noise, double radius, double[] bridge
    ) {
        double seaLevel = noise.seaLevel();
        for (double z = -radius * 0.7; z <= radius * 0.7; z += 32.0) {
            for (double x = -radius * 0.7; x <= radius * 0.7; x += 32.0) {
                if (!noise.isLand(x, z)) {
                    continue;
                }
                if (noise.isLand(x, z + 64.0) || !noise.isLand(x - 32.0, z) || !noise.isLand(x + 32.0, z)) {
                    continue;
                }
                if (noise.terrainHeight(x, z + 192.0) >= seaLevel - 8.0) {
                    continue;
                }
                if (bridge != null && Math.abs(z - bridge[2]) < 300.0
                        && x > bridge[0] - 300.0 && x < bridge[1] + 300.0) {
                    continue;
                }
                return new double[]{x, z};
            }
        }
        return null;
    }

    private static void addPort(GuidanceHeightModel noise, List<Box> boxes, double landX, double landZ) {
        double seaLevel = noise.seaLevel();
        double coastZ = landZ;
        for (double z = landZ + 4.0; z <= landZ + 96.0; z += 4.0) {
            if (!noise.isLand(landX, z)) {
                coastZ = z;
                break;
            }
            coastZ = z;
        }
        double quayBottom = columnFloor(noise, landX - 64.0, landX + 64.0, coastZ - 8.0, coastZ + 40.0);
        boxes.add(new Box(
                landX - 64.0, quayBottom, coastZ - 8.0,
                landX + 64.0, seaLevel + QUAY_TOP, coastZ + 40.0,
                SensorMaterialProfile.COMPOSITE_ID, "port-quay"
        ));
        boxes.add(new Box(
                landX - 68.0, quayBottom, coastZ + 40.0,
                landX - 60.0, seaLevel + BREAKWATER_TOP, coastZ + 150.0,
                SensorMaterialProfile.ROCK_ID, "port-breakwater"
        ));
        boxes.add(new Box(
                landX + 60.0, quayBottom, coastZ + 40.0,
                landX + 68.0, seaLevel + BREAKWATER_TOP, coastZ + 150.0,
                SensorMaterialProfile.ROCK_ID, "port-breakwater"
        ));
        for (double fingerX : new double[]{landX - 40.0, landX, landX + 40.0}) {
            boxes.add(new Box(
                    fingerX - 4.0, quayBottom, coastZ + 40.0,
                    fingerX + 4.0, seaLevel + QUAY_TOP, coastZ + 96.0,
                    SensorMaterialProfile.COMPOSITE_ID, "port-dock"
            ));
        }
    }

    /** Lowest terrain elevation inside a rectangle (structure foundation depth). */
    private static double columnFloor(
            GuidanceHeightModel noise, double minX, double maxX, double minZ, double maxZ
    ) {
        double floor = Double.POSITIVE_INFINITY;
        for (double x = minX; x <= maxX; x += 16.0) {
            for (double z = minZ; z <= maxZ; z += 16.0) {
                floor = Math.min(floor, noise.terrainHeight(x, z));
            }
        }
        return floor;
    }

    /**
     * Emits structure cells for one chunk. Structure cells only fill the space at or
     * above the noise terrain surface; a water column fully occupied by a structure
     * (pier/quay) reports {@code replacesWaterSurface} per column through the returned
     * top elevation (>= sea level), so the caller can skip the water surface cell.
     */
    public void appendCells(
            GuidanceHeightModel noise, int chunkX, int chunkZ, List<LodTerrainCell> cells
    ) {
        if (boxes.isEmpty()) {
            return;
        }
        double chunkMinX = chunkX * 16.0;
        double chunkMinZ = chunkZ * 16.0;
        for (int lx = 0; lx < 4; lx++) {
            for (int lz = 0; lz < 4; lz++) {
                double x = chunkMinX + lx * 4.0 + 2.0;
                double z = chunkMinZ + lz * 4.0 + 2.0;
                List<Box> column = columnBoxes(x, z);
                if (column.isEmpty()) {
                    continue;
                }
                double terrainH = noise.terrainHeight(x, z);
                for (Box box : column) {
                    double yStart = Math.max(box.minY(), terrainH);
                    int startCell = Math.max(0, (int) Math.ceil(yStart / 4.0));
                    int endCell = (int) Math.ceil(box.maxY() / 4.0);
                    for (int cellY = startCell; cellY < endCell; cellY++) {
                        int yMin = cellY * 4;
                        int yMax = Math.min(yMin + 4, (int) Math.ceil(box.maxY()));
                        if (yMax <= yMin) {
                            continue;
                        }
                        boolean topLayer = cellY == endCell - 1;
                        cells.add(new LodTerrainCell(
                                chunkX, chunkZ, lx, cellY, lz,
                                topLayer ? LodTerrainCell.Type.SURFACE : LodTerrainCell.Type.SOLID,
                                1.0f, 1.0f, 1.0f,
                                yMin, yMax, topLayer ? 1.0f : 0.0f, 0xff,
                                box.materialId()
                        ));
                    }
                }
            }
        }
    }
}
