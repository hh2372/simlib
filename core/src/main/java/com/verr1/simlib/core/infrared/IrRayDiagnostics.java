package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.propagation.PropagationRay;
import com.verr1.simlib.core.propagation.PropagationSurfaceHit;

import java.util.List;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/**
 * Opt-in pixel-ray diagnostics, enabled with {@code -Dsimlib.ir.rayDiagnostics=true}.
 * Counts logical sampled pixels after background proxy retries, excluding maintenance and
 * early-out probes. Final misses describe the available geometry, not proof of empty sky:
 * an unloaded region or a downward ray beyond terrain coverage can also miss.
 */
public final class IrRayDiagnostics {
    private static final boolean ENABLED = Boolean.parseBoolean(
            System.getProperty("simlib.ir.rayDiagnostics", "false"));
    private static volatile Counters counters = new Counters();

    private IrRayDiagnostics() {}

    public static boolean enabled() {
        return ENABLED;
    }

    /** Call only between completed batches, e.g. after benchmark warmup. */
    public static void reset() {
        counters = new Counters();
    }

    /** Snapshot after queries join for exact totals; concurrent snapshots are approximate. */
    public static Summary snapshot() {
        return counters.snapshot();
    }

    static FrameTrace begin(List<PropagationRay> rays) {
        return ENABLED ? new FrameTrace(rays, counters) : null;
    }

    /** Sum of per-attempt elapsed times for this final outcome, including proxy retries. */
    public record Category(long rays, long nanos, double segmentMetres) {
        public double averageMicros() {
            return rays == 0 ? 0.0 : nanos / (double) rays / 1_000.0;
        }

        public double averageSegmentMetres() {
            return rays == 0 ? 0.0 : segmentMetres / rays;
        }
    }

    public record Summary(long rays, long attempts, long initialMisses, long proxyHitToMiss,
                          Category finalMiss, Category finalHit,
                          Category upwardMiss, Category otherMiss) {
        public double finalMissPercent() {
            return rays == 0 ? 0.0 : finalMiss.rays * 100.0 / rays;
        }

        public double finalMissTimePercent() {
            long total = finalMiss.nanos + finalHit.nanos;
            return total == 0 ? 0.0 : finalMiss.nanos * 100.0 / total;
        }
    }

    static final class FrameTrace {
        final long[] elapsedNanos;
        private final List<PropagationRay> rays;
        private final Counters destination;
        private long attempts;

        FrameTrace(List<PropagationRay> rays, Counters destination) {
            this.rays = rays;
            this.destination = destination;
            elapsedNanos = new long[rays.size()];
            attempts = rays.size();
        }

        void addRetries(List<Integer> indices, long[] retryNanos) {
            if (indices.size() != retryNanos.length) {
                throw new IllegalArgumentException("retry timing must match retry count");
            }
            for (int i = 0; i < retryNanos.length; i++) {
                elapsedNanos[indices.get(i)] += retryNanos[i];
            }
            attempts += retryNanos.length;
        }

        void finish(List<PropagationSurfaceHit> initial, List<PropagationSurfaceHit> resolved) {
            if (initial.size() != rays.size() || resolved.size() != rays.size()) {
                throw new IllegalArgumentException("hit lists must match logical pixel rays");
            }
            // Aggregate locally: shared counters are touched once per frame/category,
            // never once per worker ray, avoiding diagnostic lock contention.
            long[] counts = new long[4];
            long[] nanos = new long[4];
            double[] metres = new double[4];
            long initialMisses = 0;
            long converted = 0;
            for (int i = 0; i < rays.size(); i++) {
                boolean initialMiss = !initial.get(i).blocked();
                boolean finalMiss = !resolved.get(i).blocked();
                initialMisses += initialMiss ? 1 : 0;
                converted += !initialMiss && finalMiss ? 1 : 0;
                PropagationRay ray = rays.get(i);
                double dx = ray.target().x() - ray.origin().x();
                double dy = ray.target().y() - ray.origin().y();
                double dz = ray.target().z() - ray.origin().z();
                double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
                int group = finalMiss ? 0 : 1;
                counts[group]++;
                nanos[group] += elapsedNanos[i];
                metres[group] += length;
                if (finalMiss) {
                    int directionGroup = dy > 0.0 ? 2 : 3;
                    counts[directionGroup]++;
                    nanos[directionGroup] += elapsedNanos[i];
                    metres[directionGroup] += length;
                }
            }
            destination.rays.add(rays.size());
            destination.attempts.add(attempts);
            destination.initialMisses.add(initialMisses);
            destination.proxyHitToMiss.add(converted);
            for (int i = 0; i < counts.length; i++) {
                destination.groups[i].rays.add(counts[i]);
                destination.groups[i].nanos.add(nanos[i]);
                destination.groups[i].metres.add(metres[i]);
            }
        }
    }

    static final class Counters {
        final LongAdder rays = new LongAdder();
        final LongAdder attempts = new LongAdder();
        final LongAdder initialMisses = new LongAdder();
        final LongAdder proxyHitToMiss = new LongAdder();
        final Group[] groups = {new Group(), new Group(), new Group(), new Group()};

        Summary snapshot() {
            return new Summary(rays.sum(), attempts.sum(), initialMisses.sum(), proxyHitToMiss.sum(),
                    groups[0].snapshot(), groups[1].snapshot(), groups[2].snapshot(), groups[3].snapshot());
        }
    }

    private static final class Group {
        final LongAdder rays = new LongAdder();
        final LongAdder nanos = new LongAdder();
        final DoubleAdder metres = new DoubleAdder();

        Category snapshot() {
            return new Category(rays.sum(), nanos.sum(), metres.sum());
        }
    }
}
