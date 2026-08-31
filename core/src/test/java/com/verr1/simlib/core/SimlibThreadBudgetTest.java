package com.verr1.simlib.core;

import com.verr1.simlib.core.world.LodParallelism;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimlibThreadBudgetTest {

    @AfterEach
    void restoreDefaults() {
        SimlibThreadBudget.webServerActive(false);
        SimlibThreadBudget.configure(SimlibThreadBudget.DEFAULT_TOTAL);
        LodParallelism.reapplyBudget();
    }

    @Test
    void defaultBudgetIsEightAndQueryPoolGetsEverythingLeft() {
        SimlibThreadBudget.configure(0);

        assertEquals(8, SimlibThreadBudget.total());
        assertEquals(1, SimlibThreadBudget.updateWorkerThreads());
        assertEquals(1, SimlibThreadBudget.terrainSaveThreads());
        assertEquals(2, SimlibThreadBudget.webRequestThreads());
        // 8 - 1 update - 1 save, web inactive -> all remainder to queries
        assertEquals(6, SimlibThreadBudget.queryWorkers());
    }

    @Test
    void activeWebServerTakesItsShareBackFromQueries() {
        SimlibThreadBudget.configure(8);
        SimlibThreadBudget.webServerActive(true);

        assertEquals(2, SimlibThreadBudget.webRequestThreads());
        assertEquals(4, SimlibThreadBudget.queryWorkers());

        SimlibThreadBudget.webServerActive(false);
        assertEquals(6, SimlibThreadBudget.queryWorkers());
    }

    @Test
    void largerBudgetScalesWebShareAndHandsRemainderToQueries() {
        SimlibThreadBudget.configure(16);

        assertEquals(4, SimlibThreadBudget.webRequestThreads());
        assertEquals(14, SimlibThreadBudget.queryWorkers());

        SimlibThreadBudget.webServerActive(true);
        assertEquals(10, SimlibThreadBudget.queryWorkers());
    }

    @Test
    void tinyBudgetClampsUpAndQueriesNeverStarve() {
        SimlibThreadBudget.configure(1);

        assertEquals(SimlibThreadBudget.MIN_TOTAL, SimlibThreadBudget.total());
        assertEquals(1, SimlibThreadBudget.queryWorkers());

        SimlibThreadBudget.webServerActive(true);
        assertEquals(1, SimlibThreadBudget.queryWorkers());
    }

    @Test
    void parallelPoolFollowsBudgetRebalance() {
        int cpuCap = Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors() - 2));
        SimlibThreadBudget.configure(8);
        SimlibThreadBudget.webServerActive(false);
        LodParallelism.reapplyBudget();
        int expectedWide = Math.max(1, Math.min(SimlibThreadBudget.queryWorkers(), cpuCap));
        assertEquals(expectedWide, LodParallelism.workerCount());

        SimlibThreadBudget.configure(4);
        int expectedNarrow = Math.max(1, Math.min(SimlibThreadBudget.queryWorkers(), cpuCap));
        assertEquals(expectedNarrow, LodParallelism.workerCount());
        assertTrue(expectedNarrow <= expectedWide);
    }

    @Test
    void changeListenersFireOnRebalance() {
        AtomicInteger notifications = new AtomicInteger();
        Runnable listener = notifications::incrementAndGet;
        SimlibThreadBudget.addChangeListener(listener);
        try {
            SimlibThreadBudget.configure(12);
            SimlibThreadBudget.webServerActive(true);
            assertEquals(2, notifications.get());

            // no-op transitions must not notify
            SimlibThreadBudget.webServerActive(true);
            SimlibThreadBudget.configure(12);
            assertEquals(2, notifications.get());
        } finally {
            SimlibThreadBudget.removeChangeListener(listener);
        }
    }

    @Test
    void summaryReportsAllocation() {
        SimlibThreadBudget.configure(8);
        SimlibThreadBudget.webServerActive(false);

        String summary = SimlibThreadBudget.summary();
        assertTrue(summary.contains("total=8"));
        assertTrue(summary.contains("query=6"));
        assertTrue(summary.contains("web=0(off)"));
        assertFalse(summary.contains("query=8"));
    }
}
