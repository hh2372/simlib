package com.verr1.simlib.core.world;

import java.util.Arrays;

/** Immutable section. Each of the 64 brick slots covers 4x4x4 blocks in X,Z,Y order. */
public final class TerrainSection {
    private static final TerrainSection[] CONSTANT = new TerrainSection[5];
    static {
        for (byte i = 0; i < CONSTANT.length; i++) CONSTANT[i] = new TerrainSection(i);
    }
    private final long nonEmptyBricks, fullBricks;
    private final long[] mixedBrickMasks;
    private final long[] planes;
    private final int uniform;

    static TerrainSection constant(int value) { return CONSTANT[value]; }

    private TerrainSection(int value) {
        uniform = value;
        nonEmptyBricks = fullBricks = (value > 0 && value < 4) ? -1L : 0;
        planes = mixedBrickMasks = null;
    }

    static TerrainSection of(byte[] data) {
        if (data.length != 4096) throw new IllegalArgumentException("section size");
        int first = data[0];
        int i = 1;
        while (i < 4096 && data[i] == first) i++;
        if (i == 4096 && first >= 0 && first <= 4) return constant(first);
        long[] bits = new long[192];
        for (i = 0; i < 4096; i++) {
            int m = data[i], word = i >>> 6;
            if (m < 0 || m > 4) throw new IllegalArgumentException("material");
            if ((m & 1) != 0) bits[word] |= 1L << i;
            if ((m & 2) != 0) bits[64 + word] |= 1L << i;
            if ((m & 4) != 0) bits[128 + word] |= 1L << i;
        }
        return new TerrainSection(bits);
    }

    TerrainSection(long[] bits) {
        uniform = -1;
        planes = bits;
        long occupied = 0, full = 0;
        long[] mixed = new long[64];
        int count = 0;
        for (int brick = 0; brick < 64; brick++) {
            int x = (brick & 3) * 4, z = brick & 12, y = brick >>> 4;
            long mask = 0;
            for (int row = 0; row < 16; row++) {
                int word = y * 16 + (row & 12) + (z >>> 2);
                int shift = (row & 3) * 16 + x;
                mask |= (((bits[word] | bits[word+64]) >>> shift) & 15) << (row*4);
            }
            if (mask != 0) occupied |= 1L << brick;
            if (mask == -1L) full |= 1L << brick;
            else if (mask != 0) mixed[count++] = mask;
        }
        nonEmptyBricks = occupied;
        fullBricks = full;
        mixedBrickMasks = Arrays.copyOf(mixed, count);
    }

    public long mask(int brick) {
        long bit = 1L << brick;
        if ((nonEmptyBricks & bit) == 0) return 0;
        if ((fullBricks & bit) != 0) return -1L;
        return mixedBrickMasks[Long.bitCount((nonEmptyBricks ^ fullBricks) & (bit - 1))];
    }

    // Gather a complete X or Z row from four occupancy bricks, without reading material planes.
    int row(int y,int fixed,boolean alongX) {
        if (uniform>=0) return fullBricks==0 ? 0 : 0xffff;
        int row=0;
        int start=alongX ? brick(0,y,fixed) : brick(fixed,y,0);
        int shift=alongX ? bit(0,y,fixed) : bit(fixed,y,0);
        for (int i=0;i<4;i++) {
            int bits=(int)(mask(start+(alongX ? i : i*4)) >>> shift);
            // For Z the four bits are spaced four positions apart.
            int nibble=alongX ? bits & 15 : (((bits & 0x1111)*0x249) >>> 9) & 15;
            row |= nibble << (4*i);
        }
        return row;
    }

    static int brick(int x, int y, int z) { return ((x & 12) >> 2) | (z & 12) | ((y & 12) << 2); }
    static int bit(int x, int y, int z) { return (x & 3) | ((z & 3) << 2) | ((y & 3) << 4); }

    public int material(int x, int y, int z) {
        if (uniform >= 0) return uniform;
        int i = LodTerrainSnapshot.blockIndex(x,y,z), w = i >>> 6;
        return (int) (((planes[w] >>> i) & 1) | (((planes[64+w] >>> i) & 1) << 1)
                | (((planes[128+w] >>> i) & 1) << 2));
    }

    int uniform() { return uniform; }
    long planeWord(int i) { return planes[i]; }
    long bytes() { return uniform >= 0 ? 0 : 1616L + mixedBrickMasks.length * 8L; }
    int occupiedBricks() { return Long.bitCount(nonEmptyBricks); }
    boolean empty() { return nonEmptyBricks == 0; }
    boolean full() { return fullBricks == -1L; }
}
