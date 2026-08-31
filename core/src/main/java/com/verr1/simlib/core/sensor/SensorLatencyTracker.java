package com.verr1.simlib.core.sensor;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Per-seeker EWMA used to predict where tracked objects will be when an image is delivered. */
public final class SensorLatencyTracker {
    private static final long DEFAULT_LATENCY_NANOS = 16_000_000L;
    private static final long MAX_COMPENSATION_NANOS = 100_000_000L;
    private static final double ALPHA = 0.2;
    /** Hard bound on distinct seeker ids; oldest-seen entries are evicted past this. */
    private static final int MAX_ESTIMATES = 1024;
    private final ConcurrentMap<String, Estimate> estimates = new ConcurrentHashMap<>();

    public long predicted(String seekerId) {
        Estimate estimate = estimates.get(seekerId);
        return estimate == null ? DEFAULT_LATENCY_NANOS : estimate.value();
    }

    public void observe(String seekerId, long latencyNanos) {
        long bounded = Math.max(0L, Math.min(MAX_COMPENSATION_NANOS, latencyNanos));
        long now = System.nanoTime();
        estimates.compute(seekerId, (ignored, previous) -> {
            if (previous == null) {
                return new Estimate(bounded, now);
            }
            long smoothed = Math.round(previous.value() * (1.0 - ALPHA) + bounded * ALPHA);
            return new Estimate(smoothed, now);
        });
        evictIfOverCapacity();
    }

    /** Drops the tracked estimate for one seeker (e.g. controller removed / player logout). */
    public void forget(String seekerId) {
        estimates.remove(seekerId);
    }

    public void clear() {
        estimates.clear();
    }

    int estimateCount() {
        return estimates.size();
    }

    private void evictIfOverCapacity() {
        if (estimates.size() <= MAX_ESTIMATES) {
            return;
        }
        String oldestKey = null;
        long oldestSeen = Long.MAX_VALUE;
        for (Map.Entry<String, Estimate> entry : estimates.entrySet()) {
            if (entry.getValue().lastSeenNanos() < oldestSeen) {
                oldestSeen = entry.getValue().lastSeenNanos();
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) {
            estimates.remove(oldestKey);
        }
    }

    private record Estimate(long value, long lastSeenNanos) {
    }
}
