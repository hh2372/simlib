package com.verr1.simlib.core.event;

import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/**
 * Bounded, lock-free, multi-producer single-drain event queue held once per world. Event
 * producers (worker thread, query callers, parallel segments) only {@link #emit} — a
 * fire-and-forget offer that never blocks. The platform layer {@link #drain}s the bus at a
 * known tick boundary on the game main thread and dispatches to its own listener registry.
 *
 * <p>When the queue is full the event is dropped and counted (same policy as dropped world
 * updates): a stalled consumer must never back-pressure the sensor pipeline.</p>
 */
public final class SimlibEventBus {
    public static final int DEFAULT_CAPACITY = 4096;

    private final ConcurrentLinkedQueue<SimlibEvent> queue = new ConcurrentLinkedQueue<>();
    // ConcurrentLinkedQueue.size() is an O(n) traversal; this counter keeps the capacity
    // check and pendingEvents() O(1). It is a best-effort mirror of the queue size (a
    // concurrent clear() can make it drift by one, which the floored decrement absorbs).
    private final AtomicInteger size = new AtomicInteger();
    private final LongAdder dropped = new LongAdder();
    private final int capacity;

    public SimlibEventBus() {
        this(DEFAULT_CAPACITY);
    }

    public SimlibEventBus(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    /** Offers one event without blocking; returns false (and counts a drop) when full. */
    public boolean emit(SimlibEvent event) {
        Objects.requireNonNull(event, "event");
        if (size.incrementAndGet() > capacity) {
            decrementSize();
            dropped.increment();
            return false;
        }
        queue.offer(event);
        return true;
    }

    /**
     * Removes every queued event and hands it to {@code sink} in FIFO order. Called by the
     * platform layer on the game main thread; core itself never invokes listeners here.
     *
     * @return number of events delivered
     */
    public int drain(Consumer<SimlibEvent> sink) {
        Objects.requireNonNull(sink, "sink");
        int delivered = 0;
        SimlibEvent event;
        while ((event = queue.poll()) != null) {
            decrementSize();
            sink.accept(event);
            delivered++;
        }
        return delivered;
    }

    /** Events dropped because the queue was full. */
    public long droppedEvents() {
        return dropped.sum();
    }

    public int pendingEvents() {
        return size.get();
    }

    public void clear() {
        queue.clear();
        size.set(0);
    }

    private void decrementSize() {
        size.updateAndGet(current -> current > 0 ? current - 1 : 0);
    }
}
