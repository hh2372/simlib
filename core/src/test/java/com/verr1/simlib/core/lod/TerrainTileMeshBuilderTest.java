package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import com.verr1.simlib.core.world.SlmtEncoder;
import com.verr1.simlib.core.world.TerrainTileMesh;
import com.verr1.simlib.core.world.TerrainTileMeshBuilder;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainTileMeshBuilderTest {
    @Test
    void greedyMergesAFullCellIntoSixQuads() {
        TerrainTileMesh mesh = TerrainTileMeshBuilder.build(
                List.of(chunk(0, 0, cell(0, 0, 0, 0xff))),
                0, 0, 1, 1, 7L, 11L);

        assertEquals(6, mesh.faceCount());
        assertEquals(24, mesh.vertexCount());
        assertEquals(36, mesh.indexCount());
        assertEquals(0.0f, mesh.minY());
        assertEquals(4.0f, mesh.maxY());
    }

    @Test
    void lodDownsamplingActuallyReducesDisconnectedGeometry() {
        LodTerrainChunk diagonal = chunk(0, 0, cell(0, 0, 0, 0x81));

        TerrainTileMesh fine = TerrainTileMeshBuilder.build(
                List.of(diagonal), 0, 0, 1, 1, 1L, 1L);
        TerrainTileMesh coarse = TerrainTileMeshBuilder.build(
                List.of(diagonal), 0, 0, 1, 2, 1L, 1L);

        assertEquals(12, fine.faceCount());
        assertEquals(6, coarse.faceCount());
        assertTrue(coarse.indexCount() < fine.indexCount());
    }

    @Test
    void haloChunksCullBordersButNeverEmitOutsideTheTile() {
        LodTerrainChunk target = chunk(0, 0, cell(0, 0, 0, 0xff));
        LodTerrainChunk unrelatedHalo = chunk(-1, 0, cell(-1, 0, 0, 0xff));

        TerrainTileMesh targetOnly = TerrainTileMeshBuilder.build(
                List.of(target), 0, 0, 1, 1, 1L, 1L);
        TerrainTileMesh withHalo = TerrainTileMeshBuilder.build(
                List.of(target, unrelatedHalo), 0, 0, 1, 1, 1L, 1L);

        assertEquals(targetOnly.faceCount(), withHalo.faceCount());
        for (int vertex = 0; vertex < withHalo.vertexCount(); vertex++) {
            int x = withHalo.positions()[vertex * 3];
            int z = withHalo.positions()[vertex * 3 + 2];
            assertTrue(x >= 0 && x <= 8, "halo X leaked into target mesh");
            assertTrue(z >= 0 && z <= 8, "halo Z leaked into target mesh");
        }
    }

    @Test
    void negativeChunksUseTileLocalCoordinates() {
        TerrainTileMesh mesh = TerrainTileMeshBuilder.build(
                List.of(chunk(-1, -1, cell(-1, -1, 3, 0xff))),
                -1, -1, 1, 1, 1L, 1L);

        assertEquals(-16.0f, mesh.originX());
        assertEquals(-16.0f, mesh.originZ());
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            assertTrue(mesh.positions()[vertex * 3] >= 0);
            assertTrue(mesh.positions()[vertex * 3 + 2] >= 0);
        }
    }

    @Test
    void slmtHeaderAndBodyLengthsMatch() {
        TerrainTileMesh mesh = TerrainTileMeshBuilder.build(
                List.of(chunk(0, 0, cell(0, 0, 0, 0xff))),
                0, 0, 1, 1, 17L, 23L);
        byte[] encoded = SlmtEncoder.encode(mesh);
        ByteBuffer header = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);

        assertEquals('S', header.get(0));
        assertEquals('L', header.get(1));
        assertEquals('M', header.get(2));
        assertEquals('T', header.get(3));
        assertEquals(SlmtEncoder.VERSION, Short.toUnsignedInt(header.getShort(4)));
        assertEquals(SlmtEncoder.HEADER_BYTES, Short.toUnsignedInt(header.getShort(6)));
        assertEquals(17L, header.getLong(8));
        assertEquals(23L, header.getLong(16));
        assertEquals(mesh.vertexCount(), header.getInt(52));
        assertEquals(mesh.indexCount(), header.getInt(56));
        assertEquals(
                SlmtEncoder.HEADER_BYTES
                        + mesh.vertexCount() * SlmtEncoder.VERTEX_STRIDE
                        + mesh.indexCount() * Integer.BYTES,
                encoded.length
        );
    }

    @Test
    void fluidCellsRenderBlueWaterTiles() {
        LodTerrainCell water = new LodTerrainCell(
                0, 0, 0, 15, 0,
                LodTerrainCell.Type.FLUID,
                0.0f, 0.0f, 1.0f,
                60, 63, 1.0f, 0xff,
                com.verr1.simlib.core.sensor.SensorMaterialProfile.WATER_ID
        );
        TerrainTileMesh mesh = TerrainTileMeshBuilder.build(
                List.of(chunk(0, 0, water)),
                0, 0, 1, 1, 1L, 1L);

        assertEquals(6, mesh.faceCount());
        assertTrue(mesh.vertexCount() > 0);
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            int offset = vertex * 4;
            int red = Byte.toUnsignedInt(mesh.colors()[offset]);
            int green = Byte.toUnsignedInt(mesh.colors()[offset + 1]);
            int blue = Byte.toUnsignedInt(mesh.colors()[offset + 2]);
            int alpha = Byte.toUnsignedInt(mesh.colors()[offset + 3]);
            assertTrue(blue > red && blue > green,
                    "water tile vertex must be blue-dominant: " + red + "," + green + "," + blue);
            assertEquals(255, alpha);
        }
    }

    private static LodTerrainChunk chunk(int chunkX, int chunkZ, LodTerrainCell... cells) {
        return new LodTerrainChunk("main", chunkX, chunkZ, 4, 0L, List.of(cells));
    }

    private static LodTerrainCell cell(int chunkX, int chunkZ, int localX, int mask) {
        return new LodTerrainCell(
                chunkX,
                chunkZ,
                localX,
                0,
                0,
                LodTerrainCell.Type.SOLID,
                1.0f,
                1.0f,
                1.0f,
                0,
                4,
                1.0f,
                mask
        );
    }
}
