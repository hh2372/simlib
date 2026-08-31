package com.verr1.simlib.core.world;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Encodes a terrain mesh into SLMB (SimLib Mesh Binary) format.
 *
 * <pre>
 * SLMB format:
 *   Header: 4B magic 'SLMB' + 2B version + 2B reserved + 8B terrainVersion
 *   Body:   consecutive float vertices, 6 floats per vertex (3 position + 3 color)
 *
 *   Each face = 6 vertices (quad as 2 triangles) = 6 × 24 = 144 bytes.
 *
 *   Total: 16 bytes header + N × 24 bytes vertices.
 * </pre>
 */
public final class SlmbEncoder {

    /** SLMB format magic bytes. */
    private static final byte[] MAGIC = {'S', 'L', 'M', 'B'};

    /** Current format version. */
    private static final short VERSION = 1;

    /** Bytes per vertex (3 float position + 3 float color = 24 bytes). */
    private static final int BYTES_PER_VERTEX = 6 * Float.BYTES;

    private SlmbEncoder() {
    }

    /**
     * Encode a mesh (float[] vertices) to SLMB binary.
     *
     * @param vertices       float[] vertex array (6 floats per vertex: x,y,z, r,g,b)
     * @param terrainVersion terrain version for cache invalidation
     * @return SLMB-encoded byte array
     */
    public static byte[] encode(float[] vertices, long terrainVersion) {
        if (vertices == null) {
            vertices = new float[0];
        }
        int vertexCount = vertices.length / 6;
        int headerSize = 16;
        int bodySize = vertexCount * BYTES_PER_VERTEX;
        byte[] result = new byte[headerSize + bodySize];

        ByteBuffer buf = ByteBuffer.wrap(result).order(ByteOrder.BIG_ENDIAN);

        // Header
        buf.put(MAGIC);
        buf.putShort(VERSION);
        buf.putShort((short) 0); // reserved
        buf.putLong(terrainVersion);

        // Body: vertices in little-endian (GPU native)
        ByteBuffer body = buf.slice().order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < vertices.length; i++) {
            body.putFloat(vertices[i]);
        }

        return result;
    }

}
