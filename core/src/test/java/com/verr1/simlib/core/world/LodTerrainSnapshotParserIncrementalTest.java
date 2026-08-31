package com.verr1.simlib.core.world;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class LodTerrainSnapshotParserIncrementalTest {

    @Test
    void singlePlacedBlockSurvivesFourMeterCellCompression() {
        byte[] materials = new byte[LodTerrainSnapshot.SECTION_VOLUME];
        materials[LodTerrainSnapshot.blockIndex(0, 0, 0)] =
                LodTerrainSnapshot.materialCode(LodTerrainSnapshot.BlockMaterial.SOLID);

        LodTerrainCell cell = LodTerrainSnapshotParser.parseCell(new LodTerrainSnapshot.Cell(
                "incremental", 0, 0, 0, 0, 0,
                0, 16, List.of(new LodTerrainSnapshot.Section(0, materials))
        ));

        assertEquals(LodTerrainCell.Type.PARTIAL, cell.type());
        assertNotEquals(0, cell.subcellMask(),
                "one placed block must remain in the exact 2m occupancy mask");
        assertEquals(1.0f / 16.0f, cell.surfaceCoverage(), 1.0e-6f);
    }

    @Test
    void genuinelyEmptyCellStillCompressesToEmpty() {
        LodTerrainCell cell = LodTerrainSnapshotParser.parseCell(new LodTerrainSnapshot.Cell(
                "incremental", 0, 0, 0, 0, 0,
                0, 16, List.of()
        ));

        assertEquals(LodTerrainCell.Type.EMPTY, cell.type());
        assertEquals(0, cell.subcellMask());
    }
}
