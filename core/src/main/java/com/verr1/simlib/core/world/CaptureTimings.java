package com.verr1.simlib.core.world;

import java.util.Arrays;

/** Game-thread capture timings. The percentile is computed only on a status request. */
public final class CaptureTimings {
    private final long[] samples = new long[512];
    private long terrainNanos, movingNanos, overruns;
    private int size, next;

    public void record(long terrainNanos, long movingNanos, long budgetNanos) {
        this.terrainNanos = terrainNanos;
        this.movingNanos = movingNanos;
        long total = terrainNanos + movingNanos;
        if (total > budgetNanos) overruns++;
        samples[next] = total;
        next = (next + 1) % samples.length;
        if (size < samples.length) size++;
    }

    public long p99Nanos() {
        if (size == 0) return 0L;
        long[] sorted = Arrays.copyOf(samples, size);
        Arrays.sort(sorted);
        return sorted[(size * 99 - 1) / 100];
    }

    public String summary() {
        return " terrainUs=" + terrainNanos / 1000 + " movingUs=" + movingNanos / 1000
                + " captureP99Us=" + p99Nanos() / 1000 + " captureSamples=" + size
                + " captureOverruns=" + overruns;
    }

    public void clear() {
        size = next = 0;
        terrainNanos = movingNanos = overruns = 0;
    }
}
