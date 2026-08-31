package com.verr1.simlib.core.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class TerrainMeshBuilder {

    private TerrainMeshBuilder() {
    }

    /** Number of floats per vertex (3 position + 3 color). */
    private static final int FLOATS_PER_VERTEX = 6;

    /** Number of vertices per face (quad expanded to 2 triangles = 6 vertices). */
    private static final int VERTICES_PER_FACE = 6;

    /** Face triangle-fan order: [0,1,2, 0,2,3]. */
    private static final int[] TRI_ORDER = {0, 1, 2, 0, 2, 3};

    /**
     * Build a triangle mesh from a neighborhood of terrain chunks.
     *
     * @param neighborhood 3×3 (or larger) list of chunks around the center chunk;
     *                     used for neighbor face culling
     * @param lodStep step multiplier for LOD merging:
     *                1 = no merge (finest, ~2m subcells),
     *                2 = merge 2×2 solid blocks (16m cells),
     *                4 = merge 4×4 solid blocks (64m cells)
     * @return float[] vertex array, 6 floats per vertex (x, y, z, r, g, b)
     */
    public static float[] buildMesh(List<LodTerrainChunk> neighborhood, int lodStep) {
        Objects.requireNonNull(neighborhood, "neighborhood");
        int step = Math.max(1, lodStep);

        // 1. Expand subcells into occupied map
        Map<Long, SubcellInfo> occupied = expandSubcells(neighborhood);
        if (occupied.isEmpty()) {
            return new float[0];
        }

        // 2. Generate visible faces and group by (direction, plane, type)
        Map<FaceGroupKey, List<UnitFace>> groups = generateVisibleFaces(occupied, step);
        if (groups.isEmpty()) {
            return new float[0];
        }

        // 3. Merge coplanar faces, then flatten to vertices
        List<float[]> faceVertices = new ArrayList<>();
        int totalVertCount = 0;
        for (Map.Entry<FaceGroupKey, List<UnitFace>> entry : groups.entrySet()) {
            List<UnitFace> units = entry.getValue();
            List<int[]> rects = mergeUnitFaces(units);
            for (int[] rect : rects) {
                float[] verts = makeFaceVertices(entry.getKey(), rect, step);
                faceVertices.add(verts);
                totalVertCount += verts.length;
            }
        }

        // 4. Flatten all face vertices into single array
        float[] result = new float[totalVertCount];
        int offset = 0;
        for (float[] verts : faceVertices) {
            System.arraycopy(verts, 0, result, offset, verts.length);
            offset += verts.length;
        }
        return result;
    }

    /**
     * Build a mesh for a single chunk using a 3×3 neighborhood.
     * Convenience method that collects the neighborhood from available chunks.
     */
    public static float[] buildChunkMesh(
            LodTerrainChunk center,
            Map<String, LodTerrainChunk> chunkMap,
            int lodStep
    ) {
        Objects.requireNonNull(center, "center");
        Objects.requireNonNull(chunkMap, "chunkMap");

        List<LodTerrainChunk> neighborhood = new ArrayList<>();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = center.chunkX() + dx;
                int nz = center.chunkZ() + dz;
                String key = LodTerrainChunk.key(center.worldId(), nx, nz);
                LodTerrainChunk neighbor = chunkMap.get(key);
                if (neighbor != null) {
                    neighborhood.add(neighbor);
                }
            }
        }
        return buildMesh(neighborhood, lodStep);
    }

    // ---- Subcell expansion ----

    /**
     * Expand all chunks' cells into individual subcells (2×2×2 per cell).
     * Returns a map of packed subcell key → SubcellInfo.
     */
    private static Map<Long, SubcellInfo> expandSubcells(List<LodTerrainChunk> chunks) {
        Map<Long, SubcellInfo> occupied = new LinkedHashMap<>();
        for (LodTerrainChunk chunk : chunks) {
            for (LodTerrainCell cell : chunk.cells()) {
                if (!cell.isRenderable()) {
                    continue;
                }
                int gridX = chunk.chunkX() * 4 + cell.localCellX();
                int gridZ = chunk.chunkZ() * 4 + cell.localCellZ();
                int gridY = cell.cellY();
                int mask = cell.subcellMask();
                // Expand 2×2×2 subcells
                for (int sx = 0; sx < 2; sx++) {
                    for (int sy = 0; sy < 2; sy++) {
                        for (int sz = 0; sz < 2; sz++) {
                            int bit = sx | (sy << 1) | (sz << 2);
                            if ((mask & (1 << bit)) == 0) {
                                continue;
                            }
                            int x = gridX * 2 + sx;
                            int y = gridY * 2 + sy;
                            int z = gridZ * 2 + sz;
                            long key = subcellKey(x, y, z);
                            if (!occupied.containsKey(key)) {
                                occupied.put(key, new SubcellInfo(x, y, z, cell.type()));
                            }
                        }
                    }
                }
            }
        }
        return occupied;
    }

    private static long subcellKey(int x, int y, int z) {
        return ((long) (x & 0xFFFFFF) << 40)
                | ((long) (y & 0xFFFF) << 24)
                | (z & 0xFFFFFF);
    }

    // ---- Face generation ----

    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};
    private static final FaceDir[] FACE_DIRS = {
            FaceDir.EAST, FaceDir.WEST, FaceDir.UP, FaceDir.DOWN, FaceDir.SOUTH, FaceDir.NORTH
    };

    private static Map<FaceGroupKey, List<UnitFace>> generateVisibleFaces(
            Map<Long, SubcellInfo> occupied, int lodStep
    ) {
        Map<FaceGroupKey, List<UnitFace>> groups = new LinkedHashMap<>();

        for (SubcellInfo subcell : occupied.values()) {
            for (int d = 0; d < 6; d++) {
                int nx = subcell.x + DX[d];
                int ny = subcell.y + DY[d];
                int nz = subcell.z + DZ[d];

                if (!occupied.containsKey(subcellKey(nx, ny, nz))) {
                    FaceDir dir = FACE_DIRS[d];
                    int plane = planeValue(dir, subcell);
                    // Apply LOD step grouping
                    int mergedPlane = Math.floorDiv(plane, lodStep);

                    FaceGroupKey groupKey = new FaceGroupKey(dir, mergedPlane, subcell.type);
                    groups.computeIfAbsent(groupKey, k -> new ArrayList<>())
                            .add(makeUnitFace(dir, subcell));
                }
            }
        }
        return groups;
    }

    private static int planeValue(FaceDir dir, SubcellInfo subcell) {
        return switch (dir) {
            case EAST, WEST -> subcell.x;
            case UP, DOWN -> subcell.y;
            case SOUTH, NORTH -> subcell.z;
        };
    }

    private static UnitFace makeUnitFace(FaceDir dir, SubcellInfo subcell) {
        return switch (dir) {
            case UP, DOWN -> new UnitFace(subcell.x, subcell.z, subcell.type);
            case EAST, WEST -> new UnitFace(subcell.z, subcell.y, subcell.type);
            case SOUTH, NORTH -> new UnitFace(subcell.x, subcell.y, subcell.type);
        };
    }

    // ---- Face merging (greedy mesh) ----

    /**
     * Merge coplanar unit faces into larger rectangles using greedy algorithm.
     */
    private static List<int[]> mergeUnitFaces(List<UnitFace> units) {
        // Sort: v then u
        units.sort(Comparator.comparingInt((UnitFace f) -> f.v).thenComparingInt(f -> f.u));

        java.util.Set<Long> remaining = new java.util.LinkedHashSet<>();
        for (UnitFace unit : units) {
            remaining.add(((long) unit.u << 32) | (unit.v & 0xFFFFFFFFL));
        }

        List<int[]> rects = new ArrayList<>();
        for (UnitFace start : units) {
            long startKey = ((long) start.u << 32) | (start.v & 0xFFFFFFFFL);
            if (!remaining.contains(startKey)) {
                continue;
            }

            // Grow width
            int width = 1;
            while (remaining.contains(((long) (start.u + width) << 32) | (start.v & 0xFFFFFFFFL))) {
                width++;
            }

            // Grow height
            int height = 1;
            boolean canGrow = true;
            while (canGrow) {
                int nextV = start.v + height;
                for (int dx = 0; dx < width; dx++) {
                    if (!remaining.contains(((long) (start.u + dx) << 32) | (nextV & 0xFFFFFFFFL))) {
                        canGrow = false;
                        break;
                    }
                }
                if (canGrow) {
                    height++;
                }
            }

            // Remove consumed units
            for (int dy = 0; dy < height; dy++) {
                for (int dx = 0; dx < width; dx++) {
                    remaining.remove(((long) (start.u + dx) << 32) | ((start.v + dy) & 0xFFFFFFFFL));
                }
            }
            rects.add(new int[]{start.u, start.v, width, height});
        }
        return rects;
    }

    // ---- Vertex generation ----

    /**
     * Turn a merged face rectangle into 6 vertices (2 triangles) with position+color.
     */
    /** Subcell edge length in meters. Each subcell is 2m × 2m × 2m. */
    private static final double SUBCELL_SIZE = 2.0;

    /**
     * Turn a merged face rectangle into 6 vertices (2 triangles) with position+color.
     *
     * <p>UV coordinates are always in subcell units (×2m). The plane position
     * accounts for LOD merging: outward-facing faces sit at the outer boundary
     * of their merged group.</p>
     */
    private static float[] makeFaceVertices(FaceGroupKey group, int[] rect, int lodStep) {
        double u0 = rect[0] * SUBCELL_SIZE;
        double u1 = (rect[0] + rect[2]) * SUBCELL_SIZE;
        double v0 = rect[1] * SUBCELL_SIZE;
        double v1 = (rect[1] + rect[3]) * SUBCELL_SIZE;

        // Plane position: group.plane is the floor-divided merged group index.
        // For outward faces (UP/EAST/SOUTH) the face sits at the far boundary:
        //   p = (plane + 1) * lodStep * SUBCELL_SIZE
        // For inward faces (DOWN/WEST/NORTH) the face sits at the near boundary:
        //   p = plane * lodStep * SUBCELL_SIZE
        double pOuter = (group.plane + 1L) * lodStep * SUBCELL_SIZE;
        double pInner = group.plane * (long) lodStep * SUBCELL_SIZE;

        double[][] corners;
        double[] normal;
        switch (group.dir) {
            case UP -> {
                corners = new double[][]{{u0, pOuter, v0}, {u1, pOuter, v0}, {u1, pOuter, v1}, {u0, pOuter, v1}};
                normal = new double[]{0, 1, 0};
            }
            case DOWN -> {
                corners = new double[][]{{u0, pInner, v1}, {u1, pInner, v1}, {u1, pInner, v0}, {u0, pInner, v0}};
                normal = new double[]{0, -1, 0};
            }
            case EAST -> {
                corners = new double[][]{{pOuter, v0, u0}, {pOuter, v1, u0}, {pOuter, v1, u1}, {pOuter, v0, u1}};
                normal = new double[]{1, 0, 0};
            }
            case WEST -> {
                corners = new double[][]{{pInner, v0, u1}, {pInner, v1, u1}, {pInner, v1, u0}, {pInner, v0, u0}};
                normal = new double[]{-1, 0, 0};
            }
            case SOUTH -> {
                corners = new double[][]{{u0, v0, pOuter}, {u1, v0, pOuter}, {u1, v1, pOuter}, {u0, v1, pOuter}};
                normal = new double[]{0, 0, 1};
            }
            case NORTH -> {
                corners = new double[][]{{u1, v0, pInner}, {u0, v0, pInner}, {u0, v1, pInner}, {u1, v1, pInner}};
                normal = new double[]{0, 0, -1};
            }
            default -> throw new IllegalArgumentException("Unknown direction: " + group.dir);
        }

        float[] rgb = computeColor(group.type, normal, lodStep, rect[0], rect[1]);

        float[] result = new float[VERTICES_PER_FACE * FLOATS_PER_VERTEX];
        int offset = 0;
        for (int idx : TRI_ORDER) {
            double[] c = corners[idx];
            result[offset++] = (float) c[0];
            result[offset++] = (float) c[1];
            result[offset++] = (float) c[2];
            result[offset++] = rgb[0];
            result[offset++] = rgb[1];
            result[offset++] = rgb[2];
        }
        return result;
    }

    // ---- Color computation ----

    private static float[] computeColor(LodTerrainCell.Type type, double[] normal,
            int lodStep, int u, int v) {
        int[] base = switch (type) {
            case SOLID -> new int[]{126, 132, 138};
            case SURFACE -> new int[]{118, 134, 119};
            case PARTIAL -> new int[]{104, 116, 124};
            case CANOPY -> new int[]{82, 119, 88};
            case FLUID -> new int[]{52, 105, 178};
            case EMPTY -> new int[]{0, 0, 0};
        };

        double subcellLight = lodStep > 1 ? (((u + v) & 1) == 0 ? 0.08 : -0.04) : 0.0;
        double light = 0.70 + Math.max(0, normal[1]) * 0.24
                + Math.abs(normal[0]) * 0.08
                + Math.abs(normal[2]) * 0.05
                + subcellLight;

        return new float[]{
                (float) Math.min(1.0, Math.round(base[0] * light) / 255.0),
                (float) Math.min(1.0, Math.round(base[1] * light) / 255.0),
                (float) Math.min(1.0, Math.round(base[2] * light) / 255.0)
        };
    }

    // ---- Internal types ----

    private record SubcellInfo(int x, int y, int z, LodTerrainCell.Type type) {
    }

    private record UnitFace(int u, int v, LodTerrainCell.Type type) {
    }

    private enum FaceDir {
        EAST, WEST, UP, DOWN, SOUTH, NORTH
    }

    private record FaceGroupKey(FaceDir dir, int plane, LodTerrainCell.Type type) {
    }
}

