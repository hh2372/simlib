package com.verr1.simlib.core.surface;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds large coplanar face patches from authoritative per-block faces.
 *
 * <p>Faces are first bucketed by direction, exact local plane, material and temperature.
 * Within one bucket, adjacent unit cells are merged into maximal rectangles. The resulting
 * patches are the canonical geometry for near-field IR projection and can also be used by
 * display consumers, so no empty bounding-box texel is ever painted as a solid face.</p>
 */
public final class SurfaceFacePatchBuilder {
    /**
     * Patch building merges thousands of authoritative faces per call and the IR engine
     * calls it once per frame per entity. The result is a pure function of (bounds,
     * faces), and both are immutable objects shared by reference across pose updates,
     * effective-pose snapshots and index rebuilds, so builds are cached by identity: a
     * vessel whose pose moved but whose static content did not returns the same
     * unmodifiable patch list without re-merging. Entries are bounded (LRU, 64) so dead
     * face lists are not pinned.
     */
    private static final int MAX_CACHE_ENTRIES = 64;
    private static final Map<CacheKey, List<SurfaceFacePatch>> CACHE =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, List<SurfaceFacePatch>> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });

    /** Identity key: two pairs are equal only when both references are the same objects. */
    private record CacheKey(BodyBounds bounds, List<ExposedGridFace> faces) {
        @Override
        public boolean equals(Object other) {
            return other instanceof CacheKey key && key.bounds == bounds && key.faces == faces;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(bounds) + System.identityHashCode(faces);
        }
    }

    private SurfaceFacePatchBuilder() {
    }

    public static List<SurfaceFacePatch> build(
            BodyBounds bounds,
            List<ExposedGridFace> faces
    ) {
        if (faces.isEmpty()) {
            return List.of();
        }
        CacheKey key = new CacheKey(bounds, faces);
        List<SurfaceFacePatch> cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        List<SurfaceFacePatch> built = List.copyOf(buildUncached(bounds, faces));
        CACHE.put(key, built);
        return built;
    }

    private static List<SurfaceFacePatch> buildUncached(
            BodyBounds bounds,
            List<ExposedGridFace> faces
    ) {
        Map<String, PatchGroup> groups = new HashMap<>();
        for (ExposedGridFace face : faces) {
            if (!face.exposed() || face.areaSquareMeters() <= 0.0
                    || !Double.isFinite(face.temperatureKelvin())
                    || face.temperatureKelvin() <= 0.0) {
                continue;
            }
            Cell cell = cell(bounds, face);
            if (cell == null) {
                continue;
            }
            String materialId = materialKey(face.materialId());
            String key = face.face().name()
                    + '|' + planeKey(SurfaceTextureMapper.rawFacePlane(bounds, face))
                    + '|' + temperatureKey(face.temperatureKelvin())
                    + '|' + materialId;
            PatchGroup group = groups.computeIfAbsent(
                    key, ignored -> new PatchGroup(face.face(), materialId));
            long packed = pack(cell.u(), cell.v());
            group.cells.add(packed);
            group.facesByCell.put(packed, face);
            group.areaSquareMeters += face.areaSquareMeters();
            group.temperatureAreaNumerator += face.areaSquareMeters() * face.temperatureKelvin();
        }

        List<SurfaceFacePatch> patches = new ArrayList<>();
        for (PatchGroup group : groups.values()) {
            double temperatureKelvin = group.temperatureAreaNumerator / group.areaSquareMeters;
            for (Rect rect : mergeGridRects(group.cells)) {
                List<ExposedGridFace> patchFaces = new ArrayList<>(rect.area());
                double patchArea = 0.0;
                for (int u = rect.minU(); u <= rect.maxU(); u++) {
                    for (int v = rect.minV(); v <= rect.maxV(); v++) {
                        ExposedGridFace face = group.facesByCell.get(pack(u, v));
                        if (face == null) {
                            continue;
                        }
                        patchFaces.add(face);
                        patchArea += face.areaSquareMeters();
                    }
                }
                double plane = patchPlane(bounds, patchFaces, patchArea);
                patches.add(new SurfaceFacePatch(
                        group.face,
                        rect.minU(), rect.maxU(), rect.minV(), rect.maxV(),
                        plane,
                        patchArea,
                        temperatureKelvin,
                        group.materialId,
                        patchFaces
                ));
            }
        }
        patches.sort(Comparator
                .comparing(SurfaceFacePatch::face)
                .thenComparingDouble(SurfaceFacePatch::plane)
                .thenComparingInt(SurfaceFacePatch::minU)
                .thenComparingInt(SurfaceFacePatch::minV));
        return List.copyOf(patches);
    }

    private static Cell cell(BodyBounds bounds, ExposedGridFace face) {
        return switch (face.face()) {
            case EAST, WEST -> new Cell(face.blockZ(), face.blockY());
            case UP, DOWN -> new Cell(face.blockX(), face.blockZ());
            case SOUTH, NORTH -> new Cell(face.blockX(), face.blockY());
        };
    }

    private static double patchPlane(
            BodyBounds bounds,
            List<ExposedGridFace> faces,
            double areaSquareMeters
    ) {
        double weightedPlane = 0.0;
        for (ExposedGridFace face : faces) {
            weightedPlane += SurfaceTextureMapper.rawFacePlane(bounds, face)
                    * face.areaSquareMeters();
        }
        return weightedPlane / areaSquareMeters;
    }

    private static long planeKey(double plane) {
        return Math.round(plane * 4096.0);
    }

    private static long temperatureKey(double temperatureKelvin) {
        return Math.round(temperatureKelvin * 1000.0);
    }

    private static String materialKey(String materialId) {
        return materialId == null || materialId.isBlank()
                ? SensorMaterialProfile.DEFAULT_ID
                : materialId;
    }

    private static long pack(int u, int v) {
        return ((long) u << 32) ^ (v & 0xffffffffL);
    }

    private static Cell unpack(long packed) {
        return new Cell((int) (packed >> 32), (int) packed);
    }

    private static List<Rect> mergeGridRects(Set<Long> cellSet) {
        if (cellSet.isEmpty()) {
            return List.of();
        }
        List<Cell> cells = new ArrayList<>(cellSet.size());
        for (Long packed : cellSet) {
            cells.add(unpack(packed));
        }
        cells.sort(Comparator.comparingInt(Cell::v).thenComparingInt(Cell::u));
        Set<Long> available = new HashSet<>(cellSet);
        Set<Long> used = new HashSet<>();
        List<Rect> rectangles = new ArrayList<>();
        for (Cell start : cells) {
            long startKey = pack(start.u(), start.v());
            if (used.contains(startKey)) {
                continue;
            }
            int endU = start.u();
            while (available.contains(pack(endU + 1, start.v()))
                    && !used.contains(pack(endU + 1, start.v()))) {
                endU++;
            }
            int endV = start.v();
            while (true) {
                boolean fullRow = true;
                for (int u = start.u(); u <= endU; u++) {
                    long key = pack(u, endV + 1);
                    if (!available.contains(key) || used.contains(key)) {
                        fullRow = false;
                        break;
                    }
                }
                if (!fullRow) {
                    break;
                }
                endV++;
            }
            for (int u = start.u(); u <= endU; u++) {
                for (int v = start.v(); v <= endV; v++) {
                    used.add(pack(u, v));
                }
            }
            rectangles.add(new Rect(start.u(), endU, start.v(), endV));
        }
        return rectangles;
    }

    private record Cell(int u, int v) {
    }

    private record Rect(int minU, int maxU, int minV, int maxV) {
        int area() {
            return (maxU - minU + 1) * (maxV - minV + 1);
        }
    }

    private static final class PatchGroup {
        private final SensorFace face;
        private final String materialId;
        private final Set<Long> cells = new LinkedHashSet<>();
        private final Map<Long, ExposedGridFace> facesByCell = new HashMap<>();
        private double areaSquareMeters;
        private double temperatureAreaNumerator;

        private PatchGroup(SensorFace face, String materialId) {
            this.face = face;
            this.materialId = materialId;
        }
    }
}
