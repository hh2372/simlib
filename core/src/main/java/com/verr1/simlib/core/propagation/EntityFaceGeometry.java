package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.SurfaceFacePatch;
import com.verr1.simlib.core.surface.SurfaceFacePatchBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Local-space ray accelerator over an entity's authoritative exposed faces. Faces are merged
 * into coplanar {@link SurfaceFacePatch} rectangles (the same canonical geometry as near-field
 * IR, including the optional depth inset of {@code ExposedGridFace}) and indexed by a small
 * BVH, so a ray only pays full rectangle tests for the few patches near its path.
 *
 * <p>The geometry is a pure function of {@code (bounds, rawFaces)}; both are immutable and
 * shared by reference across pose updates and index rebuilds, so instances are cached by
 * identity (LRU, 64) exactly like {@link SurfaceFacePatchBuilder} itself.</p>
 *
 * <p>Hits are two-sided: a ray crossing a solid surface in either direction is blocked,
 * which is the correct semantics for occlusion (backface culling belongs to emission).</p>
 */
final class EntityFaceGeometry {
    private static final int LEAF_SIZE = 4;
    /**
     * Bounded identity cache. It must hold every faced entity of a world at once: the
     * dynamic occlusion index rebuilds items in a sequential scan whenever poses change,
     * and a smaller LRU thrashes to zero hits on that pattern (each miss also evicts a
     * {@link SurfaceFacePatchBuilder} entry, forcing a full face re-merge per entity).
     */
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final double PARALLEL_EPSILON = 1.0e-12;
    private static final double PLANE_TOLERANCE = 1.0e-3;
    private static final double RECT_TOLERANCE = 1.0e-6;
    /**
     * Rays are allowed to end exactly on a face (surface-aimed probes target face centres,
     * so the endpoint IS the plane, up to float rounding): crossings within this tolerance
     * beyond the segment end still count, farther ones are genuinely out of reach.
     */
    private static final double SEGMENT_END_TOLERANCE = 1.0e-6;

    private static final Map<IdentityKey, EntityFaceGeometry> CACHE =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<IdentityKey, EntityFaceGeometry> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });

    /** Identity key: equal only when both references are the same immutable objects. */
    private record IdentityKey(BodyBounds bounds, List<ExposedGridFace> faces) {
        @Override
        public boolean equals(Object other) {
            return other instanceof IdentityKey key && key.bounds == bounds && key.faces == faces;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(bounds) + System.identityHashCode(faces);
        }
    }

    private final int count;
    /** 0 = x, 1 = y, 2 = z (the axis the patch plane is perpendicular to). */
    private final int[] axis;
    private final double[] plane;
    /** Rectangle extent on the first tangent axis (axis 0→y, else x). */
    private final double[] minA;
    private final double[] maxA;
    /** Rectangle extent on the second tangent axis (axis 2→y, else z). */
    private final double[] minB;
    private final double[] maxB;
    private final SurfaceFacePatch[] patches;
    private final Node root;

    private EntityFaceGeometry(List<SurfaceFacePatch> patchList) {
        count = patchList.size();
        axis = new int[count];
        plane = new double[count];
        minA = new double[count];
        maxA = new double[count];
        minB = new double[count];
        maxB = new double[count];
        patches = patchList.toArray(SurfaceFacePatch[]::new);
        List<Integer> indices = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            SurfaceFacePatch patch = patches[index];
            // Mirrors SurfaceFacePatchBuilder.cell / IrSeekerFrameQueryEngine.surfaceFacePatchCorners:
            // EAST/WEST cells are (u=z, v=y), UP/DOWN are (u=x, v=z), SOUTH/NORTH are (u=x, v=y);
            // rectangle edges are cell min and cell max + 1 in local block coordinates.
            switch (patch.face()) {
                case EAST, WEST -> {
                    axis[index] = 0;
                    minA[index] = patch.minV();
                    maxA[index] = patch.maxV() + 1.0;
                    minB[index] = patch.minU();
                    maxB[index] = patch.maxU() + 1.0;
                }
                case UP, DOWN -> {
                    axis[index] = 1;
                    minA[index] = patch.minU();
                    maxA[index] = patch.maxU() + 1.0;
                    minB[index] = patch.minV();
                    maxB[index] = patch.maxV() + 1.0;
                }
                default -> {
                    axis[index] = 2;
                    minA[index] = patch.minU();
                    maxA[index] = patch.maxU() + 1.0;
                    minB[index] = patch.minV();
                    maxB[index] = patch.maxV() + 1.0;
                }
            }
            plane[index] = patch.plane();
            indices.add(index);
        }
        root = buildNode(indices);
    }

    /**
     * Returns the shared geometry for {@code (bounds, rawFaces)}, or {@code null} when the
     * entity has no usable exposed faces (caller falls back to the bounding box).
     */
    static EntityFaceGeometry of(BodyBounds bounds, List<ExposedGridFace> rawFaces) {
        if (bounds == null || rawFaces == null || rawFaces.isEmpty()) {
            return null;
        }
        IdentityKey key = new IdentityKey(bounds, rawFaces);
        EntityFaceGeometry cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        List<SurfaceFacePatch> patchList = SurfaceFacePatchBuilder.build(bounds, rawFaces);
        if (patchList.isEmpty()) {
            return null;
        }
        EntityFaceGeometry built = new EntityFaceGeometry(patchList);
        CACHE.put(key, built);
        return built;
    }

    int patchCount() {
        return count;
    }

    SensorFace patchFace(int patchIndex) {
        return patches[patchIndex].face();
    }

    String patchMaterial(int patchIndex) {
        return patches[patchIndex].materialId();
    }

    double patchTemperature(int patchIndex) {
        return patches[patchIndex].temperatureKelvin();
    }

    /**
     * Nearest two-sided ray/patch crossing in local space, restricted to
     * {@code tEnter <= t <= min(tExit, tBest)}. Returns {@code NaN} when nothing is hit.
     */
    double hitTMin(
            double ox, double oy, double oz,
            double tx, double ty, double tz,
            double tEnter,
            double tExit,
            double tBest
    ) {
        if (count == 0) {
            return Double.NaN;
        }
        double exit = Math.min(tExit + SEGMENT_END_TOLERANCE, 1.0 + SEGMENT_END_TOLERANCE);
        if (tEnter >= exit) {
            return Double.NaN;
        }
        double dx = tx - ox;
        double dy = ty - oy;
        double dz = tz - oz;
        double best = traverse(root, ox, oy, oz, tx, ty, tz, dx, dy, dz, tEnter, exit, tBest);
        return best < tBest ? best : Double.NaN;
    }

    private double traverse(
            Node node,
            double ox, double oy, double oz,
            double tx, double ty, double tz,
            double dx, double dy, double dz,
            double tEnter,
            double tExit,
            double best
    ) {
        double nodeEntry = OcclusionMath.intersectSegmentAabbTMin(
                ox, oy, oz, tx, ty, tz,
                node.minX, node.minY, node.minZ, node.maxX, node.maxY, node.maxZ
        );
        if (Double.isNaN(nodeEntry) || nodeEntry >= best || nodeEntry > tExit) {
            return best;
        }
        if (node.leaf != null) {
            for (int patchIndex : node.leaf) {
                best = testPatch(patchIndex, ox, oy, oz, dx, dy, dz, tEnter, tExit, best);
            }
            return best;
        }
        best = traverse(node.left, ox, oy, oz, tx, ty, tz, dx, dy, dz, tEnter, tExit, best);
        return traverse(node.right, ox, oy, oz, tx, ty, tz, dx, dy, dz, tEnter, tExit, best);
    }

    private double testPatch(
            int patchIndex,
            double ox, double oy, double oz,
            double dx, double dy, double dz,
            double tEnter,
            double tExit,
            double best
    ) {
        int a = axis[patchIndex];
        double oA = a == 0 ? ox : a == 1 ? oy : oz;
        double dA = a == 0 ? dx : a == 1 ? dy : dz;
        if (Math.abs(dA) <= PARALLEL_EPSILON) {
            return best;
        }
        double t = (plane[patchIndex] - oA) / dA;
        if (t < tEnter || t > tExit || t >= best) {
            return best;
        }
        double o1 = a == 0 ? oy : ox;
        double d1 = a == 0 ? dy : dx;
        double o2 = a == 2 ? oy : oz;
        double d2 = a == 2 ? dy : dz;
        double u1 = o1 + t * d1;
        if (u1 < minA[patchIndex] || u1 > maxA[patchIndex]) {
            return best;
        }
        double u2 = o2 + t * d2;
        if (u2 < minB[patchIndex] || u2 > maxB[patchIndex]) {
            return best;
        }
        return t;
    }

    /**
     * Locates the patch whose plane contains the local point (within tolerance) and whose
     * rectangle covers it. Used to report exact surface data at a known hit position.
     * Returns -1 when no patch matches.
     */
    int patchAt(double x, double y, double z) {
        return patchAt(root, x, y, z, -1, Double.POSITIVE_INFINITY);
    }

    private int patchAt(Node node, double x, double y, double z, int bestIndex, double bestDeviation) {
        if (node == null
                || x < node.minX - PLANE_TOLERANCE || x > node.maxX + PLANE_TOLERANCE
                || y < node.minY - PLANE_TOLERANCE || y > node.maxY + PLANE_TOLERANCE
                || z < node.minZ - PLANE_TOLERANCE || z > node.maxZ + PLANE_TOLERANCE) {
            return bestIndex;
        }
        if (node.leaf != null) {
            for (int patchIndex : node.leaf) {
                int a = axis[patchIndex];
                double coordinate = a == 0 ? x : a == 1 ? y : z;
                double deviation = Math.abs(coordinate - plane[patchIndex]);
                if (deviation > PLANE_TOLERANCE || deviation >= bestDeviation) {
                    continue;
                }
                double u1 = a == 0 ? y : x;
                double u2 = a == 2 ? y : z;
                if (u1 < minA[patchIndex] - RECT_TOLERANCE || u1 > maxA[patchIndex] + RECT_TOLERANCE
                        || u2 < minB[patchIndex] - RECT_TOLERANCE || u2 > maxB[patchIndex] + RECT_TOLERANCE) {
                    continue;
                }
                bestIndex = patchIndex;
                bestDeviation = deviation;
            }
            return bestIndex;
        }
        bestIndex = patchAt(node.left, x, y, z, bestIndex, bestDeviation);
        return patchAt(node.right, x, y, z, bestIndex, bestDeviation);
    }

    private Node buildNode(List<Integer> indices) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int patchIndex : indices) {
            double[] bounds = patchBounds(patchIndex);
            minX = Math.min(minX, bounds[0]);
            minY = Math.min(minY, bounds[1]);
            minZ = Math.min(minZ, bounds[2]);
            maxX = Math.max(maxX, bounds[3]);
            maxY = Math.max(maxY, bounds[4]);
            maxZ = Math.max(maxZ, bounds[5]);
        }
        if (indices.size() <= LEAF_SIZE) {
            int[] leaf = new int[indices.size()];
            for (int i = 0; i < indices.size(); i++) {
                leaf[i] = indices.get(i);
            }
            return new Node(minX, minY, minZ, maxX, maxY, maxZ, null, null, leaf);
        }
        double sizeX = maxX - minX;
        double sizeY = maxY - minY;
        double sizeZ = maxZ - minZ;
        int splitAxis = sizeX >= sizeY && sizeX >= sizeZ ? 0 : sizeY >= sizeZ ? 1 : 2;
        indices.sort(Comparator.comparingDouble(index -> patchCenter(index, splitAxis)));
        int mid = indices.size() / 2;
        Node left = buildNode(new ArrayList<>(indices.subList(0, mid)));
        Node right = buildNode(new ArrayList<>(indices.subList(mid, indices.size())));
        return new Node(minX, minY, minZ, maxX, maxY, maxZ, left, right, null);
    }

    private double[] patchBounds(int patchIndex) {
        double minX;
        double minY;
        double minZ;
        double maxX;
        double maxY;
        double maxZ;
        switch (axis[patchIndex]) {
            case 0 -> {
                minX = plane[patchIndex];
                maxX = plane[patchIndex];
                minY = minA[patchIndex];
                maxY = maxA[patchIndex];
                minZ = minB[patchIndex];
                maxZ = maxB[patchIndex];
            }
            case 1 -> {
                minX = minA[patchIndex];
                maxX = maxA[patchIndex];
                minY = plane[patchIndex];
                maxY = plane[patchIndex];
                minZ = minB[patchIndex];
                maxZ = maxB[patchIndex];
            }
            default -> {
                minX = minA[patchIndex];
                maxX = maxA[patchIndex];
                minY = minB[patchIndex];
                maxY = maxB[patchIndex];
                minZ = plane[patchIndex];
                maxZ = plane[patchIndex];
            }
        }
        return new double[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    private double patchCenter(int patchIndex, int splitAxis) {
        return switch (splitAxis) {
            case 0 -> axis[patchIndex] == 0 ? plane[patchIndex] : (minA[patchIndex] + maxA[patchIndex]) * 0.5;
            case 1 -> axis[patchIndex] == 1 ? plane[patchIndex]
                    : axis[patchIndex] == 0 ? (minA[patchIndex] + maxA[patchIndex]) * 0.5
                    : (minB[patchIndex] + maxB[patchIndex]) * 0.5;
            default -> axis[patchIndex] == 2 ? plane[patchIndex] : (minB[patchIndex] + maxB[patchIndex]) * 0.5;
        };
    }

    private record Node(
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ,
            Node left,
            Node right,
            int[] leaf
    ) {
    }
}
