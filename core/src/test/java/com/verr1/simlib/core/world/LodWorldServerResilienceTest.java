package com.verr1.simlib.core.world;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodWorldServerResilienceTest {
    @Test
    void outOfMemoryErrorDuringUpdateDoesNotKillWorkerAndLaterUpdatesStillRun() throws Exception {
        LodWorldServer server = LodWorldServer.createDefault();
        try {
            server.start();
            CountDownLatch laterRan = new CountDownLatch(1);
            AtomicBoolean laterExecuted = new AtomicBoolean(false);
            assertTrue(server.submit(engine -> {
                throw new OutOfMemoryError("simulated terrain blowup");
            }));
            assertTrue(server.submit(engine -> {
                laterExecuted.set(true);
                laterRan.countDown();
            }));
            assertTrue(laterRan.await(10, TimeUnit.SECONDS));
            assertTrue(laterExecuted.get());
            LodWorldServer.Stats stats = server.stats();
            assertTrue(stats.workerAlive(), "worker must stay alive after an Error");
            assertEquals(1, stats.failedUpdates());
            assertTrue(stats.lastFailure().contains("OutOfMemoryError"));
            assertTrue(stats.formatDebugLine().contains("OutOfMemoryError"));
        } finally {
            server.close();
        }
    }

    @Test
    void runtimeExceptionDuringUpdateIsCountedAndDoesNotStopTheLoop() throws Exception {
        LodWorldServer server = LodWorldServer.createDefault();
        try {
            server.start();
            CountDownLatch laterRan = new CountDownLatch(1);
            assertTrue(server.submit(engine -> {
                throw new IllegalStateException("simulated bad update");
            }));
            assertTrue(server.submit(engine -> laterRan.countDown()));
            assertTrue(laterRan.await(10, TimeUnit.SECONDS));
            LodWorldServer.Stats stats = server.stats();
            assertTrue(stats.workerAlive());
            assertEquals(1, stats.failedUpdates());
            assertTrue(stats.lastFailure().contains("IllegalStateException"));
        } finally {
            server.close();
        }
    }

    @Test
    void ensureWorkerAliveDoesNotReviveAStoppedServer() {
        LodWorldServer server = LodWorldServer.createDefault();
        server.start();
        server.stop();
        assertFalse(server.ensureWorkerAlive());
        server.close();
    }

    @Test
    void ensureWorkerAliveRestartsADeadWorkerWhileRunning() throws Exception {
        LodWorldServer server = LodWorldServer.createDefault();
        try {
            server.start();
            Field workerField = LodWorldServer.class.getDeclaredField("worker");
            workerField.setAccessible(true);
            Thread dead = new Thread(() -> { });
            dead.start();
            dead.join();
            workerField.set(server, dead);
            assertFalse(server.stats().workerAlive());
            assertTrue(server.ensureWorkerAlive());
            assertEquals(1L, server.stats().workerRestarts());
            assertTrue(server.stats().workerAlive());
        } finally {
            server.close();
        }
    }
}
