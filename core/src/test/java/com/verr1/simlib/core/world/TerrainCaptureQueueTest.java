package com.verr1.simlib.core.world;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerrainCaptureQueueTest {
    @Test void boundedRefreshReprioritizesWithoutScanningTheBacklog() {
        var calls = new AtomicInteger();
        var player = new AtomicInteger(0);
        var queue = new TerrainCaptureQueue<Integer>(x -> {
            calls.incrementAndGet();
            return Math.abs(x - player.get());
        });
        for (int i = 0; i < 5000; i++) queue.add(i);
        assertEquals(0, queue.poll());
        player.set(12);
        calls.set(0);
        queue.refresh(16);
        assertEquals(12, queue.poll());
        assertEquals(16, calls.get());
        assertEquals(4998, queue.size());
    }

    @Test void captureTimingCombinesSlicesAndExpiresOldSamples() {
        var timings = new CaptureTimings();
        for (int i = 1; i <= 100; i++) timings.record(i, i, 198);
        assertEquals(198, timings.p99Nanos());
        assertTrue(timings.summary().contains("captureOverruns=1"));
        for (int i = 0; i < 512; i++) timings.record(1, 2, 198);
        assertEquals(3, timings.p99Nanos());
        timings.clear();
        assertEquals(0, timings.p99Nanos());
        assertTrue(timings.summary().contains("captureOverruns=0"));
    }

    @Test void retriesRemovalAndSaveResetPreserveFifoWithinBands() {
        var queue = new TerrainCaptureQueue<Integer>(x -> Integer.MAX_VALUE);
        queue.add(1);
        queue.add(2);
        queue.add(1);
        queue.add(3);
        queue.refresh(2);
        assertEquals(1, queue.poll());
        queue.add(1);
        queue.remove(2);
        assertFalse(queue.contains(2));
        assertEquals(3, queue.poll());
        queue.clear();
        assertNull(queue.poll());
        assertEquals(0, queue.size());
    }
}
