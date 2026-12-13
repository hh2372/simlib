package com.verr1.simlib.core.world;


import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.propagation.OcclusionMath;
import com.verr1.simlib.core.propagation.OcclusionSegment;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import com.verr1.simlib.core.math.Vec3d;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Public terrain query entry. Paged worlds trace an immutable 1 m snapshot.
 * Legacy callers can still build the 2 m height-field variant from coarse cells.
 */
public final class HybridTerrainIndex {
    private static final ThreadLocal<TraceScratch> TRACE_SCRATCH =
            ThreadLocal.withInitial(TraceScratch::new);
    private static final double SUBCELL_SIZE = 2.0;
    private static final double TILE_SIZE_16 = 16.0;
    private static final double TILE_SIZE_64 = 64.0;
    private static final double TILE_SIZE_512 = 512.0;
    private static final double TILE_SIZE_1024 = 1024.0;
    private static final short MARGIN_SUBCELL = 2;

    public final FlatHeightField heightField;
    private final Map<Long, Short> tileMax1024;

    private final TerrainQuerySnapshot voxels;

    HybridTerrainIndex(TerrainQuerySnapshot voxels) {
        this.voxels = voxels;
        heightField = FlatHeightField.empty();
        tileMax1024 = Map.of();
    }

    private HybridTerrainIndex(FlatHeightField heightField) {
        voxels = null;
        this.heightField = heightField;
        Map<Long, Short> maxima = new HashMap<>();
        for (FlatHeightFieldRegion region : heightField.regions()) {
            short maxY = region.maxSubcellY();
            if (maxY != FlatHeightField.NO_TERRAIN) {
                long key = tileKey(Math.floorDiv(region.regionX, 2), Math.floorDiv(region.regionZ, 2));
                maxima.merge(key, maxY, (left, right) -> (short) Math.max(left, right));
            }
        }
        this.tileMax1024 = Map.copyOf(maxima);
    }

    public static HybridTerrainIndex empty() {
        return new HybridTerrainIndex(FlatHeightField.empty());
    }

    public boolean paged() { return voxels != null; }

    public boolean isEmpty() {
        return voxels == null && heightField.isEmpty();
    }

    public static HybridTerrainIndex build(Collection<LodTerrainCell> terrainCells) {
        return buildFromField(FlatHeightField.build(terrainCells));
    }

    public static HybridTerrainIndex buildFromField(FlatHeightField field) {
        return field.isEmpty() ? empty() : new HybridTerrainIndex(field);
    }

    public OcclusionHit hitSegment(Vec3d origin, Vec3d target, double opaqueThreshold) {
        if (voxels != null) return voxels.trace(origin, target, opaqueThreshold);
        if (isEmpty() || !OcclusionMath.finite(origin) || !OcclusionMath.finite(target)) {
            return OcclusionHit.NONE;
        }
        double length = OcclusionMath.length(origin, target);
        if (length <= OcclusionMath.EPSILON) {
            return OcclusionHit.NONE;
        }

        double dy = target.y() - origin.y();

        double worldMinX = heightField.originSubcellX * SUBCELL_SIZE;
        double worldMinZ = heightField.originSubcellZ * SUBCELL_SIZE;
        double worldMaxX = worldMinX + heightField.sizeX * SUBCELL_SIZE;
        double worldMaxZ = worldMinZ + heightField.sizeZ * SUBCELL_SIZE;

        TraceScratch scratch = TRACE_SCRATCH.get();
        scratch.reset(this, origin, target, dy, length, opaqueThreshold);
        try {
            if (!OcclusionMath.intersectSegmentAabb(
                    origin, target,
                    worldMinX, Double.NEGATIVE_INFINITY, worldMinZ,
                    worldMaxX, Double.POSITIVE_INFINITY, worldMaxZ,
                    scratch.worldRange
            )) {
                return OcclusionHit.NONE;
            }
            OcclusionMath.traverseGrid(
                    origin, target, TILE_SIZE_1024,
                    scratch.worldRange[0], scratch.worldRange[1],
                    scratch.tile1024Visitor
            );

            if (Double.isInfinite(scratch.hitDistance)) {
                return OcclusionHit.NONE;
            }
            String occluderId = "terrain:"
                    + Math.floorDiv(scratch.hitSubX, 2) + ":"
                    + Math.floorDiv(scratch.hitSubY, 2) + ":"
                    + Math.floorDiv(scratch.hitSubZ, 2);
            return new OcclusionHit(OccluderType.TERRAIN, occluderId, scratch.hitDistance);
        } finally {
            scratch.release();
        }
    }

    public Vec3d surfaceNormal(Vec3d origin, Vec3d target, double hitDistance) {
        if (!Double.isFinite(hitDistance)) {
            return null;
        }
        double length = OcclusionMath.length(origin, target);
        if (length <= OcclusionMath.EPSILON) {
            return null;
        }
        double t = Math.max(0.0, Math.min(1.0, hitDistance / length));
        double hitX = origin.x() + (target.x() - origin.x()) * t;
        double hitY = origin.y() + (target.y() - origin.y()) * t;
        double hitZ = origin.z() + (target.z() - origin.z()) * t;
        return gridEntryNormal(origin, target, hitX, hitY, hitZ);
    }

    public String surfaceMaterialId(Vec3d hitPosition, Vec3d direction) {
        return voxels == null ? surfaceMaterialId(hitPosition) : voxels.material(hitPosition,direction);
    }

    public String surfaceMaterialId(Vec3d hitPosition) {
        if (voxels != null && hitPosition != null) return voxels.material(hitPosition, new Vec3d(0,0,0));
        if (hitPosition == null || !OcclusionMath.finite(hitPosition)) {
            return SensorMaterialProfile.DEFAULT_ID;
        }
        return heightField.materialIdAt(hitPosition.x(), hitPosition.y(), hitPosition.z());
    }

    private Vec3d gridEntryNormal(
            Vec3d origin,
            Vec3d target,
            double hitX,
            double hitY,
            double hitZ
    ) {
        double dx = target.x() - origin.x();
        double dy = target.y() - origin.y();
        double dz = target.z() - origin.z();
        double tolerance = 1.0e-6;
        boolean boundaryX = onGridBoundary(hitX, voxels == null ? SUBCELL_SIZE : 1.0, tolerance);
        boolean boundaryY = onGridBoundary(hitY, voxels == null ? SUBCELL_SIZE : 1.0, tolerance);
        boolean boundaryZ = onGridBoundary(hitZ, voxels == null ? SUBCELL_SIZE : 1.0, tolerance);
        double scoreX = boundaryX ? Math.abs(dx) : -1.0;
        double scoreY = boundaryY ? Math.abs(dy) : -1.0;
        double scoreZ = boundaryZ ? Math.abs(dz) : -1.0;
        if (scoreX < 0.0 && scoreY < 0.0 && scoreZ < 0.0) {
            scoreX = Math.abs(dx);
            scoreY = Math.abs(dy);
            scoreZ = Math.abs(dz);
        }
        if (scoreX >= scoreY && scoreX >= scoreZ) {
            return new Vec3d(dx >= 0.0 ? -1.0 : 1.0, 0.0, 0.0);
        }
        if (scoreY >= scoreZ) {
            return new Vec3d(0.0, dy >= 0.0 ? -1.0 : 1.0, 0.0);
        }
        return new Vec3d(0.0, 0.0, dz >= 0.0 ? -1.0 : 1.0);
    }

    private static boolean onGridBoundary(double value, double size, double tolerance) {
        double scaled = value / size;
        return Math.abs(scaled - Math.rint(scaled)) <= tolerance;
    }

    private static boolean intersectTile(
            Vec3d origin,
            Vec3d target,
            int tileX,
            int tileY,
            int tileZ,
            double tileSize,
            double[] range
    ) {
        double minX = tileX * tileSize;
        double minY = tileY * tileSize;
        double minZ = tileZ * tileSize;
        return OcclusionMath.intersectSegmentAabb(
                origin, target,
                minX, minY, minZ,
                minX + tileSize, minY + tileSize, minZ + tileSize,
                range
        );
    }

    private static long tileKey(int tileX, int tileZ) {
        return ((long) tileX << 32) | (tileZ & 0xFFFFFFFFL);
    }

    private static boolean rayPassesAbove(
            Vec3d origin,
            double dy,
            double tStart,
            double tEnd,
            short maxSubcellY
    ) {
        double rayY0 = origin.y() + dy * tStart;
        double rayY1 = origin.y() + dy * tEnd;
        double rayMinY = Math.min(rayY0, rayY1);
        double worldTileMaxY = (double) (maxSubcellY + MARGIN_SUBCELL) * SUBCELL_SIZE;
        return rayMinY > worldTileMaxY + OcclusionMath.EPSILON;
    }

    public List<OcclusionHit> hitSegments(List<OcclusionSegment> segments, double opaqueThreshold) {
        if (segments.isEmpty()) {
            return List.of();
        }
        if (LodParallelism.shouldParallelize(segments.size(), 64)) {
            List<OcclusionHit> results = LodParallelism.mapOrdered(
                    segments,
                    64,
                    (index, segment) -> hitSegment(segment.origin(), segment.target(), opaqueThreshold)
            );
            return List.copyOf(results);
        }
        OcclusionHit[] hits = new OcclusionHit[segments.size()];
        for (int i = 0; i < segments.size(); i++) {
            OcclusionSegment segment = segments.get(i);
            hits[i] = hitSegment(segment.origin(), segment.target(), opaqueThreshold);
        }
        return List.of(hits);
    }

    private static final class TraceScratch {
        final double[] worldRange = new double[2];
        final double[] tile1024Range = new double[2];
        final double[] tile512Range = new double[2];
        final double[] tile64Range = new double[2];
        final double[] tile16Range = new double[2];
        final OcclusionMath.GridVisitor tile1024Visitor = this::visitTile1024;
        final OcclusionMath.GridVisitor tile512Visitor = this::visitTile512;
        final OcclusionMath.GridVisitor tile64Visitor = this::visitTile64;
        final OcclusionMath.GridVisitor tile16Visitor = this::visitTile16;
        final OcclusionMath.GridVisitor subcellVisitor = this::visitSubcell;

        HybridTerrainIndex index;
        Vec3d origin;
        Vec3d target;
        double dy;
        double length;
        double opaqueThreshold;
        int originalCellX;
        int originalCellY;
        int originalCellZ;
        double hitDistance = Double.POSITIVE_INFINITY;
        int hitSubX;
        int hitSubY;
        int hitSubZ;

        void reset(
                HybridTerrainIndex index,
                Vec3d origin,
                Vec3d target,
                double dy,
                double length,
                double opaqueThreshold
        ) {
            this.index = index;
            this.origin = origin;
            this.target = target;
            this.dy = dy;
            this.length = length;
            this.opaqueThreshold = opaqueThreshold;
            this.originalCellX = (int) Math.floor(origin.x() / (SUBCELL_SIZE * 2.0));
            this.originalCellY = (int) Math.floor(origin.y() / (SUBCELL_SIZE * 2.0));
            this.originalCellZ = (int) Math.floor(origin.z() / (SUBCELL_SIZE * 2.0));
            this.hitDistance = Double.POSITIVE_INFINITY;
            this.hitSubX = 0;
            this.hitSubY = 0;
            this.hitSubZ = 0;
        }

        void release() {
            this.index = null;
            this.origin = null;
            this.target = null;
        }

        private boolean visitTile1024(int tileX, int tileY, int tileZ, double ignoredTEnter) {
            Short tileMax = index.tileMax1024.get(tileKey(tileX, tileZ));
            if (tileMax == null
                    || !intersectTile(origin, target, tileX, tileY, tileZ, TILE_SIZE_1024, tile1024Range)
                    || rayPassesAbove(origin, dy, tile1024Range[0], tile1024Range[1], tileMax)) {
                return false;
            }
            return OcclusionMath.traverseGrid(
                    origin, target, TILE_SIZE_512, tile1024Range[0], tile1024Range[1], tile512Visitor
            );
        }

        private boolean visitTile512(int tileX, int tileY, int tileZ, double ignoredTEnter) {
            FlatHeightFieldRegion region = index.heightField.regionAt(tileX, tileZ);
            if (region == null || region.maxSubcellY() == FlatHeightField.NO_TERRAIN
                    || !intersectTile(origin, target, tileX, tileY, tileZ, TILE_SIZE_512, tile512Range)
                    || rayPassesAbove(origin, dy, tile512Range[0], tile512Range[1], region.maxSubcellY())) {
                return false;
            }
            return OcclusionMath.traverseGrid(
                    origin, target, TILE_SIZE_64, tile512Range[0], tile512Range[1], tile64Visitor
            );
        }

        private boolean visitTile64(int tileX, int tileY, int tileZ, double ignoredTEnter) {
            int regionX = Math.floorDiv(tileX, FlatHeightFieldRegion.TILE64_PER_SIDE);
            int regionZ = Math.floorDiv(tileZ, FlatHeightFieldRegion.TILE64_PER_SIDE);
            FlatHeightFieldRegion region = index.heightField.regionAt(regionX, regionZ);
            if (region == null) {
                return false;
            }
            int localTileX = tileX - regionX * FlatHeightFieldRegion.TILE64_PER_SIDE;
            int localTileZ = tileZ - regionZ * FlatHeightFieldRegion.TILE64_PER_SIDE;
            short tileMax = region.tileMax64At(localTileX, localTileZ);
            if (tileMax == FlatHeightField.NO_TERRAIN
                    || !intersectTile(origin, target, tileX, tileY, tileZ, TILE_SIZE_64, tile64Range)) {
                return false;
            }
            double tileStart = tile64Range[0];
            double tileEnd = tile64Range[1];
            if (rayPassesAbove(origin, dy, tileStart, tileEnd, tileMax)) {
                return false;
            }
            return OcclusionMath.traverseGrid(
                    origin, target, TILE_SIZE_16, tileStart, tileEnd, tile16Visitor
            );
        }

        private boolean visitTile16(int tileX, int tileY, int tileZ, double ignoredTEnter) {
            int regionX = Math.floorDiv(tileX, FlatHeightFieldRegion.TILE16_PER_SIDE);
            int regionZ = Math.floorDiv(tileZ, FlatHeightFieldRegion.TILE16_PER_SIDE);
            FlatHeightFieldRegion region = index.heightField.regionAt(regionX, regionZ);
            if (region == null) {
                return false;
            }
            int localTileX = tileX - regionX * FlatHeightFieldRegion.TILE16_PER_SIDE;
            int localTileZ = tileZ - regionZ * FlatHeightFieldRegion.TILE16_PER_SIDE;
            short tileMax = region.tileMax16At(localTileX, localTileZ);
            if (tileMax == FlatHeightField.NO_TERRAIN
                    || !intersectTile(origin, target, tileX, tileY, tileZ, TILE_SIZE_16, tile16Range)) {
                return false;
            }
            double tileStart = tile16Range[0];
            double tileEnd = tile16Range[1];
            if (rayPassesAbove(origin, dy, tileStart, tileEnd, tileMax)) {
                return false;
            }
            return OcclusionMath.traverseGrid(
                    origin, target, SUBCELL_SIZE, tileStart, tileEnd, subcellVisitor
            );
        }

        private boolean visitSubcell(int subX, int subY, int subZ, double tSubEnter) {
            if (originalCellX == Math.floorDiv(subX, 2)
                    && originalCellY == Math.floorDiv(subY, 2)
                    && originalCellZ == Math.floorDiv(subZ, 2)) {
                return false;
            }
            FlatHeightField heightField = index.heightField;
            int columnHandle = heightField.colIndex(subX, subZ);
            if (columnHandle < 0) {
                return false;
            }

            boolean occupied;
            if (heightField.hasExactSubcells()) {
                occupied = heightField.exactOpaqueRatio(columnHandle, subY) >= opaqueThreshold;
            } else {
                short terrainMin = heightField.terrainYMinAt(columnHandle);
                short terrainMax = heightField.terrainYMaxAt(columnHandle);
                short overhangMin = heightField.overhangMinAt(columnHandle);
                short overhangMax = heightField.overhangMaxAt(columnHandle);
                boolean hitTerrain = terrainMin != FlatHeightField.NO_TERRAIN
                        && terrainMax != FlatHeightField.NO_TERRAIN
                        && terrainMin <= subY && subY <= terrainMax
                        && heightField.opaqueRatio(columnHandle, false) >= opaqueThreshold;
                boolean hitOverhang = overhangMin != FlatHeightField.NO_OVERHANG_MIN
                        && overhangMax != FlatHeightField.NO_OVERHANG_MAX
                        && overhangMin <= subY && subY <= overhangMax
                        && heightField.opaqueRatio(columnHandle, true) >= opaqueThreshold;
                occupied = hitTerrain || hitOverhang;
            }
            if (!occupied) {
                return false;
            }

            double distance = tSubEnter * length;
            if (distance <= OcclusionMath.EPSILON) {
                return false;
            }
            hitDistance = distance;
            hitSubX = subX;
            hitSubY = subY;
            hitSubZ = subZ;
            return true;
        }
    }
}
