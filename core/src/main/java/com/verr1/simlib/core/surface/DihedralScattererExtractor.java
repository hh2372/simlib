package com.verr1.simlib.core.surface;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarScatterer;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Extracts dihedral corner scatterers from authoritative exposed block faces.
 *
 * <p>Two configurations produce a right-angle junction: two perpendicular exposed faces
 * on the same block (exterior corner), and an exposed face meeting a perpendicular
 * exposed face on the block diagonally across the shared edge (deck-wall interior
 * corner). Results are cached per entity since raw faces are immutable once mapped.</p>
 */
public final class DihedralScattererExtractor {
    private static final int CACHE_LIMIT = 256;
    private static final double BLOCK_SIZE = 1.0;
    private static final Map<CacheKey, List<RadarScatterer>> CACHE = java.util.Collections
            .synchronizedMap(new LinkedHashMap<>(CACHE_LIMIT, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, List<RadarScatterer>> eldest) {
                    return size() > CACHE_LIMIT;
                }
            });

    private DihedralScattererExtractor() {
    }

    public static List<RadarScatterer> scatterers(
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials
    ) {
        List<ExposedGridFace> rawFaces = entity.rawFaces();
        if (rawFaces.size() < 2) {
            return List.of();
        }
        CacheKey key = new CacheKey(
                entity.entityId(), rawFaces.hashCode(), entity.bounds().hashCode(),
                System.identityHashCode(materials)
        );
        return CACHE.computeIfAbsent(
                key, ignored -> extract(rawFaces, materials)
        );
    }

    public static List<RadarScatterer> extract(
            List<ExposedGridFace> faces,
            SensorMaterialRegistry materials
    ) {
        Map<Long, EnumMap<SensorFace, ExposedGridFace>> byBlock = new HashMap<>();
        for (ExposedGridFace face : faces) {
            if (!face.exposed() || face.areaSquareMeters() <= 0.0) {
                continue;
            }
            byBlock.computeIfAbsent(
                    pack(face.blockX(), face.blockY(), face.blockZ()),
                    ignored -> new EnumMap<>(SensorFace.class)
            ).put(face.face(), face);
        }
        List<RadarScatterer> result = new ArrayList<>();
        Set<Long> emittedEdges = new HashSet<>();
        for (Map.Entry<Long, EnumMap<SensorFace, ExposedGridFace>> entry : byBlock.entrySet()) {
            EnumMap<SensorFace, ExposedGridFace> blockFaces = entry.getValue();
            for (SensorFace face : SensorFace.values()) {
                ExposedGridFace plateA = blockFaces.get(face);
                if (plateA == null) {
                    continue;
                }
                int[] normalA = normal(face);
                for (SensorFace other : SensorFace.values()) {
                    int[] normalB = normal(other);
                    if (dot(normalA, normalB) != 0) {
                        continue;
                    }
                    ExposedGridFace sameBlock = blockFaces.get(other);
                    if (sameBlock != null && face.ordinal() < other.ordinal()) {
                        emit(result, emittedEdges, plateA, sameBlock,
                                face, other,
                                plateA.blockX(), plateA.blockY(), plateA.blockZ(),
                                plateA.blockX(), plateA.blockY(), plateA.blockZ(),
                                materials);
                    }
                    int diagonalX = plateA.blockX() + normalA[0] + normalB[0];
                    int diagonalY = plateA.blockY() + normalA[1] + normalB[1];
                    int diagonalZ = plateA.blockZ() + normalA[2] + normalB[2];
                    EnumMap<SensorFace, ExposedGridFace> diagonalFaces = byBlock.get(
                            pack(diagonalX, diagonalY, diagonalZ)
                    );
                    if (diagonalFaces == null) {
                        continue;
                    }
                    SensorFace facingBack = faceForNormal(-normalB[0], -normalB[1], -normalB[2]);
                    ExposedGridFace plateB = facingBack == null ? null : diagonalFaces.get(facingBack);
                    if (plateB == null) {
                        continue;
                    }
                    emit(result, emittedEdges, plateA, plateB,
                            face, facingBack,
                            plateA.blockX(), plateA.blockY(), plateA.blockZ(),
                            diagonalX, diagonalY, diagonalZ,
                            materials);
                }
            }
        }
        return List.copyOf(result);
    }

    private static void emit(
            List<RadarScatterer> result,
            Set<Long> emittedEdges,
            ExposedGridFace plateA,
            ExposedGridFace plateB,
            SensorFace faceA,
            SensorFace faceB,
            int blockAx,
            int blockAy,
            int blockAz,
            int blockBx,
            int blockBy,
            int blockBz,
            SensorMaterialRegistry materials
    ) {
        int[] normalA = normal(faceA);
        int[] normalB = normal(faceB);
        int[] edge = cross(normalA, normalB);
        int edgeAxis = Math.abs(edge[0]) == 1 ? 0 : Math.abs(edge[1]) == 1 ? 1 : 2;
        double edgeX = edgeCoordinate(blockAx, blockBx, normalA, normalB, 0, edgeAxis);
        double edgeY = edgeCoordinate(blockAy, blockBy, normalA, normalB, 1, edgeAxis);
        double edgeZ = edgeCoordinate(blockAz, blockBz, normalA, normalB, 2, edgeAxis);
        long edgeKey = pack(
                (int) Math.round(edgeX * 2.0) + (edgeAxis == 0 ? 10_000 : 0),
                (int) Math.round(edgeY * 2.0) + (edgeAxis == 1 ? 10_000 : 0),
                (int) Math.round(edgeZ * 2.0) + (edgeAxis == 2 ? 10_000 : 0)
        );
        if (!emittedEdges.add(edgeKey)) {
            return;
        }
        SensorMaterialProfile materialA = materials.get(plateA.materialId());
        SensorMaterialProfile materialB = materials.get(plateB.materialId());
        double reflectivity = Math.sqrt(
                Math.max(0.0, materialA.radarReflectivity())
                        * Math.max(0.0, materialB.radarReflectivity())
        );
        if (reflectivity <= 0.0) {
            return;
        }
        double aperture = Math.sqrt(plateA.areaSquareMeters() * plateB.areaSquareMeters());
        Vec3d normalVecA = new Vec3d(normalA[0], normalA[1], normalA[2]);
        Vec3d normalVecB = new Vec3d(normalB[0], normalB[1], normalB[2]);
        result.add(new RadarScatterer(
                new Vec3d(edgeX, edgeY, edgeZ),
                new Vec3d(edge[0], edge[1], edge[2]),
                normalize(new Vec3d(
                        normalA[0] + normalB[0], normalA[1] + normalB[1], normalA[2] + normalB[2]
                )),
                normalVecA,
                normalVecB,
                aperture,
                reflectivity,
                faceA,
                faceB
        ));
    }

    /**
     * Edge coordinate along one axis: pinned to the plate plane on plate axes,
     * block-centered along the free (edge) axis.
     */
    private static double edgeCoordinate(
            int blockA,
            int blockB,
            int[] normalA,
            int[] normalB,
            int axis,
            int edgeAxis
    ) {
        if (axis == edgeAxis) {
            return blockA + BLOCK_SIZE * 0.5;
        }
        if (normalA[axis] != 0) {
            return normalA[axis] > 0 ? blockA + BLOCK_SIZE : blockA;
        }
        return normalB[axis] > 0 ? blockB + BLOCK_SIZE : blockB;
    }

    private static long pack(int x, int y, int z) {
        return (((long) x) & 0x1fffffL) << 42
                | ((((long) y) & 0x1fffffL) << 21)
                | (((long) z) & 0x1fffffL);
    }

    private static int[] normal(SensorFace face) {
        return switch (face) {
            case NORTH -> new int[]{0, 0, -1};
            case SOUTH -> new int[]{0, 0, 1};
            case EAST -> new int[]{1, 0, 0};
            case WEST -> new int[]{-1, 0, 0};
            case UP -> new int[]{0, 1, 0};
            case DOWN -> new int[]{0, -1, 0};
        };
    }

    private static SensorFace faceForNormal(int x, int y, int z) {
        if (x == 1) {
            return SensorFace.EAST;
        }
        if (x == -1) {
            return SensorFace.WEST;
        }
        if (y == 1) {
            return SensorFace.UP;
        }
        if (y == -1) {
            return SensorFace.DOWN;
        }
        if (z == 1) {
            return SensorFace.SOUTH;
        }
        if (z == -1) {
            return SensorFace.NORTH;
        }
        return null;
    }

    private static int dot(int[] left, int[] right) {
        return left[0] * right[0] + left[1] * right[1] + left[2] * right[2];
    }

    private static int[] cross(int[] left, int[] right) {
        return new int[]{
                left[1] * right[2] - left[2] * right[1],
                left[2] * right[0] - left[0] * right[2],
                left[0] * right[1] - left[1] * right[0]
        };
    }

    private static Vec3d normalize(Vec3d value) {
        double length = Math.sqrt(
                value.x() * value.x() + value.y() * value.y() + value.z() * value.z()
        );
        return length <= 1.0e-9
                ? new Vec3d(0.0, 1.0, 0.0)
                : new Vec3d(value.x() / length, value.y() / length, value.z() / length);
    }

    private record CacheKey(String entityId, int facesHash, int boundsHash, int registryIdentity) {
    }
}
