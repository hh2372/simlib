package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RadarScanSchedulerConcurrencyTest {
    @Test
    void differentRadarsMayExecuteTheirQueriesConcurrently() throws Exception {
        RadarScanScheduler scheduler = new RadarScanScheduler();
        CountDownLatch enteredQueries = new CountDownLatch(2);
        CountDownLatch releaseQueries = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<RadarScanResult> first = executor.submit(() -> scheduler.scan(
                    request("radar-a"),
                    () -> queryResult("radar-a", enteredQueries, releaseQueries)
            ));
            Future<RadarScanResult> second = executor.submit(() -> scheduler.scan(
                    request("radar-b"),
                    () -> queryResult("radar-b", enteredQueries, releaseQueries)
            ));

            try {
                assertTrue(
                        enteredQueries.await(2, TimeUnit.SECONDS),
                        "different radar IDs must not share one query-duration lock"
                );
            } finally {
                releaseQueries.countDown();
            }

            assertEquals("radar-a", first.get(2, TimeUnit.SECONDS).radarId());
            assertEquals("radar-b", second.get(2, TimeUnit.SECONDS).radarId());
        } finally {
            releaseQueries.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void clearIsABarrierForAnInFlightScan() throws Exception {
        RadarScanScheduler scheduler = new RadarScanScheduler();
        CountDownLatch enteredQuery = new CountDownLatch(1);
        CountDownLatch releaseQuery = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<RadarScanResult> scan = executor.submit(() -> scheduler.scan(
                    request("radar-a"),
                    () -> queryResult("radar-a", enteredQuery, releaseQuery)
            ));
            assertTrue(enteredQuery.await(2, TimeUnit.SECONDS));

            Future<?> clear = executor.submit(scheduler::clear);
            assertThrows(TimeoutException.class, () -> clear.get(100, TimeUnit.MILLISECONDS));

            releaseQuery.countDown();
            assertEquals(1L, scan.get(2, TimeUnit.SECONDS).sequence());
            clear.get(2, TimeUnit.SECONDS);

            RadarScanResult reset = scheduler.scan(
                    request("radar-a"),
                    () -> queryResult(
                            "radar-a", new CountDownLatch(0), new CountDownLatch(0)
                    )
            );
            assertEquals(1L, reset.sequence());
        } finally {
            releaseQuery.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void querySupplierReentryFailsInsteadOfDeadlocking() {
        RadarScanScheduler scheduler = new RadarScanScheduler();

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> scheduler.scan(request("radar-a"), () -> {
                    scheduler.clear();
                    throw new AssertionError("clear must reject supplier reentry");
                })
        );

        assertTrue(failure.getMessage().contains("must not re-enter"));
    }

    private static RadarScanRequest request(String radarId) {
        RadarQuery query = new RadarQuery(
                radarId,
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(30.0),
                10_000.0,
                1.0,
                0.03
        );
        return new RadarScanRequest(query, 1L, 1L, 1.0);
    }

    private static RadarQueryResult queryResult(
            String radarId,
            CountDownLatch enteredQueries,
            CountDownLatch releaseQueries
    ) {
        enteredQueries.countDown();
        try {
            if (!releaseQueries.await(2, TimeUnit.SECONDS)) {
                throw new AssertionError("test query was not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
        return new RadarQueryResult(
                radarId, List.of(),
                0, 0, 0, 0,
                1L, 1L, 1L, 1L
        );
    }
}
