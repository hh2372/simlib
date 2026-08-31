package com.verr1.simlib.core.radar;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SensorMaterialRegistry;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RadarTargetIndexTest {
    private static final BodyBounds SMALL_BOUNDS = new BodyBounds(
            new Vec3d(-1.0, -1.0, -1.0),
            new Vec3d(1.0, 1.0, 1.0)
    );

    @Test
    void targetSpanningManyBucketsAppearsOnlyOnce() {
        List<PhysicalCubeEntity> entities = new ArrayList<>();
        entities.add(entity(
                "wide",
                new BodyBounds(
                        new Vec3d(-70.0, -70.0, -70.0),
                        new Vec3d(70.0, 70.0, 70.0)
                ),
                Vec3d.ZERO
        ));
        addFarFillers(entities, 15);
        RadarTargetIndex index = index(entities);

        List<RadarTargetIndex.Target> candidates = index.candidates(Vec3d.ZERO, 80.0);

        assertEquals(List.of("wide"), ids(candidates));
        assertThrows(UnsupportedOperationException.class, () -> candidates.add(candidates.get(0)));
    }

    @Test
    void narrowQueryKeepsFirstBucketEncounterOrderAndBroadQueryKeepsTargetOrder() {
        List<PhysicalCubeEntity> entities = new ArrayList<>();
        entities.add(entity("positive-first", SMALL_BOUNDS, new Vec3d(70.0, 0.0, 0.0)));
        entities.add(entity("negative-second", SMALL_BOUNDS, new Vec3d(-70.0, 0.0, 0.0)));
        addFarFillers(entities, 14);
        RadarTargetIndex index = index(entities);

        assertEquals(
                List.of("negative-second", "positive-first"),
                ids(index.candidates(Vec3d.ZERO, 80.0))
        );
        assertEquals(
                entities.stream().map(PhysicalCubeEntity::entityId).toList(),
                ids(index.candidates(Vec3d.ZERO, 10_000.0))
        );
    }

    @Test
    void bucketBoundaryIsIncludedWithoutLeakingIntoPreviousBucket() {
        List<PhysicalCubeEntity> entities = new ArrayList<>();
        entities.add(entity(
                "boundary",
                new BodyBounds(
                        new Vec3d(-0.25, -0.25, -0.25),
                        new Vec3d(0.25, 0.25, 0.25)
                ),
                new Vec3d(64.25, 0.0, 0.0)
        ));
        addFarFillers(entities, 6);
        RadarTargetIndex index = index(entities);

        assertEquals(List.of(), ids(index.candidates(Vec3d.ZERO, 63.999)));
        assertEquals(List.of("boundary"), ids(index.candidates(Vec3d.ZERO, 64.0)));
        assertEquals(List.of(), ids(index.candidates(Vec3d.ZERO, -1.0)));
    }

    @Test
    void concurrentQueriesKeepIndependentDeduplicationAndOrder() throws Exception {
        List<PhysicalCubeEntity> entities = new ArrayList<>();
        entities.add(entity("positive-first", SMALL_BOUNDS, new Vec3d(70.0, 0.0, 0.0)));
        entities.add(entity("negative-second", SMALL_BOUNDS, new Vec3d(-70.0, 0.0, 0.0)));
        addFarFillers(entities, 14);
        RadarTargetIndex index = index(entities);
        List<String> expected = List.of("negative-second", "positive-first");

        ExecutorService workers = Executors.newFixedThreadPool(8);
        try {
            List<Future<List<String>>> futures = new ArrayList<>();
            for (int task = 0; task < 128; task++) {
                futures.add(workers.submit(() -> ids(index.candidates(Vec3d.ZERO, 80.0))));
            }
            for (Future<List<String>> future : futures) {
                assertEquals(expected, future.get());
            }
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void largeIndexUsesSparseDeduplicationWithoutChangingOrder() {
        List<PhysicalCubeEntity> entities = new ArrayList<>();
        entities.add(entity("positive-first", SMALL_BOUNDS, new Vec3d(70.0, 0.0, 0.0)));
        entities.add(entity("negative-second", SMALL_BOUNDS, new Vec3d(-70.0, 0.0, 0.0)));
        addFarFillers(entities, 1_023);
        RadarTargetIndex index = index(entities);

        assertEquals(
                List.of("negative-second", "positive-first"),
                ids(index.candidates(Vec3d.ZERO, 80.0))
        );
    }

    private static RadarTargetIndex index(List<PhysicalCubeEntity> entities) {
        RadarSignature signature = RadarSignature.uniform(1.0);
        Map<String, RadarSignature> signatures = new HashMap<>();
        for (PhysicalCubeEntity entity : entities) {
            signatures.put(entity.entityId(), signature);
        }
        return RadarTargetIndex.build(
                entities, signatures, new SensorMaterialRegistry()
        );
    }

    private static PhysicalCubeEntity entity(String id, BodyBounds bounds, Vec3d position) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                bounds,
                BodyTransformSnapshot.identity(position),
                SixFaceSignalTexture.blank(1),
                List.of()
        );
    }

    private static void addFarFillers(List<PhysicalCubeEntity> entities, int count) {
        for (int index = 0; index < count; index++) {
            entities.add(entity(
                    "far-" + index,
                    SMALL_BOUNDS,
                    new Vec3d(1_000.0 + index * 128.0, 1_000.0, 1_000.0)
            ));
        }
    }

    private static List<String> ids(List<RadarTargetIndex.Target> targets) {
        return targets.stream()
                .map(target -> target.entity().entityId())
                .toList();
    }
}
