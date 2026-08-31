package com.verr1.simlib.core.propagation;


import com.verr1.simlib.core.sensor.RayBudget;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Sensor-independent quadtree sampler. It spends rays only where visibility, hit identity or
 * hit depth changes, and returns area-weighted leaf coverage so refinement conserves energy.
 */
public final class AdaptiveRaySampler {
    private static final double EPSILON = 1.0e-9;
    private static final int POINT_GRID = 1 << 11;
    private static final ThreadLocal<SampleCache> TRANSIENT_CACHE =
            ThreadLocal.withInitial(SampleCache::new);

    private AdaptiveRaySampler() {
    }

    @FunctionalInterface
    public interface RayDomain {
        PropagationRay rayAt(double u, double v);
    }

    public record Config(int maxDepth, double hitDepthThreshold) {
        public Config {
            maxDepth = Math.max(0, Math.min(10, maxDepth));
            if (!Double.isFinite(hitDepthThreshold) || hitDepthThreshold < 0.0) {
                hitDepthThreshold = 1.0;
            }
        }

        public static Config defaults() {
            return new Config(3, 1.0);
        }
    }

    public record Cell(
            double minU,
            double minV,
            double maxU,
            double maxV,
            double visibleFraction,
            double weight,
            double confidence,
            int depth
    ) {
        public boolean contains(double u, double v) {
            return u + EPSILON >= minU && u - EPSILON <= maxU
                    && v + EPSILON >= minV && v - EPSILON <= maxV;
        }
    }

    public record Result(
            List<Cell> cells,
            double visibleFraction,
            double confidence,
            int raysUsed,
            boolean budgetExhausted
    ) {
        public Result {
            cells = List.copyOf(Objects.requireNonNull(cells, "cells"));
            visibleFraction = clamp01(visibleFraction);
            confidence = clamp01(confidence);
            raysUsed = Math.max(0, raysUsed);
        }

    }

    /** Aggregate-only result for hot paths that do not need the quadtree leaf list. */
    public record AggregateResult(
            double visibleFraction,
            double confidence,
            int raysUsed,
            boolean budgetExhausted
    ) {
        public AggregateResult {
            visibleFraction = clamp01(visibleFraction);
            confidence = clamp01(confidence);
            raysUsed = Math.max(0, raysUsed);
        }
    }

    /** Reusable point samples that allow a budget-limited quadtree to continue refining next frame. */
    public static final class SampleCache {
        private static final int DEFAULT_CAPACITY = 128;
        private static final int MAX_TABLE_SIZE = 1 << 20;
        private final long[] keys;
        private final String[] occluderIds;
        private final double[] hitDistances;
        /** 0 = empty, 1 = blocked, 2 = visible. */
        private final byte[] states;
        private final int mask;
        private int size;

        public SampleCache() {
            this(DEFAULT_CAPACITY);
        }

        public SampleCache(int requestedCapacity) {
            int tableSize = 16;
            long required = Math.max(1L, requestedCapacity) * 2L;
            while (tableSize < required && tableSize < MAX_TABLE_SIZE) {
                tableSize <<= 1;
            }
            keys = new long[tableSize];
            occluderIds = new String[tableSize];
            hitDistances = new double[tableSize];
            states = new byte[tableSize];
            mask = tableSize - 1;
        }

        public int size() {
            return size;
        }

        public void clear() {
            java.util.Arrays.fill(states, (byte) 0);
            java.util.Arrays.fill(occluderIds, null);
            size = 0;
        }

        private int find(long key) {
            int index = mix(key) & mask;
            for (int probes = 0; probes <= mask; probes++) {
                if (states[index] == 0) {
                    return -1;
                }
                if (keys[index] == key) {
                    return index;
                }
                index = (index + 1) & mask;
            }
            return -1;
        }

        private void put(
                long key,
                boolean visible,
                String occluderId,
                double hitDistance
        ) {
            int index = mix(key) & mask;
            for (int probes = 0; probes <= mask; probes++) {
                if (states[index] == 0) {
                    keys[index] = key;
                    set(index, visible, occluderId, hitDistance);
                    size++;
                    return;
                }
                if (keys[index] == key) {
                    set(index, visible, occluderId, hitDistance);
                    return;
                }
                index = (index + 1) & mask;
            }
            // A full progressive cache still produces a correct frame; additional points are
            // simply not retained for the next refinement pass.
        }

        private void set(
                int index,
                boolean visible,
                String occluderId,
                double hitDistance
        ) {
            states[index] = visible ? (byte) 2 : (byte) 1;
            occluderIds[index] = occluderId;
            hitDistances[index] = hitDistance;
        }

        private static int mix(long value) {
            value ^= value >>> 33;
            value *= 0xff51afd7ed558ccdl;
            value ^= value >>> 33;
            value *= 0xc4ceb9fe1a85ec53l;
            return (int) (value ^ (value >>> 32));
        }
    }

    public static Result sample(
            GeometryPropagationService propagation,
            RayDomain domain,
            RayBudget budget,
            Config config
    ) {
        SampleCache cache = TRANSIENT_CACHE.get();
        cache.clear();
        return sample(propagation, domain, budget, config, cache);
    }

    public static Result sample(
            GeometryPropagationService propagation,
            RayDomain domain,
            RayBudget budget,
            Config config,
            SampleCache sampleCache
    ) {
        State state = run(propagation, domain, budget, config, sampleCache, true);
        return new Result(
                state.cells,
                state.visibleFraction(),
                state.confidence(),
                state.raysUsed(),
                state.budgetExhausted
        );
    }

    public static AggregateResult sampleAggregate(
            GeometryPropagationService propagation,
            RayDomain domain,
            RayBudget budget,
            Config config
    ) {
        SampleCache cache = TRANSIENT_CACHE.get();
        cache.clear();
        return sampleAggregate(propagation, domain, budget, config, cache);
    }

    public static AggregateResult sampleAggregate(
            GeometryPropagationService propagation,
            RayDomain domain,
            RayBudget budget,
            Config config,
            SampleCache sampleCache
    ) {
        State state = run(propagation, domain, budget, config, sampleCache, false);
        return new AggregateResult(
                state.visibleFraction(),
                state.confidence(),
                state.raysUsed(),
                state.budgetExhausted
        );
    }

    private static State run(
            GeometryPropagationService propagation,
            RayDomain domain,
            RayBudget budget,
            Config config,
            SampleCache sampleCache,
            boolean retainCells
    ) {
        Objects.requireNonNull(propagation, "propagation");
        Objects.requireNonNull(domain, "domain");
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(sampleCache, "sampleCache");
        config = config == null ? Config.defaults() : config;
        State state = new State(
                propagation, domain, budget, config, sampleCache, retainCells
        );
        state.refine(0.0, 0.0, 1.0, 1.0, 0);
        return state;
    }

    private static final class State {
        private final GeometryPropagationService propagation;
        private final RayDomain domain;
        private final RayBudget budget;
        private final Config config;
        private final SampleCache samples;
        private final int startedRays;
        private final List<Cell> cells;
        /** 1 = blocked, 2 = visible for populated local samples. */
        private final byte[] localStates;
        private final String[] localOccluderIds;
        private final double[] localHitDistances;
        private double weightedVisibility;
        private double weightedConfidence;
        private double totalWeight;
        private boolean budgetExhausted;

        private State(
                GeometryPropagationService propagation,
                RayDomain domain,
                RayBudget budget,
                Config config,
                SampleCache samples,
                boolean retainCells
        ) {
            this.propagation = propagation;
            this.domain = domain;
            this.budget = budget;
            this.config = config;
            this.samples = samples;
            this.startedRays = budget.used();
            this.cells = retainCells ? new ArrayList<>() : null;
            int localCapacity = (config.maxDepth() + 1) * 5;
            this.localStates = new byte[localCapacity];
            this.localOccluderIds = new String[localCapacity];
            this.localHitDistances = new double[localCapacity];
        }

        private void refine(double minU, double minV, double maxU, double maxV, int depth) {
            double midU = (minU + maxU) * 0.5;
            double midV = (minV + maxV) * 0.5;
            int offset = depth * 5;
            int sampleCount = 0;
            sampleCount = sample(offset, sampleCount, midU, midV);
            sampleCount = sample(offset, sampleCount, minU, minV);
            sampleCount = sample(offset, sampleCount, maxU, minV);
            sampleCount = sample(offset, sampleCount, minU, maxV);
            sampleCount = sample(offset, sampleCount, maxU, maxV);

            boolean mixed = discontinuity(
                    localStates,
                    localOccluderIds,
                    localHitDistances,
                    offset,
                    sampleCount,
                    config.hitDepthThreshold()
            );
            if (mixed && depth < config.maxDepth() && budget.remaining() > 0) {
                refine(minU, minV, midU, midV, depth + 1);
                refine(midU, minV, maxU, midV, depth + 1);
                refine(minU, midV, midU, maxV, depth + 1);
                refine(midU, midV, maxU, maxV, depth + 1);
                return;
            }
            if (mixed && depth < config.maxDepth()) {
                budgetExhausted = true;
            }

            int visibleSamples = 0;
            for (int i = 0; i < sampleCount; i++) {
                if (localStates[offset + i] == 2) {
                    visibleSamples++;
                }
            }
            double visible = visibleSamples / (double) Math.max(1, sampleCount);
            double sampleCoverage = Math.min(1.0, sampleCount / 5.0);
            double confidence = sampleCoverage * (mixed ? 0.65 : 1.0);
            double weight = Math.max(0.0, (maxU - minU) * (maxV - minV));
            weightedVisibility += visible * weight;
            weightedConfidence += confidence * weight;
            totalWeight += weight;
            if (cells != null) {
                cells.add(new Cell(
                        minU, minV, maxU, maxV, visible, weight, confidence, depth
                ));
            }
        }

        private int sample(int offset, int count, double u, double v) {
            long key = pointKey(u, v);
            int cachedIndex = samples.find(key);
            int localIndex = offset + count;
            if (cachedIndex >= 0) {
                localStates[localIndex] = samples.states[cachedIndex];
                localOccluderIds[localIndex] = samples.occluderIds[cachedIndex];
                localHitDistances[localIndex] = samples.hitDistances[cachedIndex];
                return count + 1;
            }
            if (!budget.tryAcquire()) {
                budgetExhausted = true;
                return count;
            }
            PropagationRay ray = Objects.requireNonNull(domain.rayAt(u, v), "ray domain returned null");
            OcclusionHit hit = propagation.traceFirstOcclusion(ray);
            boolean visible = !hit.blocked();
            String occluderId = hit.occluderId();
            double hitDistance = hit.hitDistance();
            samples.put(key, visible, occluderId, hitDistance);
            localStates[localIndex] = visible ? (byte) 2 : (byte) 1;
            localOccluderIds[localIndex] = occluderId;
            localHitDistances[localIndex] = hitDistance;
            return count + 1;
        }

        private double visibleFraction() {
            return totalWeight > EPSILON ? weightedVisibility / totalWeight : 0.0;
        }

        private double confidence() {
            return totalWeight > EPSILON ? weightedConfidence / totalWeight : 0.0;
        }

        private int raysUsed() {
            return budget.used() - startedRays;
        }
    }

    private static boolean discontinuity(
            byte[] states,
            String[] occluderIds,
            double[] hitDistances,
            int offset,
            int count,
            double depthThreshold
    ) {
        if (count < 2) {
            return false;
        }
        byte firstState = states[offset];
        String firstOccluderId = occluderIds[offset];
        double minDepth = hitDistances[offset];
        double maxDepth = minDepth;
        for (int i = 1; i < count; i++) {
            int index = offset + i;
            if (states[index] != firstState) {
                return true;
            }
            if (!Objects.equals(occluderIds[index], firstOccluderId)) {
                return true;
            }
            double hitDistance = hitDistances[index];
            if (Double.isFinite(hitDistance)) {
                minDepth = Math.min(minDepth, hitDistance);
                maxDepth = Math.max(maxDepth, hitDistance);
            }
        }
        return Double.isFinite(minDepth) && Double.isFinite(maxDepth) && maxDepth - minDepth > depthThreshold;
    }

    private static double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static long pointKey(double u, double v) {
        int gridU = (int) Math.round(clamp01(u) * POINT_GRID);
        int gridV = (int) Math.round(clamp01(v) * POINT_GRID);
        return ((long) gridU << 32) | (gridV & 0xffffffffL);
    }

}
