package com.verr1.simlib.core.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LodParallelismPlanningTest {
    @Test
    void automaticWorkerSelectionLeavesCapacityForTheGameAndCapsLargeMachines() {
        assertEquals(1, LodParallelism.defaultWorkerCount(1));
        assertEquals(1, LodParallelism.defaultWorkerCount(2));
        assertEquals(2, LodParallelism.defaultWorkerCount(4));
        assertEquals(6, LodParallelism.defaultWorkerCount(8));
        assertEquals(8, LodParallelism.defaultWorkerCount(16));
        assertEquals(8, LodParallelism.defaultWorkerCount(32));
    }

    @Test
    void rangePlanningCreatesSeveralStealableTasksPerWorker() {
        assertEquals(16, LodParallelism.plannedTaskCount(1_000, 4, Integer.MAX_VALUE));
        assertEquals(7, LodParallelism.plannedTaskCount(7, 4, Integer.MAX_VALUE));
        assertEquals(3, LodParallelism.plannedTaskCount(1_000, 4, 3));
        assertEquals(0, LodParallelism.plannedTaskCount(0, 4, Integer.MAX_VALUE));
    }
}
