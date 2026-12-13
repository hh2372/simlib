package com.verr1.simlib.core.world;

import com.github.luben.zstd.Zstd;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** SLOR3 payload. Group like planes across sections for long runs of identical words. */
public final class TerrainCodec {
    private TerrainCodec() {}

    public static byte[] encode(TerrainChunkData data, int level) {
        int mixed = 0;
        for (var section : data.sections) if (section.uniform() < 0) mixed++;
        var out = ByteBuffer.allocate(6 + data.sections.length + mixed*1536);
        out.putInt(data.base).putShort((short)data.sections.length);
        for (var section : data.sections) out.put((byte)section.uniform());
        for (int plane = 0; plane < 3; plane++)
            for (var section : data.sections) if (section.uniform() < 0)
                for (int i = 0; i < 64; i++) out.putLong(section.planeWord(64*plane+i));
        byte[] raw = out.array();
        byte[] compressed = Zstd.compress(raw, level);
        boolean use = compressed.length < raw.length;
        byte[] payload = use ? compressed : raw;
        return ByteBuffer.allocate(4+payload.length).putInt(use ? raw.length : 0).put(payload).array();
    }

    public static TerrainChunkData decode(byte[] payload) {
        int size = ByteBuffer.wrap(payload).getInt();
        if (size < 0 || size > 1024*1537+6) throw new IllegalArgumentException("payload size");
        byte[] raw = Arrays.copyOfRange(payload,4,payload.length);
        if (size != 0) raw = Zstd.decompress(raw,size);
        var buf = ByteBuffer.wrap(raw);
        int base = buf.getInt(), n = Short.toUnsignedInt(buf.getShort());
        if (n < 1 || n > 1024) throw new IllegalArgumentException("section count");
        TerrainSection[] sections = new TerrainSection[n];
        long[][] mixed = new long[n][];
        for (int i = 0; i < n; i++) {
            int type = buf.get();
            if (type == -1) mixed[i] = new long[192];
            else if (type >= 0 && type <= 4) sections[i] = TerrainSection.constant(type);
            else throw new IllegalArgumentException("section type");
        }
        for (int plane = 0; plane < 3; plane++)
            for (long[] words : mixed) if (words != null)
                for (int j = 0; j < 64; j++) words[64*plane+j] = buf.getLong();
        if (buf.hasRemaining()) throw new IllegalArgumentException("trailing data");
        for (int i = 0; i < n; i++) if (mixed[i] != null) sections[i] = new TerrainSection(mixed[i]);
        return new TerrainChunkData(base,sections);
    }
}
