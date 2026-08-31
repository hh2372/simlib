package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.propagation.OcclusionHit;
import com.verr1.simlib.core.propagation.OcclusionMath;
import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Regression tests against the exact 2m subcells expanded by the web terrain renderer. */
class HybridTerrainRenderedCellParityTest {
    @Test
    void rayAlongRenderedSubcellFaceStillHitsTheClosedCell() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(cell(0, 0x01, LodTerrainCell.Type.SOLID, 1.0f, 0, 3)));

        assertTrue(index.hitSegment(
                new Vec3d(2.0, 1.0, -2.0),
                new Vec3d(2.0, 1.0, 4.0),
                0.5
        ).blocked());
    }

    @Test
    void rayAlongRenderedSubcellEdgeStillHitsTheClosedCell() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(cell(0, 0x01, LodTerrainCell.Type.SOLID, 1.0f, 0, 3)));

        assertTrue(index.hitSegment(
                new Vec3d(2.0, 2.0, -2.0),
                new Vec3d(2.0, 2.0, 4.0),
                0.5
        ).blocked());
    }

    @Test
    void thirdVerticalIslandDoesNotFillRenderedAirGap() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(
                cell(0, 0x01, LodTerrainCell.Type.SOLID, 1.0f, 0, 3),
                cell(2, 0x01, LodTerrainCell.Type.SOLID, 1.0f, 8, 11),
                cell(4, 0x01, LodTerrainCell.Type.SOLID, 1.0f, 16, 19)
        ));

        assertFalse(index.hitSegment(
                new Vec3d(-2.0, 13.0, 1.0),
                new Vec3d(6.0, 13.0, 1.0),
                0.5
        ).blocked());
        assertTrue(index.hitSegment(
                new Vec3d(-2.0, 17.0, 1.0),
                new Vec3d(6.0, 17.0, 1.0),
                0.5
        ).blocked());
    }

    @Test
    void canopyCollisionUsesTheSameSubcellMaskPositionAsTheRenderer() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(
                cell(0, 0x01, LodTerrainCell.Type.CANOPY, 1.0f, 30, 35)
        ));

        assertTrue(index.hitSegment(
                new Vec3d(-2.0, 1.0, 1.0),
                new Vec3d(6.0, 1.0, 1.0),
                0.5
        ).blocked());
        assertFalse(index.hitSegment(
                new Vec3d(-2.0, 31.0, 1.0),
                new Vec3d(6.0, 31.0, 1.0),
                0.5
        ).blocked());
    }

    @Test
    void denseFaceAndEdgeRaysMatchEveryRenderedSubcellMask() {
        double[] samples = {0.0, 1.0, 2.0, 3.0, 4.0};
        for (int mask = 1; mask <= 0xff; mask++) {
            HybridTerrainIndex index = HybridTerrainIndex.build(List.of(
                    cell(0, mask, LodTerrainCell.Type.SOLID, 1.0f, 0, 3)
            ));
            for (double first : samples) {
                for (double second : samples) {
                    assertParity(mask, index, new Vec3d(-2.0, first, second), new Vec3d(6.0, first, second));
                    assertParity(mask, index, new Vec3d(6.0, first, second), new Vec3d(-2.0, first, second));
                    assertParity(mask, index, new Vec3d(first, -2.0, second), new Vec3d(first, 6.0, second));
                    assertParity(mask, index, new Vec3d(first, 6.0, second), new Vec3d(first, -2.0, second));
                    assertParity(mask, index, new Vec3d(first, second, -2.0), new Vec3d(first, second, 6.0));
                    assertParity(mask, index, new Vec3d(first, second, 6.0), new Vec3d(first, second, -2.0));
                }
            }
        }
    }

    private static void assertParity(int mask, HybridTerrainIndex index, Vec3d origin, Vec3d target) {
        double expectedDistance = renderedHitDistance(mask, origin, target);
        OcclusionHit actual = index.hitSegment(origin, target, 0.5);
        String context = "mask=0x" + Integer.toHexString(mask) + " origin=" + origin + " target=" + target;
        assertEquals(Double.isFinite(expectedDistance), actual.blocked(), context);
        if (Double.isFinite(expectedDistance)) {
            assertEquals(expectedDistance, actual.hitDistance(), 1.0e-8, context);
        }
    }

    private static double renderedHitDistance(int mask, Vec3d origin, Vec3d target) {
        double length = OcclusionMath.length(origin, target);
        double nearest = Double.POSITIVE_INFINITY;
        for (int sx = 0; sx < 2; sx++) {
            for (int sy = 0; sy < 2; sy++) {
                for (int sz = 0; sz < 2; sz++) {
                    int bit = sx | (sy << 1) | (sz << 2);
                    if ((mask & (1 << bit)) == 0) {
                        continue;
                    }
                    double t = OcclusionMath.intersectSegmentAabbTMin(
                            origin, target,
                            sx * 2.0, sy * 2.0, sz * 2.0,
                            sx * 2.0 + 2.0, sy * 2.0 + 2.0, sz * 2.0 + 2.0
                    );
                    if (Double.isFinite(t) && t * length > OcclusionMath.EPSILON) {
                        nearest = Math.min(nearest, t * length);
                    }
                }
            }
        }
        return nearest;
    }

    private static LodTerrainCell cell(
            int cellY,
            int mask,
            LodTerrainCell.Type type,
            float opaqueRatio,
            int surfaceYMin,
            int surfaceYMax
    ) {
        return new LodTerrainCell(
                0, 0, 0, cellY, 0,
                type,
                opaqueRatio,
                opaqueRatio,
                opaqueRatio,
                surfaceYMin,
                surfaceYMax,
                1.0f,
                mask
        );
    }
}
