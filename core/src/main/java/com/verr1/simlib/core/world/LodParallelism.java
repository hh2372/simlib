package com.verr1.simlib.core.world;

import com.verr1.simlib.core.SimlibThreadBudget;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Predicate;

public final class LodParallelism {
    private static final String ENABLED_PROPERTY = "simlib.lod.parallel";
    private static final String WORKERS_PROPERTY = "simlib.lod.parallelWorkers";
    /** Absolute cap; auto mode resolves from {@link SimlibThreadBudget#queryWorkers()} first. */
    private static final int DEFAULT_MAX_WORKERS = 8;
    /** Smaller ranges let workers steal around unusually long rays or expensive sensor queries. */
    private static final int TASKS_PER_WORKER = 4;

    private static final Object LOCK = new Object();
    private static volatile ForkJoinPool pool;
    private static volatile int workerCount;

    static {
        boolean enabled = Boolean.parseBoolean(System.getProperty(ENABLED_PROPERTY, "true"));
        int workers = parseWorkers(System.getProperty(WORKERS_PROPERTY, "0"));
        configure(enabled, workers);
    }

    private LodParallelism() {
    }

    public static void configure(boolean enabled, int requestedWorkers) {
        int selectedWorkers = enabled ? selectedWorkers(requestedWorkers) : 0;
        synchronized (LOCK) {
            if (selectedWorkers == workerCount) {
                return;
            }
            ForkJoinPool oldPool = pool;
            pool = selectedWorkers > 1 ? createPool(selectedWorkers) : null;
            workerCount = selectedWorkers;
            if (oldPool != null) {
                oldPool.shutdown();
            }
        }
    }

    /**
     * Re-resolves the pool after a {@link SimlibThreadBudget} change, re-reading the
     * {@code simlib.lod.parallel}/{@code simlib.lod.parallelWorkers} overrides so an explicit
     * pin still wins over the budget.
     */
    public static void reapplyBudget() {
        configure(
                Boolean.parseBoolean(System.getProperty(ENABLED_PROPERTY, "true")),
                parseWorkers(System.getProperty(WORKERS_PROPERTY, "0"))
        );
    }

    public static void shutdown() {
        synchronized (LOCK) {
            ForkJoinPool oldPool = pool;
            pool = null;
            workerCount = 0;
            if (oldPool != null) {
                oldPool.shutdown();
            }
        }
    }

    public static boolean enabled() {
        return pool != null && workerCount > 1;
    }

    public static int workerCount() {
        return workerCount;
    }

    public static String summary() {
        return enabled()
                ? workerCount + " workers (cpu=" + Runtime.getRuntime().availableProcessors() + ")"
                : "off";
    }

    public static boolean shouldParallelize(int itemCount, int minItems) {
        int workers = workerCount;
        return pool != null && workers > 1 && itemCount >= Math.max(minItems, workers * 2);
    }

    public static <T, R> List<R> mapOrdered(
            List<T> items,
            int minItems,
            BiFunction<Integer, T, R> mapper
    ) {
        return mapOrdered(items, minItems, Integer.MAX_VALUE, mapper);
    }

    public static <T, R> List<R> mapOrdered(
            List<T> items,
            int minItems,
            int maxParallelTasks,
            BiFunction<Integer, T, R> mapper
    ) {
        return mapOrderedCostAware(items, minItems, maxParallelTasks, null, 0, mapper);
    }

    /**
     * Cost-aware variant: a batch also runs in parallel when the estimated total cost
     * reaches {@code costThreshold} units, even below the item-count threshold — a few
     * expensive items (e.g. high-resolution IR frames) then still spread across workers
     * instead of serializing on the caller. Single-item batches always stay sequential
     * so their own inner ray batches keep the pool.
     */
    public static <T, R> List<R> mapOrderedCostAware(
            List<T> items,
            int minItems,
            int maxParallelTasks,
            java.util.function.ToIntFunction<T> costEstimator,
            int costThreshold,
            BiFunction<Integer, T, R> mapper
    ) {
        return mapOrderedCostAware(items, minItems, maxParallelTasks, costEstimator,
                costThreshold, mapper, false);
    }

    /**
     * Cost-aware batch mapping with one contiguous, equally sized group per pool worker.
     * Groups differ by at most one item and execute their items sequentially. Nested
     * mappings stay sequential on that worker; a single-item batch keeps the caller path.
     * Unlike the general mapper, this does not create extra stealable groups per worker.
     */
    public static <T, R> List<R> mapOrderedCostAwareByWorker(
            List<T> items,
            int minItems,
            java.util.function.ToIntFunction<T> costEstimator,
            int costThreshold,
            BiFunction<Integer, T, R> mapper
    ) {
        return mapOrderedCostAware(items, minItems, Integer.MAX_VALUE, costEstimator,
                costThreshold, mapper, true);
    }

    private static <T, R> List<R> mapOrderedCostAware(
            List<T> items,
            int minItems,
            int maxParallelTasks,
            java.util.function.ToIntFunction<T> costEstimator,
            int costThreshold,
            BiFunction<Integer, T, R> mapper,
            boolean oneGroupPerWorker
    ) {
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(mapper, "mapper");
        int size = items.size();
        Object[] results = new Object[size];
        int parallelWorkers = Math.max(1, Math.min(workerCount, maxParallelTasks));
        // Parallelizing the outer batch disables inner per-item ray parallelism (nested
        // batches run sequentially on their worker), which is a loss for a few very
        // expensive items. Cost-aware split: cheap totals need enough items to feed the
        // pool; only a truly large total justifies parallelism below the worker count.
        int totalCost = estimatedCost(items, costEstimator);
        boolean parallel = pool != null
                && ForkJoinTask.getPool() != pool
                && parallelWorkers > 1
                && size > 1
                && (size >= Math.max(minItems, parallelWorkers * 2)
                        || totalCost >= costThreshold * 8L
                        || (size >= parallelWorkers && totalCost >= costThreshold));
        if (parallel) {
            runRanges(size, maxParallelTasks, oneGroupPerWorker, (start, end) -> {
                for (int i = start; i < end; i++) {
                    results[i] = mapper.apply(i, items.get(i));
                }
            });
        } else {
            for (int i = 0; i < size; i++) {
                results[i] = mapper.apply(i, items.get(i));
            }
        }
        List<R> mapped = new ArrayList<>(size);
        for (Object result : results) {
            @SuppressWarnings("unchecked")
            R value = (R) result;
            mapped.add(value);
        }
        return List.copyOf(mapped);
    }

    private static <T> int estimatedCost(List<T> items, java.util.function.ToIntFunction<T> costEstimator) {
        if (costEstimator == null) {
            return 0;
        }
        int total = 0;
        for (T item : items) {
            total += Math.max(0, costEstimator.applyAsInt(item));
        }
        return total;
    }

    public static <T> long count(List<T> items, int minItems, Predicate<T> predicate) {
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(predicate, "predicate");
        int size = items.size();
        if (!shouldParallelize(size, minItems)) {
            long count = 0L;
            for (T item : items) {
                if (predicate.test(item)) {
                    count++;
                }
            }
            return count;
        }

        ForkJoinPool currentPool = pool;
        if (currentPool == null) {
            return count(items, Integer.MAX_VALUE, predicate);
        }
        int chunks = plannedTaskCount(size, workerCount, Integer.MAX_VALUE);
        int chunkSize = (size + chunks - 1) / chunks;
        List<ForkJoinTask<Long>> tasks = new ArrayList<>(chunks);
        for (int chunk = 0; chunk < chunks; chunk++) {
            int start = chunk * chunkSize;
            int end = Math.min(size, start + chunkSize);
            if (start >= end) {
                break;
            }
            tasks.add(currentPool.submit(() -> {
                long count = 0L;
                for (int i = start; i < end; i++) {
                    if (predicate.test(items.get(i))) {
                        count++;
                    }
                }
                return count;
            }));
        }
        long total = 0L;
        for (ForkJoinTask<Long> task : tasks) {
            total += task.join();
        }
        return total;
    }

    private static void runRanges(int size, int maxParallelTasks, boolean oneGroupPerWorker, RangeTask task) {
        ForkJoinPool currentPool = pool;
        if (currentPool == null) {
            task.run(0, size);
            return;
        }
        int chunks = oneGroupPerWorker ? Math.min(size, currentPool.getParallelism())
                : plannedTaskCount(size, workerCount, maxParallelTasks);
        int chunkSize = (size + chunks - 1) / chunks;
        List<ForkJoinTask<?>> tasks = new ArrayList<>(chunks);
        for (int chunk = 0; chunk < chunks; chunk++) {
            int start = oneGroupPerWorker ? (int) ((long) chunk * size / chunks) : chunk * chunkSize;
            int end = oneGroupPerWorker ? (int) ((long) (chunk + 1) * size / chunks)
                    : Math.min(size, start + chunkSize);
            if (start >= end) {
                break;
            }
            tasks.add(currentPool.submit(() -> task.run(start, end)));
        }
        for (ForkJoinTask<?> submitted : tasks) {
            submitted.join();
        }
    }

    static int plannedTaskCount(int itemCount, int workers, int maxParallelTasks) {
        if (itemCount <= 0) {
            return 0;
        }
        long balancedTasks = (long) Math.max(1, workers) * TASKS_PER_WORKER;
        int taskLimit = Math.max(1, maxParallelTasks);
        return (int) Math.min(itemCount, Math.min(balancedTasks, taskLimit));
    }

    private static ForkJoinPool createPool(int workers) {
        AtomicInteger counter = new AtomicInteger();
        return new ForkJoinPool(
                workers,
                pool -> {
                    ForkJoinWorkerThread thread = new ForkJoinWorkerThread(pool) {};
                    thread.setName("simlib-lod-" + counter.incrementAndGet());
                    thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
                    return thread;
                },
                null,
                false
        );
    }

    private static int selectedWorkers(int requestedWorkers) {
        if (requestedWorkers > 0) {
            return requestedWorkers;
        }
        int budgeted = SimlibThreadBudget.queryWorkers();
        return Math.max(1, Math.min(budgeted, defaultWorkerCount(Runtime.getRuntime().availableProcessors())));
    }

    static int defaultWorkerCount(int availableProcessors) {
        int reservedForGameAndRuntime = Math.max(1, availableProcessors - 2);
        return Math.min(DEFAULT_MAX_WORKERS, reservedForGameAndRuntime);
    }

    private static int parseWorkers(String value) {
        try {
            return Math.max(0, Integer.parseInt(value));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    @FunctionalInterface
    private interface RangeTask {
        void run(int startInclusive, int endExclusive);
    }
}
