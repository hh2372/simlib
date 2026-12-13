package com.verr1.simlib.core.world;

import java.util.ArrayDeque;

/**
 * Iterates a half-open block box one intersecting chunk at a time.
 * Unavailable chunks cost one saved position each, never one job per voxel.
 */
public final class ChunkScanCursor {
    private record Position(int x, int y, int z) {}
    private final ArrayDeque<Position> deferred = new ArrayDeque<>();
    private final int minX, minY, minZ, maxX, maxY, maxZ;
    private int x, y, z;
    private boolean retrying, done;

    public ChunkScanCursor(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.minX = x = minX;
        this.minY = y = minY;
        this.minZ = z = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        done = minX >= maxX || minY >= maxY || minZ >= maxZ;
    }

    public int x() { return x; }
    public int y() { return y; }
    public int z() { return z; }
    public boolean hasNext() { return !done; }

    /** False ends this tick's pass, so a missing chunk cannot spin in the retry queue. */
    public boolean deferChunk() {
        deferred.addLast(new Position(x, y, z));
        nextChunk();
        return !retrying;
    }

    public void advance() {
        if (x + 1 < maxX && (x & 15) != 15) { x++; return; }
        x = Math.max(minX, x & ~15);
        if (z + 1 < maxZ && (z & 15) != 15) { z++; return; }
        z = Math.max(minZ, z & ~15);
        if (++y == maxY) nextChunk();
    }

    private void nextChunk() {
        if (!retrying) {
            y = minY;
            if ((x | 15) < maxX - 1) {
                x = (x | 15) + 1;
                z = Math.max(minZ, z & ~15);
                return;
            }
            if ((z | 15) < maxZ - 1) {
                x = minX;
                z = (z | 15) + 1;
                return;
            }
            retrying = true;
        }
        Position next = deferred.pollFirst();
        if (next == null) { done = true; return; }
        x = next.x;
        y = next.y;
        z = next.z;
    }
}
