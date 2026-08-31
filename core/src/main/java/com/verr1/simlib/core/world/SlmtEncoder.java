package com.verr1.simlib.core.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Encoder for the compact, indexed SLMT (SimLib Mesh Tile) wire format. */
public final class SlmtEncoder {
    public static final int HEADER_BYTES = 64;
    public static final int VERTEX_STRIDE = 12;
    public static final int VERSION = 1;

    private SlmtEncoder() {
    }

    /**
     * <pre>
     *  0  char[4] "SLMT"       32 float originX
     *  4  u16 version           36 float originZ
     *  6  u16 headerBytes       40 float positionScale
     *  8  i64 terrainVersion    44 float minY
     * 16  i64 contentVersion    48 float maxY
     * 24  i32 tileX             52 u32 vertexCount
     * 28  i32 tileZ             56 u32 indexCount
     *                            60 u16 tileChunks, u16 lodStep
     *
     * Vertices: i16 x,y,z + u8 r,g,b,a + u16 padding (12 bytes)
     * Indices:  u32, six per greedy quad
     * </pre>
     */
    public static byte[] encode(TerrainTileMesh mesh) {
        int vertexBytes = Math.multiplyExact(mesh.vertexCount(), VERTEX_STRIDE);
        int indexBytes = Math.multiplyExact(mesh.indexCount(), Integer.BYTES);
        byte[] result = new byte[Math.addExact(HEADER_BYTES, Math.addExact(vertexBytes, indexBytes))];
        ByteBuffer header = ByteBuffer.wrap(result).order(ByteOrder.BIG_ENDIAN);
        header.put((byte) 'S').put((byte) 'L').put((byte) 'M').put((byte) 'T');
        header.putShort((short) VERSION);
        header.putShort((short) HEADER_BYTES);
        header.putLong(mesh.terrainVersion());
        header.putLong(mesh.contentVersion());
        header.putInt(mesh.tileX());
        header.putInt(mesh.tileZ());
        header.putFloat(mesh.originX());
        header.putFloat(mesh.originZ());
        header.putFloat(TerrainTileMesh.POSITION_SCALE);
        header.putFloat(mesh.minY());
        header.putFloat(mesh.maxY());
        header.putInt(mesh.vertexCount());
        header.putInt(mesh.indexCount());
        header.putShort((short) mesh.tileChunks());
        header.putShort((short) mesh.lodStep());

        ByteBuffer body = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
        body.position(HEADER_BYTES);
        short[] positions = mesh.positions();
        byte[] colors = mesh.colors();
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            int positionOffset = vertex * 3;
            int colorOffset = vertex * 4;
            body.putShort(positions[positionOffset]);
            body.putShort(positions[positionOffset + 1]);
            body.putShort(positions[positionOffset + 2]);
            body.put(colors[colorOffset]);
            body.put(colors[colorOffset + 1]);
            body.put(colors[colorOffset + 2]);
            body.put(colors[colorOffset + 3]);
            body.putShort((short) 0);
        }
        for (int index : mesh.indices()) {
            body.putInt(index);
        }
        return result;
    }
}
