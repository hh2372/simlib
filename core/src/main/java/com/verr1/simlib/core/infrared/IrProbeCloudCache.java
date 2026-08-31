package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.radar.RadarHullLinkProbe;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-batch cache of IR maintenance-probe point clouds.
 *
 * <p>{@link RadarHullLinkProbe#rawFaceWorldCloud} is a pure function of one entity's
 * bounds, authoritative faces and pose - never of the seeker. One sensor-frame batch
 * shares a single capture snapshot, so each entity instance is stable for the whole
 * batch and its cloud can be computed once and reused by every seeker in the batch
 * instead of being rebuilt per query per target. The cache lives exactly as long as one
 * batch (created by the batch entry point, never stored anywhere), which makes staleness
 * impossible: a new capture means a new cache, and moving entities get fresh instances
 * per capture anyway.</p>
 *
 * <p>Entities without authoritative raw faces probe their bounding shell directly and
 * never need a cloud; {@link #cloud} returns {@code null} for them so callers fall back
 * to the legacy box path.</p>
 */
public final class IrProbeCloudCache {
    /** Transient-memory bound; one cloud is faces x 6 doubles. */
    private static final int MAX_CACHED_ENTITIES = 192;

    private final Map<String, double[]> clouds;

    public IrProbeCloudCache() {
        clouds = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, double[]> eldest) {
                return size() > MAX_CACHED_ENTITIES;
            }
        });
    }

    /**
     * The shared world point cloud for one entity, or {@code null} for shell-only bodies.
     * First-touch computation runs inside the map lock: parallel workers of one batch
     * race on the same entities, and computing outside the lock duplicated every cloud
     * once per worker (measured as a real parallel throughput regression). The lock is
     * held for one ~tens-of-microseconds pure computation per entity per batch, so the
     * serialization is negligible against the per-query work it removes.
     */
    public double[] cloud(PhysicalCubeEntity entity) {
        if (entity.rawFaces().isEmpty()) {
            return null;
        }
        String key = entity.entityId();
        synchronized (clouds) {
            double[] existing = clouds.get(key);
            if (existing != null) {
                return existing;
            }
            double[] computed = RadarHullLinkProbe.rawFaceWorldCloud(entity);
            clouds.put(key, computed);
            return computed;
        }
    }
}
