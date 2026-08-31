package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/** Stateful cadence and temporal integration layer kept outside geometric propagation. */
public final class RadarScanScheduler {
    private static final long PERSISTENCE_TAU_NANOS = 3_000_000_000L;
    private static final int MAX_PERSISTENT_CELLS = 8192;
    private static final double PERSISTENCE_FLOOR = 1.0e-12;
    private final Map<String, Slot> states = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock(true);
    private final ThreadLocal<Boolean> insideQuerySupplier = new ThreadLocal<>();

    /**
     * Runs one cadence-controlled scan. The supplier must not call or wait for another
     * {@code scan} or {@link #clear()} operation on this scheduler: it executes inside the
     * per-radar serialization boundary.
     */
    public RadarScanResult scan(RadarScanRequest request, Supplier<RadarQueryResult> querySupplier) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(querySupplier, "querySupplier");
        rejectSupplierReentry("scan");
        ReentrantReadWriteLock.ReadLock readLock = lifecycleLock.readLock();
        readLock.lock();
        try {
            String radarId = request.query().radarId();
            Slot slot = states.computeIfAbsent(radarId, ignored -> new Slot());
            synchronized (slot) {
                State previous = slot.state;
                if (previous != null && request.timestampNanos() < previous.nextScanNanos) {
                    return new RadarScanResult(
                            radarId,
                            false,
                            previous.sequence,
                            request.timestampNanos(),
                            previous.nextScanNanos,
                            previous.result,
                            persistentSnapshot(slot.persistent)
                    );
                }

                RadarQueryResult raw;
                insideQuerySupplier.set(true);
                try {
                    raw = querySupplier.get();
                } finally {
                    insideQuerySupplier.remove();
                }
                RadarQueryResult integrated = previous == null
                        ? raw
                        : integrate(previous.result, raw, request.query(), request.integrationAlpha());
                agePersistent(slot, request.timestampNanos());
                long sequence = previous == null ? 1L : previous.sequence + 1L;
                long nextScan = saturatingAdd(request.timestampNanos(), request.scanIntervalNanos());
                slot.state = new State(sequence, nextScan, integrated);
                return new RadarScanResult(
                        radarId,
                        true,
                        sequence,
                        request.timestampNanos(),
                        nextScan,
                        integrated,
                        persistentSnapshot(slot.persistent)
                );
            }
        } finally {
            readLock.unlock();
        }
    }

    public void clear() {
        rejectSupplierReentry("clear");
        ReentrantReadWriteLock.WriteLock writeLock = lifecycleLock.writeLock();
        writeLock.lock();
        try {
            states.clear();
        } finally {
            writeLock.unlock();
        }
    }

    private void rejectSupplierReentry(String operation) {
        if (Boolean.TRUE.equals(insideQuerySupplier.get())) {
            throw new IllegalStateException(
                    "radar query supplier must not re-enter scheduler operation " + operation
            );
        }
    }

    /**
     * Ages the persistent field. Target echoes are deliberately not written here: a ship must
     * appear and disappear with its detection instead of leaving slowly fading phosphor, so
     * entity returns are projected separately into {@link RadarTargetSpan} display elements.
     */
    private static void agePersistent(Slot slot, long nowNanos) {
        long elapsed = slot.lastScanNanos == 0L ? 0L : Math.max(0L, nowNanos - slot.lastScanNanos);
        if (elapsed > 0L) {
            double decay = Math.exp(-elapsed / (double) PERSISTENCE_TAU_NANOS);
            slot.persistent.replaceAll((key, power) -> power * decay);
        }
        if (slot.persistent.size() > MAX_PERSISTENT_CELLS) {
            slot.persistent.values().removeIf(power -> power <= PERSISTENCE_FLOOR);
        }
        slot.lastScanNanos = nowNanos;
    }

    private static List<RadarScanResult.PersistentCell> persistentSnapshot(Map<CellKey, Double> persistent) {
        List<RadarScanResult.PersistentCell> cells = new ArrayList<>(persistent.size());
        persistent.forEach((key, power) -> cells.add(new RadarScanResult.PersistentCell(
                key.azCell(), key.elCell(), key.rangeBin(), power
        )));
        cells.sort(Comparator.comparingDouble(RadarScanResult.PersistentCell::power).reversed()
                .thenComparingInt(RadarScanResult.PersistentCell::azCell)
                .thenComparingInt(RadarScanResult.PersistentCell::elCell)
                .thenComparingInt(RadarScanResult.PersistentCell::rangeBin));
        return List.copyOf(cells);
    }

    private static RadarQueryResult integrate(
            RadarQueryResult previous,
            RadarQueryResult current,
            RadarQuery query,
            double alpha
    ) {
        Map<String, RadarEcho> oldByTarget = new HashMap<>();
        for (RadarEcho echo : previous.echoes()) {
            oldByTarget.put(echo.targetId(), echo);
        }
        List<RadarEcho> integrated = new ArrayList<>(current.echoes().size());
        for (RadarEcho echo : current.echoes()) {
            RadarEcho old = oldByTarget.get(echo.targetId());
            if (old == null) {
                integrated.add(echo);
                continue;
            }
            double power = alpha * echo.receivedPower() + (1.0 - alpha) * old.receivedPower();
            double reflectedPower = alpha * echo.reflectedPower()
                    + (1.0 - alpha) * old.reflectedPower();
            double reflectedRange = echo.reflectedPower() > 0.0
                    ? echo.reflectedRange()
                    : old.reflectedRange();
            integrated.add(echo.withReceivedPowers(
                    power, reflectedPower, effectiveNoisePower(echo, query), reflectedRange
            ));
        }
        integrated.sort(java.util.Comparator.comparingDouble(RadarEcho::receivedPower).reversed()
                .thenComparing(RadarEcho::targetId));
        return new RadarQueryResult(
                current.radarId(), integrated,
                current.candidateCount(), current.targetsEvaluated(),
                current.occlusionRaysUsed(), current.visibilityCacheHits(),
                current.worldVersion(), current.terrainVersion(), current.dynamicVersion(), current.radarVersion(),
                current.detections(),
                current.quality(),
                current.beamRangeProfile()
        );
    }

    private static double effectiveNoisePower(RadarEcho echo, RadarQuery query) {
        if (echo.receivedPower() > 0.0 && echo.snr() > 0.0) {
            return echo.receivedPower() / echo.snr();
        }
        return query.receiverNoisePower() * query.sensorProfile().receiverNoiseMultiplier();
    }

    private static long saturatingAdd(long left, long right) {
        if (Long.MAX_VALUE - left < right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    /** Quantized PPI cell: azimuth/elevation are bucketed by the current beam half-widths. */
    public record CellKey(int azCell, int elCell, int rangeBin) {
    }

    private record State(long sequence, long nextScanNanos, RadarQueryResult result) {
    }

    private static final class Slot {
        private State state;
        private final Map<CellKey, Double> persistent = new HashMap<>();
        private long lastScanNanos;
    }
}
