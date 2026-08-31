package com.verr1.simlib.core.surface;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Independent topology and projection audit for VS-style exposed block faces. */
public final class SurfacePatchAudit {
    private static final double POSITION_EPSILON = 1.0e-5;
    private static final List<Direction> DIRECTIONS = List.of(
            new Direction(1, 0, 0, SensorFace.EAST),
            new Direction(-1, 0, 0, SensorFace.WEST),
            new Direction(0, 1, 0, SensorFace.UP),
            new Direction(0, -1, 0, SensorFace.DOWN),
            new Direction(0, 0, 1, SensorFace.SOUTH),
            new Direction(0, 0, -1, SensorFace.NORTH)
    );

    private SurfacePatchAudit() {
    }

    public static Result compare(
            BodyBounds bounds,
            SolidCellLookup solidCells,
            Collection<ExposedGridFace> submittedFaces
    ) {
        Set<ExposedGridFaceKey> theoretical = theoreticalFaces(bounds, solidCells);
        Map<ExposedGridFaceKey, ExposedGridFace> submitted = new LinkedHashMap<>();
        int duplicates = 0;
        for (ExposedGridFace face : submittedFaces) {
            ExposedGridFaceKey key = ExposedGridFaceKey.of(face);
            if (submitted.put(key, face) != null) {
                duplicates++;
            }
        }

        List<ExposedGridFaceKey> missing = theoretical.stream()
                .filter(key -> !submitted.containsKey(key))
                .toList();
        List<ExposedGridFaceKey> extra = submitted.keySet().stream()
                .filter(key -> !theoretical.contains(key))
                .toList();
        List<PositionMismatch> positionMismatches = new ArrayList<>();
        for (ExposedGridFace face : submitted.values()) {
            double expected = expectedPlane(bounds, face);
            double mapped = mappedPlane(bounds, face);
            double error = Math.abs(expected - mapped);
            if (error > POSITION_EPSILON) {
                positionMismatches.add(new PositionMismatch(
                        ExposedGridFaceKey.of(face), expected, mapped, error
                ));
            }
        }
        return new Result(
                theoretical.size(), submitted.size(), duplicates,
                missing, extra, positionMismatches
        );
    }

    public static ProjectionResult compareProjection(
            BodyBounds bounds,
            Collection<ExposedGridFace> submittedFaces,
            SixFaceSignalTexture texture
    ) {
        Map<ExposedGridFaceKey, ExposedGridFace> uniqueFaces = new LinkedHashMap<>();
        Map<TexelRef, List<ExposedGridFace>> byTexel = new LinkedHashMap<>();
        for (ExposedGridFace face : submittedFaces) {
            ExposedGridFaceKey key = ExposedGridFaceKey.of(face);
            if (uniqueFaces.putIfAbsent(key, face) != null) {
                continue;
            }
            SurfaceTextureMapper.FaceUv uv = SurfaceTextureMapper.mapGridFace(bounds, face);
            FaceSignalTexture mappedFace = texture.face(face.face());
            TexelRef texel = new TexelRef(
                    face.face(),
                    toCell(uv.u(), mappedFace.width()),
                    toCell(uv.v(), mappedFace.height())
            );
            byTexel.computeIfAbsent(texel, ignored -> new ArrayList<>()).add(face);
        }

        List<ExposedGridFaceKey> hiddenByProjection = new ArrayList<>();
        List<PositionMismatch> positionMismatches = new ArrayList<>();
        for (Map.Entry<TexelRef, List<ExposedGridFace>> entry : byTexel.entrySet()) {
            TexelRef texel = entry.getKey();
            FaceSignalTexture mappedFace = texture.face(texel.face());
            double visibleDepth = mappedFace.visibleDepthAt(texel.u(), texel.v());
            for (ExposedGridFace face : entry.getValue()) {
                double expectedDepth = inwardDepth(bounds, face);
                if (expectedDepth > visibleDepth + POSITION_EPSILON) {
                    hiddenByProjection.add(ExposedGridFaceKey.of(face));
                } else if (Math.abs(expectedDepth - visibleDepth) > POSITION_EPSILON) {
                    positionMismatches.add(new PositionMismatch(
                            ExposedGridFaceKey.of(face), expectedDepth, visibleDepth,
                            Math.abs(expectedDepth - visibleDepth)
                    ));
                }
            }
        }

        int positiveTexels = 0;
        int extraTexels = 0;
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture mappedFace = texture.face(face);
            for (int v = 0; v < mappedFace.height(); v++) {
                for (int u = 0; u < mappedFace.width(); u++) {
                    if (mappedFace.surfaceAreaAt(u, v) <= 0.0f) {
                        continue;
                    }
                    positiveTexels++;
                    if (!byTexel.containsKey(new TexelRef(face, u, v))) {
                        extraTexels++;
                    }
                }
            }
        }
        return new ProjectionResult(
                uniqueFaces.size(), byTexel.size(), positiveTexels,
                uniqueFaces.size() - byTexel.size(), extraTexels,
                hiddenByProjection, positionMismatches
        );
    }

    /**
     * Verifies that the coplanar patch mesh is an exact partition of the submitted exposed
     * faces. This audit is deliberately independent of the six-face texture projection:
     * several real block faces may address the same bounding-box texel, but the near-field
     * patch mesh must retain every one of them and must not bridge an empty grid cell.
     */
    public static PatchResult comparePatches(
            BodyBounds bounds,
            Collection<ExposedGridFace> submittedFaces,
            Collection<SurfaceFacePatch> patches
    ) {
        Set<ExposedGridFaceKey> expected = new LinkedHashSet<>();
        for (ExposedGridFace face : submittedFaces) {
            if (face.exposed() && face.areaSquareMeters() > 0.0
                    && Double.isFinite(face.temperatureKelvin())
                    && face.temperatureKelvin() > 0.0) {
                expected.add(ExposedGridFaceKey.of(face));
            }
        }

        Map<ExposedGridFaceKey, Integer> occurrences = new LinkedHashMap<>();
        int phantomCells = 0;
        int outOfRectangleFaces = 0;
        int positionMismatchFaces = 0;
        int attributeMismatchFaces = 0;
        for (SurfaceFacePatch patch : patches) {
            Set<Long> occupiedCells = new LinkedHashSet<>();
            for (ExposedGridFace face : patch.faces()) {
                ExposedGridFaceKey key = ExposedGridFaceKey.of(face);
                occurrences.merge(key, 1, Integer::sum);
                int u = patchU(face);
                int v = patchV(face);
                occupiedCells.add(pack(u, v));
                if (face.face() != patch.face()
                        || u < patch.minU() || u > patch.maxU()
                        || v < patch.minV() || v > patch.maxV()) {
                    outOfRectangleFaces++;
                }
                if (Math.abs(SurfaceTextureMapper.rawFacePlane(bounds, face) - patch.plane())
                        > POSITION_EPSILON) {
                    positionMismatchFaces++;
                }
                String materialId = face.materialId() == null || face.materialId().isBlank()
                        ? com.verr1.simlib.core.sensor.SensorMaterialProfile.DEFAULT_ID
                        : face.materialId();
                if (!materialId.equals(patch.materialId())
                        || Math.abs(face.temperatureKelvin() - patch.temperatureKelvin()) > 1.0e-3) {
                    attributeMismatchFaces++;
                }
            }
            // A patch is rendered as the full rectangle. Any cell without an
            // authoritative face would therefore be a real phantom/void surface.
            phantomCells += Math.max(0, patch.cellCount() - occupiedCells.size());
        }

        List<ExposedGridFaceKey> missing = expected.stream()
                .filter(key -> !occurrences.containsKey(key))
                .toList();
        List<ExposedGridFaceKey> extra = occurrences.keySet().stream()
                .filter(key -> !expected.contains(key))
                .toList();
        int duplicateFaces = occurrences.values().stream()
                .mapToInt(count -> Math.max(0, count - 1))
                .sum();
        return new PatchResult(
                expected.size(), occurrences.size(), patches.size(), duplicateFaces,
                phantomCells, outOfRectangleFaces,
                positionMismatchFaces, attributeMismatchFaces, missing, extra
        );
    }

    private static int patchU(ExposedGridFace face) {
        return switch (face.face()) {
            case EAST, WEST -> face.blockZ();
            case UP, DOWN, SOUTH, NORTH -> face.blockX();
        };
    }

    private static int patchV(ExposedGridFace face) {
        return switch (face.face()) {
            case EAST, WEST, SOUTH, NORTH -> face.blockY();
            case UP, DOWN -> face.blockZ();
        };
    }

    private static long pack(int u, int v) {
        return ((long) u << 32) ^ (v & 0xffffffffL);
    }

    private static Set<ExposedGridFaceKey> theoreticalFaces(
            BodyBounds bounds,
            SolidCellLookup solidCells
    ) {
        int minX = (int) Math.floor(bounds.min().x());
        int minY = (int) Math.floor(bounds.min().y());
        int minZ = (int) Math.floor(bounds.min().z());
        int maxX = (int) Math.ceil(bounds.max().x());
        int maxY = (int) Math.ceil(bounds.max().y());
        int maxZ = (int) Math.ceil(bounds.max().z());
        Set<ExposedGridFaceKey> result = new LinkedHashSet<>();
        for (int y = minY; y < maxY; y++) {
            for (int z = minZ; z < maxZ; z++) {
                for (int x = minX; x < maxX; x++) {
                    if (!solidCells.isSolid(x, y, z)) {
                        continue;
                    }
                    for (Direction direction : DIRECTIONS) {
                        if (!solidCells.isSolid(
                                x + direction.dx(),
                                y + direction.dy(),
                                z + direction.dz()
                        )) {
                            result.add(new ExposedGridFaceKey(x, y, z, direction.face()));
                        }
                    }
                }
            }
        }
        return result;
    }

    private static double expectedPlane(BodyBounds bounds, ExposedGridFace face) {
        return SurfaceTextureMapper.rawFacePlane(bounds, face);
    }

    private static double mappedPlane(BodyBounds bounds, ExposedGridFace face) {
        double depth = SurfaceTextureMapper.mappedDepth(bounds, face);
        return switch (face.face()) {
            case EAST -> bounds.max().x() - depth * bounds.sizeX();
            case WEST -> bounds.min().x() + depth * bounds.sizeX();
            case UP -> bounds.max().y() - depth * bounds.sizeY();
            case DOWN -> bounds.min().y() + depth * bounds.sizeY();
            case SOUTH -> bounds.max().z() - depth * bounds.sizeZ();
            case NORTH -> bounds.min().z() + depth * bounds.sizeZ();
        };
    }

    private static double inwardDepth(BodyBounds bounds, ExposedGridFace face) {
        double plane = expectedPlane(bounds, face);
        return switch (face.face()) {
            case EAST -> (bounds.max().x() - plane) / bounds.sizeX();
            case WEST -> (plane - bounds.min().x()) / bounds.sizeX();
            case UP -> (bounds.max().y() - plane) / bounds.sizeY();
            case DOWN -> (plane - bounds.min().y()) / bounds.sizeY();
            case SOUTH -> (bounds.max().z() - plane) / bounds.sizeZ();
            case NORTH -> (plane - bounds.min().z()) / bounds.sizeZ();
        };
    }

    private static double axisSize(BodyBounds bounds, SensorFace face) {
        return switch (face) {
            case EAST, WEST -> bounds.sizeX();
            case UP, DOWN -> bounds.sizeY();
            case SOUTH, NORTH -> bounds.sizeZ();
        };
    }

    private static int toCell(double value, int cells) {
        double clamped = Math.max(0.0, Math.min(0.999999, value));
        return Math.min(cells - 1, (int) Math.floor(clamped * cells));
    }

    @FunctionalInterface
    public interface SolidCellLookup {
        boolean isSolid(int x, int y, int z);
    }

    public record Result(
            int theoreticalFaces,
            int submittedFaces,
            int duplicateFaces,
            List<ExposedGridFaceKey> missingFaces,
            List<ExposedGridFaceKey> extraFaces,
            List<PositionMismatch> positionMismatches
    ) {
        public Result {
            missingFaces = List.copyOf(missingFaces);
            extraFaces = List.copyOf(extraFaces);
            positionMismatches = List.copyOf(positionMismatches);
        }

        public boolean matches() {
            return duplicateFaces == 0 && missingFaces.isEmpty()
                    && extraFaces.isEmpty() && positionMismatches.isEmpty();
        }
    }

    public record ProjectionResult(
            int submittedFaces,
            int addressedTexels,
            int positiveTexels,
            int texelCollisions,
            int extraTexels,
            List<ExposedGridFaceKey> hiddenByProjection,
            List<PositionMismatch> positionMismatches
    ) {
        public ProjectionResult {
            hiddenByProjection = List.copyOf(hiddenByProjection);
            positionMismatches = List.copyOf(positionMismatches);
        }
    }

    public record PatchResult(
            int submittedFaces,
            int patchedFaces,
            int patchCount,
            int duplicateFaces,
            int phantomCells,
            int outOfRectangleFaces,
            int positionMismatchFaces,
            int attributeMismatchFaces,
            List<ExposedGridFaceKey> missingFaces,
            List<ExposedGridFaceKey> extraFaces
    ) {
        public PatchResult {
            missingFaces = List.copyOf(missingFaces);
            extraFaces = List.copyOf(extraFaces);
        }

        public boolean matches() {
            return submittedFaces == patchedFaces
                    && duplicateFaces == 0
                    && phantomCells == 0
                    && outOfRectangleFaces == 0
                    && positionMismatchFaces == 0
                    && attributeMismatchFaces == 0
                    && missingFaces.isEmpty()
                    && extraFaces.isEmpty();
        }
    }

    public record PositionMismatch(
            ExposedGridFaceKey key,
            double expectedCoordinate,
            double actualCoordinate,
            double absoluteError
    ) {
    }

    private record Direction(int dx, int dy, int dz, SensorFace face) {
    }

    private record TexelRef(SensorFace face, int u, int v) {
    }
}
