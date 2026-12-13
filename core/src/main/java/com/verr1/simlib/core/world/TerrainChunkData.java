package com.verr1.simlib.core.world;

/** Coordinates belong to the directory, not the compressed payload. */
public final class TerrainChunkData {
    final int base;
    final TerrainSection[] sections;
    final int minY, maxY, bricks;
    final long bytes;

    TerrainChunkData(int base, TerrainSection[] sections) {
        this.base = base;
        this.sections = sections;
        long size = 64 + sections.length * 8L;
        int occupied=0;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int i = 0; i < sections.length; i++) {
            TerrainSection s = sections[i];
            size += s.bytes();
            occupied+=s.occupiedBricks();
            if (s.empty()) continue;
            int bottom = (base + i) * 16;
            for (int b = 0; b < 64; b++) {
                long mask = s.mask(b);
                if (mask == 0) continue;
                int y = bottom + (b >>> 4) * 4;
                lo = Math.min(lo, y + Long.numberOfTrailingZeros(mask)/16);
                hi = Math.max(hi, y + 3 - Long.numberOfLeadingZeros(mask)/16);
            }
        }
        bricks=occupied;
        minY = lo;
        maxY = hi;
        bytes = size;
    }

    public static TerrainChunkData from(LodTerrainSnapshot.Chunk chunk) {
        int base = chunk.minBuildHeight() >> 4;
        int count = ((chunk.maxBuildHeightExclusive()-1) >> 4) - base + 1;
        if (count < 1 || count > 1024) throw new IllegalArgumentException("height");
        TerrainSection[] data = new TerrainSection[count];
        java.util.Arrays.fill(data, TerrainSection.constant(0));
        for (var s : chunk.sections()) {
            int i = s.sectionY() - base;
            if (i >= 0 && i < count) data[i] = TerrainSection.of(s.materials());
        }
        return new TerrainChunkData(base, data);
    }

    TerrainChunkData replace(LodTerrainSnapshot.Section section) {
        int i = section.sectionY() - base;
        if (i < 0 || i >= sections.length) throw new IllegalArgumentException("section outside chunk");
        TerrainSection[] copy = sections.clone();
        copy[i] = TerrainSection.of(section.materials());
        return new TerrainChunkData(base, copy);
    }

    public TerrainSection section(int y) {
        int i = (y >> 4) - base;
        return i < 0 || i >= sections.length ? TerrainSection.constant(0) : sections[i];
    }

    public int material(int x, int y, int z) { return section(y).material(x,y,z); }
    public long bytes() { return bytes; }
}
