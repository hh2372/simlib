package com.verr1.simlib.core;

import com.verr1.simlib.core.world.LodParallelism;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Whole-mod thread budget. Every long-lived thread owned by SimLib counts against a single
 * configurable total (system property {@code simlib.lod.totalThreads}, default 8, minimum 3).
 *
 * <p>Allocation policy ({@link #rebalance()} recomputes on every change):
 * <ul>
 *   <li>update worker ({@code LodWorldServer}) — fixed {@link #updateWorkerThreads()} = 1, never yielded;</li>
 *   <li>terrain save ({@code LodTerrainFileStore}) — fixed {@link #terrainSaveThreads()} = 1, never yielded;</li>
 *   <li>debug web request pool ({@code LodDebugWebServer}) — {@link #webRequestThreads()} = clamp(total/4, 1..4),
 *       only counted while the web server is actually running ({@link #webServerActive(boolean)});</li>
 *   <li>sensor-query workers ({@code LodParallelism} fork-join pool) — everything that remains
 *       ({@link #queryWorkers()}), capped by CPU headroom inside {@code LodParallelism}.</li>
 * </ul>
 *
 * <p>Explicit overrides keep working: {@code simlib.lod.parallelWorkers} still pins the query pool
 * size directly, and {@code simlib.lod.parallel=false} still disables it entirely. Transient debug
 * tools (guidance live tick) and the 1–2 web accept threads stay outside the budget by design.
 */
public final class SimlibThreadBudget {
    public static final String TOTAL_PROPERTY = "simlib.lod.totalThreads";
    public static final int DEFAULT_TOTAL = 8;
    /** 1 update worker + 1 terrain save + at least 1 query worker must always fit. */
    public static final int MIN_TOTAL = 3;

    private static final Object LOCK = new Object();
    private static volatile int total = clamp(System.getProperty(TOTAL_PROPERTY));
    private static volatile boolean webActive = false;
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private SimlibThreadBudget() {
    }

    /** Current whole-mod thread total (default {@value #DEFAULT_TOTAL}). */
    public static int total() {
        return total;
    }

    /** Fixed reservation for the {@code LodWorldServer} update worker. */
    public static int updateWorkerThreads() {
        return 1;
    }

    /** Fixed reservation for the {@code LodTerrainFileStore} save executor. */
    public static int terrainSaveThreads() {
        return 1;
    }

    /** Whether the debug web server currently counts against the budget. */
    public static boolean webServerActive() {
        return webActive;
    }

    /** Request-pool share granted to the debug web server whenever it is active. */
    public static int webRequestThreads() {
        return Math.max(1, Math.min(4, total / 4));
    }

    /** Everything left after fixed reservations (and the web share while active) goes to query workers. */
    public static int queryWorkers() {
        int remaining = total - updateWorkerThreads() - terrainSaveThreads();
        if (webActive) {
            remaining -= webRequestThreads();
        }
        return Math.max(1, remaining);
    }

    /**
     * Sets the whole-mod total. Values &le; 0 restore {@link #DEFAULT_TOTAL}; anything below
     * {@link #MIN_TOTAL} is clamped up. No-op when the clamped value is unchanged.
     */
    public static void configure(int requestedTotal) {
        int clamped;
        synchronized (LOCK) {
            clamped = requestedTotal <= 0 ? DEFAULT_TOTAL : Math.max(MIN_TOTAL, requestedTotal);
            if (clamped == total) {
                return;
            }
            total = clamped;
        }
        rebalance();
    }

    /** Parses and applies the {@link #TOTAL_PROPERTY} value (or the default when absent/invalid). */
    public static void configureFromProperty() {
        configure(parse(System.getProperty(TOTAL_PROPERTY)));
    }

    /** Called by the debug web server on start/stop so its share is granted/returned. */
    public static void webServerActive(boolean active) {
        synchronized (LOCK) {
            if (webActive == active) {
                return;
            }
            webActive = active;
        }
        rebalance();
    }

    /** Change listeners run after every successful rebalance (e.g. the web server resizing its pool). */
    public static void addChangeListener(Runnable listener) {
        LISTENERS.add(listener);
    }

    public static void removeChangeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }

    public static String summary() {
        return "total=" + total
                + " update=" + updateWorkerThreads()
                + " save=" + terrainSaveThreads()
                + " web=" + (webActive ? webRequestThreads() : "0(off)")
                + " query=" + queryWorkers()
                + " pool=" + LodParallelism.summary();
    }

    private static void rebalance() {
        LodParallelism.reapplyBudget();
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    }

    private static int clamp(String raw) {
        int parsed = parse(raw);
        return parsed <= 0 ? DEFAULT_TOTAL : Math.max(MIN_TOTAL, parsed);
    }

    private static int parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
