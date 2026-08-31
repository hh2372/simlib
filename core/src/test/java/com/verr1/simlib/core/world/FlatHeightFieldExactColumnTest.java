package com.verr1.simlib.core.world;

import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FlatHeightFieldExactColumnTest {
    @Test
    void exactLookupPreservesSparseUnorderedVerticalIslandsAtNegativeCoordinates() {
        FlatHeightField field = FlatHeightField.build(List.of(
                cell(4, 0.25f, SensorMaterialProfile.VEGETATION_ID),
                cell(2, 0.90f, SensorMaterialProfile.METAL_ID),
                cell(0, 0.50f, SensorMaterialProfile.ROCK_ID),
                cell(2, 0.75f, SensorMaterialProfile.SOIL_ID)
        ));

        assertEquals(0.50f, field.exactOpaqueRatio(-10, 0, -6), 1.0f / 255.0f);
        assertEquals(0.90f, field.exactOpaqueRatio(-10, 4, -6), 1.0f / 255.0f);
        assertEquals(0.25f, field.exactOpaqueRatio(-10, 8, -6), 1.0f / 255.0f);

        assertEquals(0.0f, field.exactOpaqueRatio(-10, 1, -6));
        assertEquals(0.0f, field.exactOpaqueRatio(-10, 6, -6));
        assertEquals(0.0f, field.exactOpaqueRatio(-9, 4, -6));
        assertEquals(0.0f, field.exactOpaqueRatio(-10, 4, -5));

        assertEquals(
                SensorMaterialProfile.METAL_ID,
                field.materialIdAt(-19.0, 9.0, -11.0)
        );
    }

    private static LodTerrainCell cell(int cellY, float opacity, String materialId) {
        int baseY = cellY * LodTerrainChunk.DEFAULT_CELL_SIZE;
        return new LodTerrainCell(
                -2, -1, 3, cellY, 1,
                LodTerrainCell.Type.CANOPY,
                opacity,
                opacity,
                opacity,
                baseY,
                baseY + LodTerrainChunk.DEFAULT_CELL_SIZE - 1,
                1.0f,
                0x01,
                materialId
        );
    }
}
