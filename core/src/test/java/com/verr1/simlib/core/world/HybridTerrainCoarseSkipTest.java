package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.DynamicOcclusionIndex;
import com.verr1.simlib.core.propagation.GeometryPropagationService;
import com.verr1.simlib.core.propagation.OccluderType;
import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.propagation.OcclusionMath;
import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class HybridTerrainCoarseSkipTest {
    @Test
    void coarseBoundariesAndNegativeCoordinatesMatchRenderedSubcells() {
        int[] boundaries = {-2048, -1024, -512, 0, 512, 1024, 2048};
        for (int boundary : boundaries) {
            for (int offset : new int[]{-4, 0}) {
                LodTerrainCell cell = cell(boundary + offset, boundary + offset, boundary + offset, 0xff);
                HybridTerrainIndex index = HybridTerrainIndex.build(List.of(cell));
                for (int axis = 0; axis < 3; axis++) {
                    for (double edge : new double[]{0.0, 1.0, 2.0, 4.0}) {
                        double[] point = {boundary + offset + edge, boundary + offset + edge, boundary + offset + edge};
                        double[] from = point.clone();
                        double[] to = point.clone();
                        from[axis] -= 2400.0;
                        to[axis] += 2400.0;
                        assertRenderedParity(List.of(cell), index, vec(from), vec(to));
                        assertRenderedParity(List.of(cell), index, vec(to), vec(from));
                    }
                }
            }
        }
    }

    @Test
    void sparseLongRaysAndPartialMasksMatchIndependentGeometry() {
        Random random = new Random(5121024L);
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            cells.add(cell((random.nextInt(2048) - 1024) * 4,
                    (random.nextInt(600) - 300) * 4,
                    (random.nextInt(2048) - 1024) * 4, 1 + random.nextInt(255)));
        }
        HybridTerrainIndex index = HybridTerrainIndex.build(cells);
        for (int i = 0; i < 1200; i++) {
            LodTerrainCell cell = cells.get(i % cells.size());
            Vec3d target = new Vec3d(cell.chunkX() * 16 + cell.localCellX() * 4 + random.nextDouble() * 4,
                    cell.cellY() * 4 + random.nextDouble() * 4,
                    cell.chunkZ() * 16 + cell.localCellZ() * 4 + random.nextDouble() * 4);
            Vec3d origin = new Vec3d(target.x() + random.nextDouble() * 10000 - 5000,
                    target.y() + random.nextDouble() * 8000 - 4000,
                    target.z() + random.nextDouble() * 10000 - 5000);
            assertRenderedParity(cells, index, origin, target);
            assertRenderedParity(cells, index, target, origin);
        }
    }

    @Test
    void descendingRayDoesNotSkipTerrainLaterInTheSameCoarseCube() {
        List<LodTerrainCell> cells = List.of(cell(508, 0, 0, 0xff), cell(1024, 512, 0, 0xff));
        HybridTerrainIndex index = HybridTerrainIndex.build(cells);
        assertRenderedParity(cells, index, new Vec3d(0, 511, 1), new Vec3d(510, 1, 1));
        assertRenderedParity(cells, index, new Vec3d(2048, 1537, 1), new Vec3d(1025, 513, 1));
    }

    @Test
    void overhangsAndHighTerrainRemainVisibleBelowTheirCoarseMaximum() {
        List<LodTerrainCell> cells = List.of(cell(0, -64, 0, 0xff), cell(0, 1536, 0, 0x80),
                cell(516, 0, 0, 0xff));
        HybridTerrainIndex index = HybridTerrainIndex.build(cells);
        assertRenderedParity(cells, index, new Vec3d(-2000, 1539, 3), new Vec3d(2000, 1539, 3));
        assertRenderedParity(cells, index, new Vec3d(-2000, 1025, 1), new Vec3d(2000, 1025, 1));
        assertRenderedParity(cells, index, new Vec3d(-2000, -63, 1), new Vec3d(2000, -63, 1));
    }

    @Test
    void updatedRegionRebuildsCoarseMaximaWithoutChangingOldSnapshot() {
        FlatHeightField oldField = FlatHeightField.build(List.of(cell(0, 0, 0, 0xff)));
        HybridTerrainIndex oldIndex = HybridTerrainIndex.buildFromField(oldField);
        var regions = oldField.regionSnapshot();
        regions.put(0L, FlatHeightFieldRegion.build(0, 0, List.of(cell(0, 1024, 0, 0xff))));
        HybridTerrainIndex updated = HybridTerrainIndex.buildFromField(oldField.withRegions(regions));
        Vec3d origin = new Vec3d(-100, 1025, 1);
        Vec3d target = new Vec3d(100, 1025, 1);
        assertFalse(oldIndex.hitSegment(origin, target, 0.5).blocked());
        assertTrue(updated.hitSegment(origin, target, 0.5).blocked());
        regions.clear();
        assertFalse(HybridTerrainIndex.buildFromField(oldField.withRegions(regions))
                .hitSegment(origin, target, 0.5).blocked());
        assertTrue(updated.hitSegment(origin, target, 0.5).blocked());
    }

    @Test
    void skippingSkyTerrainStillChecksAirborneEntity() {
        HybridTerrainIndex terrain = HybridTerrainIndex.build(List.of(cell(0, 0, 0, 0xff)));
        PhysicalCubeEntity aircraft = new PhysicalCubeEntity("aircraft", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-2, -2, -2), new Vec3d(2, 2, 2)),
                BodyTransformSnapshot.identity(new Vec3d(256, 1200, 1)), SixFaceSignalTexture.blank(1));
        GeometryPropagationService service = new GeometryPropagationService(
                terrain, DynamicOcclusionIndex.build(List.of(aircraft)), 1, 1, 1);
        Vec3d origin = new Vec3d(0, 1200, 1);
        Vec3d target = new Vec3d(4800, 1200, 1);
        assertFalse(terrain.hitSegment(origin, target, 0.5).blocked());
        OcclusionHit hit = service.traceFirstOcclusion(new PropagationRay("sky", origin, target, null));
        assertEquals(OccluderType.PHYSICAL_ENTITY, hit.occluderType());
        assertEquals("aircraft", hit.occluderId());
        assertEquals(254.0, hit.hitDistance(), 1.0e-8);
    }

    private static Vec3d vec(double[] point) {
        return new Vec3d(point[0], point[1], point[2]);
    }

    private static LodTerrainCell cell(int x, int y, int z, int mask) {
        return new LodTerrainCell(Math.floorDiv(x, 16), Math.floorDiv(z, 16),
                Math.floorMod(x, 16) / 4, Math.floorDiv(y, 4), Math.floorMod(z, 16) / 4,
                LodTerrainCell.Type.SOLID, 1, 1, 1, y, y + 3, 1, mask);
    }

    // Brute-force rendered 2m boxes, independent of all height pyramids and grid traversal.
    private static void assertRenderedParity(List<LodTerrainCell> cells, HybridTerrainIndex index,
                                             Vec3d origin, Vec3d target) {
        double length = OcclusionMath.length(origin, target);
        double expected = Double.POSITIVE_INFINITY;
        for (LodTerrainCell cell : cells) {
            int x = cell.chunkX() * 16 + cell.localCellX() * 4;
            int y = cell.cellY() * 4;
            int z = cell.chunkZ() * 16 + cell.localCellZ() * 4;
            if ((int) Math.floor(origin.x() / 4) == x / 4
                    && (int) Math.floor(origin.y() / 4) == y / 4
                    && (int) Math.floor(origin.z() / 4) == z / 4) {
                continue;
            }
            for (int bit = 0; bit < 8; bit++) {
                if ((cell.subcellMask() & (1 << bit)) == 0) continue;
                int sx = x + (bit & 1) * 2;
                int sy = y + ((bit >> 1) & 1) * 2;
                int sz = z + ((bit >> 2) & 1) * 2;
                double t = OcclusionMath.intersectSegmentAabbTMin(origin, target, sx, sy, sz, sx + 2, sy + 2, sz + 2);
                if (Double.isFinite(t) && t * length > OcclusionMath.EPSILON) {
                    expected = Math.min(expected, t * length);
                }
            }
        }
        OcclusionHit actual = index.hitSegment(origin, target, 0.5);
        String context = "origin=" + origin + " target=" + target;
        assertEquals(Double.isFinite(expected), actual.blocked(), context);
        if (Double.isFinite(expected)) assertEquals(expected, actual.hitDistance(), 1.0e-7, context);
    }
}
