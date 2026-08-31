package com.verr1.simlib.core.surface;


import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarSignature;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.signal.SensorFace;

import java.util.ArrayList;
import java.util.List;

/**
 * The single ingestion boundary for ship sensor data.
 *
 * <p>The resulting six faces are the far-field/runtime LOD representation. Authoritative raw
 * faces remain available for resolvable near-field IR projection and radar scatter cells,
 * where one cardinal depth layer cannot represent surfaces revealed by oblique parallax.</p>
 */
public final class SurfaceTextureMapper {
    private SurfaceTextureMapper() {
    }

    public static List<SixFaceSignalTexture> mapLods(
            BodyBounds bounds,
            List<ExposedGridFace> exposedFaces,
            List<Integer> resolutions,
            SensorMaterialRegistry materials
    ) {
        List<SixFaceSignalTexture> textures = new ArrayList<>(resolutions.size());
        for (int resolution : resolutions) {
            SixFaceSignalTexture texture = SixFaceSignalTexture.dynamic(bounds, resolution);
            for (ExposedGridFace face : exposedFaces) {
                add(texture, bounds, face, materials);
            }
            textures.add(texture);
        }
        return List.copyOf(textures);
    }

    public static PhysicalCubeEntity ensureMapped(
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials
    ) {
        if (entity.rawFaces().isEmpty() || entity.texture().totalRadarCrossSection() > 0.0) {
            return entity;
        }
        List<Integer> resolutions = entity.textureLods().stream()
                .map(SixFaceSignalTexture::resolution)
                .distinct()
                .toList();
        if (resolutions.isEmpty()) {
            resolutions = List.of(entity.texture().resolution());
        }
        List<SixFaceSignalTexture> mapped = mapLods(
                entity.bounds(), entity.rawFaces(), resolutions, materials
        );
        return new PhysicalCubeEntity(
                entity.entityId(), entity.type(), entity.bounds(), entity.transform(),
                mapped.get(0), entity.rawFaces(), mapped
        );
    }

    public static PhysicalCubeEntity mapAuthoritativeFaces(
            PhysicalCubeEntity entity,
            SensorMaterialRegistry materials
    ) {
        if (entity.rawFaces().isEmpty()) {
            return entity;
        }
        List<Integer> resolutions = entity.textureLods().stream()
                .map(SixFaceSignalTexture::resolution)
                .distinct()
                .toList();
        if (resolutions.isEmpty()) {
            resolutions = List.of(entity.texture().resolution());
        }
        List<SixFaceSignalTexture> mapped = mapLods(
                entity.bounds(), entity.rawFaces(), resolutions, materials
        );
        return new PhysicalCubeEntity(
                entity.entityId(), entity.type(), entity.bounds(), entity.transform(),
                mapped.get(0), entity.rawFaces(), mapped
        );
    }

    public static PhysicalCubeEntity withRadarProxy(
            PhysicalCubeEntity entity,
            RadarSignature signature
    ) {
        List<SixFaceSignalTexture> textures = entity.textureLods().stream()
                .map(SixFaceSignalTexture::copy)
                .toList();
        for (SixFaceSignalTexture texture : textures) {
            for (SensorFace face : SensorFace.values()) {
                double crossSection = signature.reflectivity()
                        * signature.surfaceMap().crossSection(face);
                FaceSignalTexture mappedFace = texture.face(face);
                double perTexel = crossSection / (mappedFace.width() * (double) mappedFace.height());
                for (int v = 0; v < mappedFace.height(); v++) {
                    for (int u = 0; u < mappedFace.width(); u++) {
                        mappedFace.addRadarSampleNormalized(
                                (u + 0.5) / mappedFace.width(),
                                (v + 0.5) / mappedFace.height(),
                                perTexel,
                                signature.specularExponent(),
                                0.0f
                        );
                    }
                }
            }
        }
        SixFaceSignalTexture primary = textures.get(0);
        return new PhysicalCubeEntity(
                entity.entityId(), entity.type(), entity.bounds(), entity.transform(),
                primary, entity.rawFaces(), textures
        );
    }

    public static PhysicalCubeEntity withoutRadarProxy(PhysicalCubeEntity entity) {
        List<SixFaceSignalTexture> textures = entity.textureLods().stream()
                .map(SixFaceSignalTexture::copy)
                .toList();
        for (SixFaceSignalTexture texture : textures) {
            for (SensorFace face : SensorFace.values()) {
                texture.face(face).clearRadar();
            }
        }
        SixFaceSignalTexture primary = textures.get(0);
        return new PhysicalCubeEntity(
                entity.entityId(), entity.type(), entity.bounds(), entity.transform(),
                primary, entity.rawFaces(), textures
        );
    }

    public static void add(
            SixFaceSignalTexture texture,
            BodyBounds bounds,
            ExposedGridFace face,
            SensorMaterialRegistry materials
    ) {
        FaceUvRect rect = mapGridFaceRect(bounds, face);
        texture.face(face.face()).addSurfaceSampleRect(
                rect.u0(), rect.v0(), rect.u1(), rect.v1(),
                face.temperatureKelvin(), mappedDepth(bounds, face), face.exposed(),
                materials.get(face.materialId()), face.areaSquareMeters()
        );
    }

    /**
     * The local coordinate of the actual block-face plane along its normal, after the
     * optional normalized {@code face.depth()} inward offset. This is the single source of
     * truth for both signal-texture mapping and world-space face reconstruction.
     */
    public static double rawFacePlane(BodyBounds bounds, ExposedGridFace face) {
        double depth = Math.max(0.0, Math.min(1.0, face.depth()));
        return switch (face.face()) {
            case EAST -> face.blockX() + 1.0 - depth * axisSize(bounds, SensorFace.EAST);
            case WEST -> face.blockX() + depth * axisSize(bounds, SensorFace.WEST);
            case UP -> face.blockY() + 1.0 - depth * axisSize(bounds, SensorFace.UP);
            case DOWN -> face.blockY() + depth * axisSize(bounds, SensorFace.DOWN);
            case SOUTH -> face.blockZ() + 1.0 - depth * axisSize(bounds, SensorFace.SOUTH);
            case NORTH -> face.blockZ() + depth * axisSize(bounds, SensorFace.NORTH);
        };
    }

    /**
     * Converts the authoritative block-face plane into an inward distance from the
     * corresponding bounding-box face. The optional input depth remains an extra
     * normalized inset for compatibility with procedural/non-cubic surface sources.
     */
    public static float mappedDepth(BodyBounds bounds, ExposedGridFace face) {
        double outer = switch (face.face()) {
            case EAST -> bounds.max().x();
            case WEST -> bounds.min().x();
            case UP -> bounds.max().y();
            case DOWN -> bounds.min().y();
            case SOUTH -> bounds.max().z();
            case NORTH -> bounds.min().z();
        };
        double size = axisSize(bounds, face.face());
        double inwardDistance = switch (face.face()) {
            case EAST -> outer - rawFacePlane(bounds, face);
            case WEST -> rawFacePlane(bounds, face) - outer;
            case UP -> outer - rawFacePlane(bounds, face);
            case DOWN -> rawFacePlane(bounds, face) - outer;
            case SOUTH -> outer - rawFacePlane(bounds, face);
            case NORTH -> rawFacePlane(bounds, face) - outer;
        };
        double normalized = Double.isFinite(inwardDistance) && size > 1.0e-9
                ? inwardDistance / size
                : 0.0;
        return (float) Math.max(0.0, Math.min(1.0, normalized));
    }

    private static double axisSize(BodyBounds bounds, SensorFace face) {
        return switch (face) {
            case EAST, WEST -> bounds.sizeX();
            case UP, DOWN -> bounds.sizeY();
            case SOUTH, NORTH -> bounds.sizeZ();
        };
    }

    /** Center point of a block face in normalized bounding-box face coordinates. */
    public static FaceUv mapGridFace(BodyBounds bounds, ExposedGridFace face) {
        FaceUvRect rect = mapGridFaceRect(bounds, face);
        return new FaceUv(
                (rect.u0() + rect.u1()) * 0.5,
                (rect.v0() + rect.v1()) * 0.5
        );
    }

    /**
     * Full normalized footprint of a block face on its bounding-box face. Face texels are
     * rasterized from this rectangle, so a face that straddles a texel boundary contributes
     * its actual area share to every covered texel and uncovered texels stay transparent.
     */
    public static FaceUvRect mapGridFaceRect(BodyBounds bounds, ExposedGridFace face) {
        return switch (face.face()) {
            case EAST, WEST -> new FaceUvRect(
                    normalize(face.blockZ(), bounds.min().z(), bounds.sizeZ()),
                    normalize(face.blockY(), bounds.min().y(), bounds.sizeY()),
                    normalize(face.blockZ() + 1.0, bounds.min().z(), bounds.sizeZ()),
                    normalize(face.blockY() + 1.0, bounds.min().y(), bounds.sizeY())
            );
            case UP, DOWN -> new FaceUvRect(
                    normalize(face.blockX(), bounds.min().x(), bounds.sizeX()),
                    normalize(face.blockZ(), bounds.min().z(), bounds.sizeZ()),
                    normalize(face.blockX() + 1.0, bounds.min().x(), bounds.sizeX()),
                    normalize(face.blockZ() + 1.0, bounds.min().z(), bounds.sizeZ())
            );
            case SOUTH, NORTH -> new FaceUvRect(
                    normalize(face.blockX(), bounds.min().x(), bounds.sizeX()),
                    normalize(face.blockY(), bounds.min().y(), bounds.sizeY()),
                    normalize(face.blockX() + 1.0, bounds.min().x(), bounds.sizeX()),
                    normalize(face.blockY() + 1.0, bounds.min().y(), bounds.sizeY())
            );
        };
    }

    /** Area share of one texel inside a face footprint. */
    public static double overlapAreaFraction(
            FaceUvRect rect,
            int u,
            int v,
            int width,
            int height
    ) {
        if (rect == null || width <= 0 || height <= 0
                || u < 0 || u >= width || v < 0 || v >= height) {
            return 0.0;
        }
        double rectWidth = rect.u1() - rect.u0();
        double rectHeight = rect.v1() - rect.v0();
        if (!(rectWidth > 1.0e-12) || !(rectHeight > 1.0e-12)) {
            return 0.0;
        }
        double overlapU = Math.max(0.0, Math.min((u + 1.0) / width, rect.u1())
                - Math.max(u / (double) width, rect.u0()));
        double overlapV = Math.max(0.0, Math.min((v + 1.0) / height, rect.v1())
                - Math.max(v / (double) height, rect.v0()));
        return Math.max(0.0, (overlapU / rectWidth) * (overlapV / rectHeight));
    }

    private static double normalize(double value, double min, double size) {
        return Math.max(0.0, Math.min(1.0, (value - min) / Math.max(1.0e-9, size)));
    }

    public record FaceUv(double u, double v) {
    }

    public record FaceUvRect(double u0, double v0, double u1, double v1) {
        public FaceUvRect {
            if (!Double.isFinite(u0) || !Double.isFinite(v0)
                    || !Double.isFinite(u1) || !Double.isFinite(v1)) {
                throw new IllegalArgumentException("face UV rectangle must be finite");
            }
        }

        public double width() {
            return u1 - u0;
        }

        public double height() {
            return v1 - v0;
        }
    }
}
