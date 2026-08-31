package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Matrix3d;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.DihedralScattererExtractor;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.FaceSignalTexture;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds query-relative, resolution-cell radar scatterers from one physical entity.
 *
 * <p>The source is authoritative exposed faces when they are affordable and the target is
 * close enough to resolve them; otherwise it is the existing six-face texture LOD. Surface
 * samples first pass through a small angular z-buffer, so the target occludes only its own
 * overlapping patches instead of being ignored wholesale or treated as one blocking AABB.
 * The surviving samples are then conservatively merged into range/azimuth/elevation cells.
 * Merging always preserves total aspect RCS.</p>
 */
final class RadarScatterCellBuilder {
    static final int AZIMUTH_CELLS_PER_BEAM = 4;
    static final int ELEVATION_CELLS_PER_BEAM = 3;
    static final int MAX_CELLS = 64;
    private static final int SELF_OCCLUSION_SUBCELLS = 4;
    private static final int MAX_AUTHORITATIVE_FACES = 8_192;
    private static final double EPSILON = 1.0e-9;

    private RadarScatterCellBuilder() {
    }

    static List<Cell> build(
            RadarQuery query,
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            double targetDistance
    ) {
        double azimuthWidth = azimuthCellWidth(query);
        double elevationWidth = elevationCellWidth(query);
        List<Leaf> surfaceLeaves = surfaceLeaves(
                query, entity, materials, forward, right, orthogonalUp,
                targetDistance, azimuthWidth, elevationWidth
        );
        addDihedralLeaves(
                surfaceLeaves, query, entity, materials,
                forward, right, orthogonalUp
        );
        if (surfaceLeaves.isEmpty()) {
            return List.of();
        }

        List<Leaf> selfVisible = selfVisible(
                surfaceLeaves,
                azimuthWidth / SELF_OCCLUSION_SUBCELLS,
                elevationWidth / SELF_OCCLUSION_SUBCELLS
        );
        if (selfVisible.isEmpty()) {
            return List.of();
        }

        int mergeScale = 1;
        Map<CellKey, Accumulator> accumulated = accumulate(
                query, selfVisible, azimuthWidth, elevationWidth, mergeScale
        );
        while (accumulated.size() > MAX_CELLS && mergeScale < 64) {
            mergeScale *= 2;
            accumulated = accumulate(
                    query, selfVisible, azimuthWidth, elevationWidth, mergeScale
            );
        }

        List<Cell> cells = accumulated.values().stream()
                .map(Accumulator::finish)
                .sorted(Comparator.comparingDouble(Cell::rangeMeters)
                        .thenComparingDouble(Cell::azimuthRadians)
                        .thenComparingDouble(Cell::elevationRadians))
                .toList();
        if (cells.size() <= MAX_CELLS) {
            return cells;
        }
        // Defensive fallback for unusual CW/zero-resolution configurations. Keep the
        // strongest cells, but sort the returned subset spatially for deterministic output.
        return cells.stream()
                .sorted(Comparator.comparingDouble(Cell::aspectCrossSection).reversed()
                        .thenComparingLong(Cell::fingerprint))
                .limit(MAX_CELLS)
                .sorted(Comparator.comparingDouble(Cell::rangeMeters)
                        .thenComparingDouble(Cell::azimuthRadians)
                        .thenComparingDouble(Cell::elevationRadians))
                .toList();
    }

    static double azimuthCellWidth(RadarQuery query) {
        return Math.max(
                1.0e-6,
                2.0 * query.beamAzHalfWidthRadians() / AZIMUTH_CELLS_PER_BEAM
        );
    }

    static double elevationCellWidth(RadarQuery query) {
        return Math.max(
                1.0e-6,
                2.0 * query.beamElHalfWidthRadians() / ELEVATION_CELLS_PER_BEAM
        );
    }

    private static List<Leaf> surfaceLeaves(
            RadarQuery query,
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            double targetDistance,
            double azimuthWidth,
            double elevationWidth
    ) {
        boolean useAuthoritative = !entity.rawFaces().isEmpty()
                && entity.rawFaces().size() <= MAX_AUTHORITATIVE_FACES
                && targetDistance <= Math.max(1.0, entity.boundingRadius()) * 16.0;
        return useAuthoritative
                ? rawFaceLeaves(query, entity, materials, forward, right, orthogonalUp)
                : textureLeaves(
                        query, entity, materials, forward, right, orthogonalUp,
                        targetDistance, azimuthWidth, elevationWidth
                );
    }

    private static List<Leaf> rawFaceLeaves(
            RadarQuery query,
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp
    ) {
        List<Leaf> leaves = new ArrayList<>(entity.rawFaces().size());
        for (ExposedGridFace face : entity.rawFaces()) {
            if (!face.exposed() || face.areaSquareMeters() <= 0.0) {
                continue;
            }
            SensorMaterialProfile material = materials.get(face.materialId());
            double baseRcs = face.areaSquareMeters() * material.radarReflectivity();
            if (baseRcs <= EPSILON) {
                continue;
            }
            Vec3d localNormal = localNormal(face.face());
            Vec3d localPoint = rawFacePoint(entity.bounds(), face, localNormal);
            addLeaf(
                    leaves, query, entity, forward, right, orthogonalUp,
                    face.face(), localPoint, localNormal, baseRcs,
                    material.radarSpecularExponent(), material.radarDiffuseFraction(),
                    material.radarReflectivity(), rawFingerprint(face)
            );
        }
        return leaves;
    }

    private static List<Leaf> textureLeaves(
            RadarQuery query,
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            double targetDistance,
            double azimuthWidth,
            double elevationWidth
    ) {
        SixFaceSignalTexture texture = textureForResolution(
                entity, targetDistance, azimuthWidth, elevationWidth
        );
        int capacity = 0;
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture mapped = texture.face(face);
            capacity += mapped.width() * mapped.height();
        }
        List<Leaf> leaves = new ArrayList<>(capacity);
        for (SensorFace face : SensorFace.values()) {
            FaceSignalTexture mapped = texture.face(face);
            Vec3d normal = localNormal(face);
            for (int v = 0; v < mapped.height(); v++) {
                for (int u = 0; u < mapped.width(); u++) {
                    double baseRcs = mapped.radarCrossSectionAt(u, v);
                    if (baseRcs <= EPSILON) {
                        continue;
                    }
                    SensorMaterialProfile material = materials.get(mapped.materialIdAt(u, v));
                    Vec3d localPoint = facePoint(
                            entity.bounds(), face,
                            (u + 0.5) / mapped.width(),
                            (v + 0.5) / mapped.height(),
                            mapped.visibleDepthAt(u, v)
                    );
                    addLeaf(
                            leaves, query, entity, forward, right, orthogonalUp,
                            face, localPoint, normal, baseRcs,
                            material.radarSpecularExponent(), material.radarDiffuseFraction(),
                            material.radarReflectivity(), textureFingerprint(face, u, v)
                    );
                }
            }
        }
        return leaves;
    }

    /** Selects the finest existing texture that is useful at this radar's cell footprint. */
    private static SixFaceSignalTexture textureForResolution(
            PhysicalCubeEntity entity,
            double distance,
            double azimuthWidth,
            double elevationWidth
    ) {
        double crossRange = Math.max(1.0, distance * Math.min(azimuthWidth, elevationWidth));
        SixFaceSignalTexture selected = entity.textureLods().get(0);
        for (int index = entity.textureLods().size() - 1; index >= 0; index--) {
            SixFaceSignalTexture candidate = entity.textureLods().get(index);
            double texelSize = Math.max(
                    Math.max(entity.bounds().sizeX(), entity.bounds().sizeZ()),
                    entity.bounds().sizeY()
            ) / Math.max(1, candidate.resolution());
            selected = candidate;
            if (texelSize <= crossRange * 0.5) {
                break;
            }
        }
        return selected;
    }

    private static void addDihedralLeaves(
            List<Leaf> leaves,
            RadarQuery query,
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp
    ) {
        if (entity.rawFaces().isEmpty()) {
            return;
        }
        int index = 0;
        for (RadarScatterer scatterer : DihedralScattererExtractor.scatterers(entity, materials)) {
            Vec3d worldPoint = localToWorld(entity, scatterer.localPosition());
            Vec3d offset = subtract(worldPoint, query.origin());
            double range = length(offset);
            if (range <= EPSILON || range > query.maxRange()) {
                index++;
                continue;
            }
            Vec3d direction = scale(offset, 1.0 / range);
            Vec3d localDirection = worldToLocalDirection(entity, scale(direction, -1.0));
            double sigma = scatterer.crossSection(query.wavelength(), localDirection);
            if (sigma <= EPSILON) {
                index++;
                continue;
            }
            Projection projection = project(direction, forward, right, orthogonalUp);
            leaves.add(new Leaf(
                    worldPoint, faceNormalWorld(entity, scatterer.faceA()),
                    range, projection.azimuth(), projection.elevation(), sigma,
                    mix64(0x6a09e667f3bcc909L ^ index++ ^ scatterer.faceA().ordinal() * 31L
                            ^ scatterer.faceB().ordinal() * 131L)
            ));
        }
    }

    private static void addLeaf(
            List<Leaf> leaves,
            RadarQuery query,
            PhysicalCubeEntity entity,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp,
            SensorFace face,
            Vec3d localPoint,
            Vec3d localNormal,
            double baseRcs,
            double specularExponent,
            double diffuseFraction,
            double reflectivity,
            long fingerprint
    ) {
        Vec3d worldPoint = localToWorld(entity, localPoint);
        Vec3d worldNormal = rotate(entity.transform().rotationMatrix(), localNormal);
        Vec3d offset = subtract(worldPoint, query.origin());
        double range = length(offset);
        if (range <= EPSILON || range > query.maxRange()) {
            return;
        }
        Vec3d direction = scale(offset, 1.0 / range);
        double facing = Math.max(0.0, -dot(worldNormal, direction));
        if (facing <= EPSILON) {
            return;
        }
        double aspectRcs = baseRcs * RadarScattering.aspectLobe(
                facing, specularExponent, diffuseFraction, reflectivity
        );
        if (aspectRcs <= EPSILON) {
            return;
        }
        Projection projection = project(direction, forward, right, orthogonalUp);
        if (Math.abs(projection.azimuth()) > query.halfAngleRadians()
                || Math.abs(projection.elevation()) > query.halfAngleRadians()) {
            return;
        }
        leaves.add(new Leaf(
                worldPoint, worldNormal, range,
                projection.azimuth(), projection.elevation(), aspectRcs,
                mix64(fingerprint ^ face.ordinal() * 0x9e3779b97f4a7c15L)
        ));
    }

    private static List<Leaf> selfVisible(
            List<Leaf> leaves,
            double microAzimuthWidth,
            double microElevationWidth
    ) {
        Map<AngularKey, Leaf> nearest = new LinkedHashMap<>();
        for (Leaf leaf : leaves) {
            AngularKey key = new AngularKey(
                    quantize(leaf.azimuthRadians(), microAzimuthWidth),
                    quantize(leaf.elevationRadians(), microElevationWidth)
            );
            Leaf previous = nearest.get(key);
            if (previous == null) {
                nearest.put(key, leaf);
            } else if (Math.abs(leaf.rangeMeters() - previous.rangeMeters()) <= 0.75) {
                // Co-planar neighboring faces inside one microcell are unresolved, not
                // mutually occluding. Preserve their energy by merging at the nearer point.
                Leaf nearer = leaf.rangeMeters() < previous.rangeMeters() ? leaf : previous;
                Leaf farther = nearer == leaf ? previous : leaf;
                nearest.put(key, nearer.withAdditionalRcs(
                        farther.aspectRcs(), farther.fingerprint()
                ));
            } else if (leaf.rangeMeters() < previous.rangeMeters()) {
                nearest.put(key, leaf);
            }
        }
        return new ArrayList<>(nearest.values());
    }

    private static Map<CellKey, Accumulator> accumulate(
            RadarQuery query,
            List<Leaf> leaves,
            double azimuthWidth,
            double elevationWidth,
            int mergeScale
    ) {
        Map<CellKey, Accumulator> accumulated = new HashMap<>();
        for (Leaf leaf : leaves) {
            int rawRangeBin = rangeBin(query, leaf.rangeMeters());
            int rawAzimuthBin = quantize(leaf.azimuthRadians(), azimuthWidth);
            int rawElevationBin = quantize(leaf.elevationRadians(), elevationWidth);
            CellKey key = new CellKey(
                    rawRangeBin < 0 ? -1 : Math.floorDiv(rawRangeBin, mergeScale),
                    Math.floorDiv(rawAzimuthBin, mergeScale),
                    Math.floorDiv(rawElevationBin, mergeScale)
            );
            accumulated.computeIfAbsent(key, ignored -> new Accumulator())
                    .add(leaf);
        }
        return accumulated;
    }

    private static int rangeBin(RadarQuery query, double range) {
        if (query.waveform() == RadarWaveform.CW) {
            // CW has no measured range, but geometry still needs finite spatial cells for
            // partial occlusion and multipath. Use a conservative 2% synthetic resolution.
            return (int) Math.floor(range / Math.max(1.0, range * 0.02));
        }
        double resolution = query.sensorProfile().rangeResolutionMeters();
        if (!Double.isFinite(resolution) || resolution <= 0.0) {
            resolution = 1.0;
        }
        return (int) Math.max(0.0, Math.floor(range / resolution));
    }

    private static int quantize(double value, double width) {
        return (int) Math.round(value / Math.max(1.0e-9, width));
    }

    private static Vec3d rawFacePoint(BodyBounds bounds, ExposedGridFace face, Vec3d normal) {
        Vec3d point = switch (face.face()) {
            case EAST -> new Vec3d(face.blockX() + 1.0, face.blockY() + 0.5, face.blockZ() + 0.5);
            case WEST -> new Vec3d(face.blockX(), face.blockY() + 0.5, face.blockZ() + 0.5);
            case UP -> new Vec3d(face.blockX() + 0.5, face.blockY() + 1.0, face.blockZ() + 0.5);
            case DOWN -> new Vec3d(face.blockX() + 0.5, face.blockY(), face.blockZ() + 0.5);
            case SOUTH -> new Vec3d(face.blockX() + 0.5, face.blockY() + 0.5, face.blockZ() + 1.0);
            case NORTH -> new Vec3d(face.blockX() + 0.5, face.blockY() + 0.5, face.blockZ());
        };
        double axisSize = switch (face.face()) {
            case EAST, WEST -> bounds.sizeX();
            case UP, DOWN -> bounds.sizeY();
            case SOUTH, NORTH -> bounds.sizeZ();
        };
        return subtract(point, scale(normal, face.depth() * axisSize));
    }

    private static Vec3d facePoint(
            BodyBounds bounds,
            SensorFace face,
            double u,
            double v,
            double depth
    ) {
        double x = bounds.min().x() + clamp01(u) * bounds.sizeX();
        double y = bounds.min().y() + clamp01(v) * bounds.sizeY();
        double zU = bounds.min().z() + clamp01(u) * bounds.sizeZ();
        double zV = bounds.min().z() + clamp01(v) * bounds.sizeZ();
        double d = clamp01(depth);
        return switch (face) {
            case EAST -> new Vec3d(bounds.max().x() - d * bounds.sizeX(), y, zU);
            case WEST -> new Vec3d(bounds.min().x() + d * bounds.sizeX(), y, zU);
            case UP -> new Vec3d(x, bounds.max().y() - d * bounds.sizeY(), zV);
            case DOWN -> new Vec3d(x, bounds.min().y() + d * bounds.sizeY(), zV);
            case SOUTH -> new Vec3d(x, y, bounds.max().z() - d * bounds.sizeZ());
            case NORTH -> new Vec3d(x, y, bounds.min().z() + d * bounds.sizeZ());
        };
    }

    private static Vec3d localNormal(SensorFace face) {
        return switch (face) {
            case EAST -> new Vec3d(1.0, 0.0, 0.0);
            case WEST -> new Vec3d(-1.0, 0.0, 0.0);
            case UP -> new Vec3d(0.0, 1.0, 0.0);
            case DOWN -> new Vec3d(0.0, -1.0, 0.0);
            case SOUTH -> new Vec3d(0.0, 0.0, 1.0);
            case NORTH -> new Vec3d(0.0, 0.0, -1.0);
        };
    }

    private static Vec3d faceNormalWorld(PhysicalCubeEntity entity, SensorFace face) {
        return rotate(entity.transform().rotationMatrix(), localNormal(face));
    }

    private static Vec3d localToWorld(PhysicalCubeEntity entity, Vec3d local) {
        Vec3d center = entity.bounds().center();
        Vec3d relative = subtract(local, center);
        return add(entity.transform().position(), rotate(entity.transform().rotationMatrix(), relative));
    }

    private static Vec3d worldToLocalDirection(PhysicalCubeEntity entity, Vec3d worldDirection) {
        Matrix3d m = entity.transform().rotationMatrix();
        return new Vec3d(
                m.m00() * worldDirection.x() + m.m10() * worldDirection.y() + m.m20() * worldDirection.z(),
                m.m01() * worldDirection.x() + m.m11() * worldDirection.y() + m.m21() * worldDirection.z(),
                m.m02() * worldDirection.x() + m.m12() * worldDirection.y() + m.m22() * worldDirection.z()
        );
    }

    private static Vec3d rotate(Matrix3d rotation, Vec3d value) {
        return new Vec3d(
                rotation.m00() * value.x() + rotation.m01() * value.y() + rotation.m02() * value.z(),
                rotation.m10() * value.x() + rotation.m11() * value.y() + rotation.m12() * value.z(),
                rotation.m20() * value.x() + rotation.m21() * value.y() + rotation.m22() * value.z()
        );
    }

    private static Projection project(
            Vec3d direction,
            Vec3d forward,
            Vec3d right,
            Vec3d orthogonalUp
    ) {
        double ahead = dot(direction, forward);
        double side = dot(direction, right);
        double vertical = dot(direction, orthogonalUp);
        return new Projection(
                Math.atan2(side, ahead),
                Math.atan2(vertical, Math.sqrt(ahead * ahead + side * side))
        );
    }

    private static long rawFingerprint(ExposedGridFace face) {
        long value = Integer.toUnsignedLong(face.blockX());
        value = mix64(value ^ (Integer.toUnsignedLong(face.blockY()) << 21));
        value = mix64(value ^ (Integer.toUnsignedLong(face.blockZ()) << 42));
        return mix64(value ^ face.face().ordinal());
    }

    private static long textureFingerprint(SensorFace face, int u, int v) {
        return mix64(face.ordinal() * 0x9e3779b97f4a7c15L
                ^ Integer.toUnsignedLong(u) << 32
                ^ Integer.toUnsignedLong(v));
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static Vec3d normalize(Vec3d value) {
        double magnitude = length(value);
        return magnitude <= EPSILON ? Vec3d.ZERO : scale(value, 1.0 / magnitude);
    }

    private static double length(Vec3d value) {
        return Math.sqrt(dot(value, value));
    }

    private static Vec3d add(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() + right.x(), left.y() + right.y(), left.z() + right.z());
    }

    private static Vec3d subtract(Vec3d left, Vec3d right) {
        return new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
    }

    private static Vec3d scale(Vec3d value, double factor) {
        return new Vec3d(value.x() * factor, value.y() * factor, value.z() * factor);
    }

    private static double dot(Vec3d left, Vec3d right) {
        return left.x() * right.x() + left.y() * right.y() + left.z() * right.z();
    }

    record Cell(
            long fingerprint,
            Vec3d point,
            Vec3d normal,
            double rangeMeters,
            double azimuthRadians,
            double elevationRadians,
            double aspectCrossSection
    ) {
    }

    private record Leaf(
            Vec3d point,
            Vec3d normal,
            double rangeMeters,
            double azimuthRadians,
            double elevationRadians,
            double aspectRcs,
            long fingerprint
    ) {
        Leaf withAdditionalRcs(double additionalRcs, long additionalFingerprint) {
            return new Leaf(
                    point, normal, rangeMeters, azimuthRadians, elevationRadians,
                    aspectRcs + additionalRcs, mix64(fingerprint ^ additionalFingerprint)
            );
        }
    }

    private record AngularKey(int azimuth, int elevation) {
    }

    private record CellKey(int range, int azimuth, int elevation) {
    }

    private record Projection(double azimuth, double elevation) {
    }

    private static final class Accumulator {
        private double totalRcs;
        private double weightedX;
        private double weightedY;
        private double weightedZ;
        private double weightedNormalX;
        private double weightedNormalY;
        private double weightedNormalZ;
        private double weightedRange;
        private double weightedAzimuth;
        private double weightedElevation;
        private double strongestRcs;
        private Vec3d strongestNormal = Vec3d.ZERO;
        private long fingerprint;

        void add(Leaf leaf) {
            double weight = leaf.aspectRcs();
            totalRcs += weight;
            weightedX += leaf.point().x() * weight;
            weightedY += leaf.point().y() * weight;
            weightedZ += leaf.point().z() * weight;
            weightedNormalX += leaf.normal().x() * weight;
            weightedNormalY += leaf.normal().y() * weight;
            weightedNormalZ += leaf.normal().z() * weight;
            weightedRange += leaf.rangeMeters() * weight;
            weightedAzimuth += leaf.azimuthRadians() * weight;
            weightedElevation += leaf.elevationRadians() * weight;
            if (weight > strongestRcs) {
                strongestRcs = weight;
                strongestNormal = leaf.normal();
            }
            fingerprint = mix64(fingerprint ^ leaf.fingerprint());
        }

        Cell finish() {
            Vec3d point = new Vec3d(
                    weightedX / totalRcs,
                    weightedY / totalRcs,
                    weightedZ / totalRcs
            );
            Vec3d normal = normalize(new Vec3d(
                    weightedNormalX, weightedNormalY, weightedNormalZ
            ));
            if (normal == Vec3d.ZERO) {
                normal = strongestNormal;
            }
            return new Cell(
                    fingerprint, point, normal,
                    weightedRange / totalRcs,
                    weightedAzimuth / totalRcs,
                    weightedElevation / totalRcs,
                    totalRcs
            );
        }
    }
}
