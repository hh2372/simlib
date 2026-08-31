package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.world.HybridTerrainIndex;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridTerrainIndexGapTest {
    @Test
    void separatedUpperTerrainDoesNotFillLargeAirGap() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(
                cell(0, LodTerrainCell.Type.SOLID, 1.0f),
                cell(10, LodTerrainCell.Type.SOLID, 1.0f)
        ));

        assertFalse(index.hitSegment(
                new Vec3d(-2.0, 20.0, 1.0),
                new Vec3d(6.0, 20.0, 1.0),
                0.5
        ).blocked());
        assertTrue(index.hitSegment(
                new Vec3d(-2.0, 41.0, 1.0),
                new Vec3d(6.0, 41.0, 1.0),
                0.5
        ).blocked());
    }

    @Test
    void occupiedPartialSubcellBlocksEvenWhenWholeCellAverageIsBelowThreshold() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(
                cell(0, LodTerrainCell.Type.PARTIAL, 0.1f)
        ));

        assertTrue(index.hitSegment(
                new Vec3d(-2.0, 1.0, 1.0),
                new Vec3d(6.0, 1.0, 1.0),
                0.5
        ).blocked());
    }

    @Test
    void separatedIntervalsKeepIndependentOpacity() {
        HybridTerrainIndex index = HybridTerrainIndex.build(List.of(
                cell(0, LodTerrainCell.Type.CANOPY, 0.25f),
                cell(10, LodTerrainCell.Type.SOLID, 1.0f)
        ));

        assertFalse(index.hitSegment(
                new Vec3d(-2.0, 1.0, 1.0),
                new Vec3d(6.0, 1.0, 1.0),
                0.5
        ).blocked());
        assertTrue(index.hitSegment(
                new Vec3d(-2.0, 41.0, 1.0),
                new Vec3d(6.0, 41.0, 1.0),
                0.5
        ).blocked());
    }

    private static LodTerrainCell cell(int cellY, LodTerrainCell.Type type, float opaqueRatio) {
        int minY = cellY * LodTerrainChunk.DEFAULT_CELL_SIZE;
        return new LodTerrainCell(
                0,
                0,
                0,
                cellY,
                0,
                type,
                opaqueRatio,
                opaqueRatio,
                opaqueRatio,
                minY,
                minY + LodTerrainChunk.DEFAULT_CELL_SIZE - 1,
                1.0f,
                0xff
        );
    }
}
