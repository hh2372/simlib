package com.verr1.simlib.core.world;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class LodParallelismByWorkerTest {
    private int previousWorkers;

    @BeforeEach
    void savePoolConfiguration() {
        previousWorkers = LodParallelism.workerCount();
    }

    @AfterEach
    void restorePoolConfiguration() {
        LodParallelism.configure(previousWorkers > 0, previousWorkers);
    }

    @Test
    void groupsCoverEveryItemOnceAndFollowActualWorkerCount() {
        for (int workers : new int[]{2, 6, 10}) {
            LodParallelism.configure(true, workers);
            CountDownLatch entered = new CountDownLatch(workers);
            var byThread = new ConcurrentHashMap<Long, List<Integer>>();
            List<Integer> items = IntStream.range(0, 100).boxed().toList();
            List<Integer> results = LodParallelism.mapOrderedCostAwareByWorker(
                    items, 8, item -> 1, 1, (index, item) -> {
                        List<Integer> group = byThread.computeIfAbsent(Thread.currentThread().getId(), ignored -> {
                            entered.countDown();
                            await(entered);
                            return new ArrayList<>();
                        });
                        group.add(index);
                        return item * 2;
                    });
            assertEquals(items.stream().map(item -> item * 2).toList(), results);
            assertEquals(workers, byThread.size());
            List<List<Integer>> groups = byThread.values().stream()
                    .sorted((a, b) -> Integer.compare(a.get(0), b.get(0))).toList();
            for (int group = 0; group < workers; group++) {
                assertEquals(IntStream.range(group * 100 / workers, (group + 1) * 100 / workers)
                        .boxed().toList(), groups.get(group));
            }
        }
    }

    @Test
    void smallExpensiveBatchUsesOnlyNonemptyGroups() {
        LodParallelism.configure(true, 6);
        CountDownLatch entered = new CountDownLatch(3);
        var threads = ConcurrentHashMap.<Long>newKeySet();
        List<Integer> result = LodParallelism.mapOrderedCostAwareByWorker(
                List.of(0, 1, 2), 8, item -> 1000, 12, (index, item) -> {
                    threads.add(Thread.currentThread().getId());
                    entered.countDown();
                    await(entered);
                    return item;
                });
        assertEquals(List.of(0, 1, 2), result);
        assertEquals(3, threads.size());
    }

    @Test
    void nestedRayAndWorkerMappingsStayOnTheOuterWorker() {
        LodParallelism.configure(true, 6);
        CountDownLatch entered = new CountDownLatch(6);
        LodParallelism.mapOrderedCostAwareByWorker(
                IntStream.range(0, 6).boxed().toList(), 0, item -> 1000, 1, (index, item) -> {
                    entered.countDown();
                    await(entered);
                    long outerThread = Thread.currentThread().getId();
                    List<Integer> rays = IntStream.range(0, 100).boxed().toList();
                    assertTrue(LodParallelism.mapOrdered(rays, 0,
                            (rayIndex, ray) -> Thread.currentThread().getId()).stream()
                            .allMatch(thread -> thread == outerThread));
                    assertTrue(LodParallelism.mapOrderedCostAwareByWorker(rays, 0, ray -> 1000, 1,
                            (rayIndex, ray) -> Thread.currentThread().getId()).stream()
                            .allMatch(thread -> thread == outerThread));
                    return item;
                });
    }

    @Test
    void emptySingleCheapAndDisabledBatchesKeepCallerPath() {
        LodParallelism.configure(true, 6);
        long caller = Thread.currentThread().getId();
        assertEquals(List.of(), LodParallelism.mapOrderedCostAwareByWorker(
                List.of(), 8, item -> 1000, 1, (index, item) -> fail("empty batch invoked mapper")));
        assertEquals(List.of(caller), LodParallelism.mapOrderedCostAwareByWorker(
                List.of(1), 8, item -> 1000, 1, (index, item) -> Thread.currentThread().getId()));
        assertEquals(List.of(caller, caller), LodParallelism.mapOrderedCostAwareByWorker(
                List.of(1, 2), 8, item -> 1, 12, (index, item) -> Thread.currentThread().getId()));
        LodParallelism.configure(false, 0);
        assertEquals(List.of(caller, caller, caller), LodParallelism.mapOrderedCostAwareByWorker(
                List.of(1, 2, 3), 0, item -> 1000, 1, (index, item) -> Thread.currentThread().getId()));
    }

    @Test
    void infraredBatchMatchesSerialImagesOrderVersionsAndQuality() {
        LodWorld serialWorld = scene();
        LodWorld parallelWorld = scene();
        List<IrSeekerFrameQuery> queries = IntStream.range(0, 17).mapToObj(i -> new IrSeekerFrameQuery(
                "seeker-" + i, new Vec3d(i - 8, 0, 0), new Vec3d(0, 0, 1), new Vec3d(0, 1, 0),
                Math.toRadians(30), 500, 16, 16, 8, 16, 256, null, .5)).toList();
        LodParallelism.configure(false, 0);
        List<IrSeekerFrameResult> serial = serialWorld.queryIrSeekerFrames(queries);
        LodParallelism.configure(true, 6);
        List<IrSeekerFrameResult> parallel = parallelWorld.queryIrSeekerFrames(queries);
        for (int i = 0; i < queries.size(); i++) {
            IrSeekerFrameResult expected = serial.get(i), actual = parallel.get(i);
            assertEquals(queries.get(i).seekerId(), actual.seekerId());
            assertArrayEquals(expected.radiance(), actual.radiance());
            assertArrayEquals(expected.background(), actual.background());
            assertEquals(expected.targetsConsidered(), actual.targetsConsidered());
            assertEquals(expected.samplesProjected(), actual.samplesProjected());
            assertEquals(expected.occlusionRaysUsed(), actual.occlusionRaysUsed());
            assertEquals(expected.quality(), actual.quality());
            assertEquals(expected.worldVersion(), actual.worldVersion());
            assertEquals(expected.terrainVersion(), actual.terrainVersion());
            assertEquals(expected.dynamicVersion(), actual.dynamicVersion());
        }
    }

    private static LodWorld scene() {
        LodWorld world = new LodWorld("worker-batch", 4, () -> {});
        SixFaceSignalTexture texture = SixFaceSignalTexture.blank(2);
        texture.fillUniformTemperature(388, 0, true);
        world.putPhysicalEntity(new PhysicalCubeEntity("hot", PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(new Vec3d(-4, -4, -4), new Vec3d(4, 4, 4)),
                BodyTransformSnapshot.identity(new Vec3d(0, 0, 100)), texture));
        world.replaceTerrainHeightFieldForSimulation(FlatHeightField.build(List.of(
                new LodTerrainCell(0, 3, 0, 0, 0, LodTerrainCell.Type.SOLID,
                        1, 1, 1, 0, 3, 1, 0xff))));
        return world;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "not all worker groups started");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
