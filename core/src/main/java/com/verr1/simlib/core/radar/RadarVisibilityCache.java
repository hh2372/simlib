package com.verr1.simlib.core.radar;


import com.verr1.simlib.core.math.Vec3d;

import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded cache of coarse target gates and resolved scatter-cell paths across unchanged scans. */
public final class RadarVisibilityCache {
    private static final int MAX_ENTRIES = 8192;
    /** Grid size for quantizing the radar origin inside cache keys. A slow-moving platform
     *  stays in one cell for many scans and reuses its visibility samples; crossing a cell
     *  boundary re-traces once instead of every frame. */
    private static final double ORIGIN_GRID_METERS = 32.0;
    private final Map<CoarseKey, CoarseEntry> coarseEntries = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CoarseKey, CoarseEntry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private final Map<CellKey, CellEntry> cellEntries = new LinkedHashMap<>(512, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CellKey, CellEntry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public static Vec3d quantizedOrigin(Vec3d origin) {
        return new Vec3d(
                Math.round(origin.x() / ORIGIN_GRID_METERS) * ORIGIN_GRID_METERS,
                Math.round(origin.y() / ORIGIN_GRID_METERS) * ORIGIN_GRID_METERS,
                Math.round(origin.z() / ORIGIN_GRID_METERS) * ORIGIN_GRID_METERS
        );
    }

    public synchronized CoarseEntry coarseEntry(CoarseKey key) {
        return coarseEntries.computeIfAbsent(key, ignored -> new CoarseEntry());
    }

    public synchronized CellEntry cellEntry(CellKey key) {
        return cellEntries.computeIfAbsent(key, ignored -> new CellEntry());
    }

    public synchronized void clear() {
        coarseEntries.clear();
        cellEntries.clear();
    }

    /** One representative-ray visibility record per target, used as a budget floor so a
     *  far or weak candidate still receives a first contact before the ray budget runs out. */
    public record CoarseKey(
            String radarId,
            String targetId,
            Vec3d origin,
            String sourceEntityId,
            long terrainVersion,
            long dynamicVersion
    ) {
    }

    public static final class CoarseEntry {
        private boolean visible;
        private boolean complete;

        public synchronized boolean complete() {
            return complete;
        }

        public synchronized boolean visible() {
            return visible;
        }

        public synchronized void update(boolean visible) {
            this.visible = visible;
            this.complete = true;
        }
    }

    /** Query-relative scatter-cell cache. The fingerprint is derived from every contributing
     * surface texel/face, while the quantized origin and geometry versions prevent stale
     * visibility, two-path, or reflection reuse after meaningful scene changes. */
    public record CellKey(
            String radarId,
            String targetId,
            long fingerprint,
            Vec3d origin,
            String sourceEntityId,
            double maxRange,
            double opaqueThreshold,
            long terrainVersion,
            long dynamicVersion
    ) {
    }

    public static final class CellEntry {
        private boolean visible;
        private boolean visibilityComplete;
        private double twoPathFactor = 1.0;
        private boolean twoPathComplete;
        private RadarReflectionTracer.Result reflection;
        private boolean reflectionComplete;

        boolean visibilityComplete() {
            return visibilityComplete;
        }

        boolean visible() {
            return visible;
        }

        void updateVisibility(boolean visible) {
            this.visible = visible;
            this.visibilityComplete = true;
        }

        double twoPathFactor() {
            return twoPathFactor;
        }

        boolean twoPathComplete() {
            return twoPathComplete;
        }

        void updateTwoPath(double factor) {
            this.twoPathFactor = factor;
            this.twoPathComplete = true;
        }

        RadarReflectionTracer.Result reflection() {
            return reflection;
        }

        boolean reflectionComplete() {
            return reflectionComplete;
        }

        void updateReflection(RadarReflectionTracer.Result reflection) {
            this.reflection = reflection;
            this.reflectionComplete = true;
        }
    }
}
