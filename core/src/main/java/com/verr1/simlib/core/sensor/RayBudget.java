package com.verr1.simlib.core.sensor;

import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe hard budget shared by every geometric ray in one sensor query. */
public final class RayBudget {
    private final int limit;
    private final AtomicInteger used = new AtomicInteger();

    public RayBudget(int limit) {
        this.limit = Math.max(0, limit);
    }

    public int limit() {
        return limit;
    }

    public int used() {
        return used.get();
    }

    public int remaining() {
        return Math.max(0, limit - used());
    }

    public boolean tryAcquire() {
        while (true) {
            int current = used.get();
            if (current >= limit) {
                return false;
            }
            if (used.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }
}
