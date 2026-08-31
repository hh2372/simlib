package com.verr1.simlib.core.propagation;

import com.verr1.simlib.core.body.BodyBounds;
import com.verr1.simlib.core.body.BodyTransformSnapshot;
import com.verr1.simlib.core.body.PhysicalCubeEntity;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.surface.SixFaceSignalTexture;
import org.junit.jupiter.api.Test;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicOcclusionIndexTest {
    private static final int GRID_THRESHOLD = 256;
    private static final int HASH_SCRATCH_THRESHOLD = 1025;

    @Test
    void gridQueryDeduplicatesEntitySpanningMultipleBuckets() {
        List<PhysicalCubeEntity> entities = forceGrid(List.of(
                box("wide", new Vec3d(0.0, 0.0, 128.0), 2.0, 2.0, 100.0)
        ));
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(entities);

        OcclusionHit hit = index.hitSegment(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 300.0),
                null,
                null
        );

        assertTrue(hit.blocked());
        assertEquals("wide", hit.occluderId());
        assertEquals(28.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void gridQueryHonorsSourceAndTargetFilters() {
        List<PhysicalCubeEntity> entities = forceGrid(List.of(
                box("source", new Vec3d(0.0, 0.0, 10.0), 1.0, 1.0, 1.0),
                box("target", new Vec3d(0.0, 0.0, 20.0), 1.0, 1.0, 1.0),
                box("blocker", new Vec3d(0.0, 0.0, 30.0), 1.0, 1.0, 1.0)
        ));
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(entities);

        OcclusionHit hit = index.hitSegment(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 40.0),
                "source",
                "target"
        );

        assertEquals("blocker", hit.occluderId());
        assertEquals(29.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void gridQueryHonorsIgnoredEntitySetAcrossRepeatedQueries() {
        List<PhysicalCubeEntity> entities = forceGrid(List.of(
                box("first", new Vec3d(0.0, 0.0, 10.0), 1.0, 1.0, 1.0),
                box("second", new Vec3d(0.0, 0.0, 20.0), 1.0, 1.0, 1.0)
        ));
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(entities);
        Vec3d target = new Vec3d(0.0, 0.0, 30.0);

        OcclusionHit ignoringFirst = index.hitSegment(Vec3d.ZERO, target, Set.of("first"));
        OcclusionHit ignoringSecond = index.hitSegment(Vec3d.ZERO, target, Set.of("second"));

        assertEquals("second", ignoringFirst.occluderId());
        assertEquals(19.0, ignoringFirst.hitDistance(), 1.0e-9);
        assertEquals("first", ignoringSecond.occluderId());
        assertEquals(9.0, ignoringSecond.hitDistance(), 1.0e-9);
    }

    @Test
    void gridAndBvhChooseTheSameNearestHit() {
        List<PhysicalCubeEntity> bvhEntities = new ArrayList<>();
        bvhEntities.add(box("near", new Vec3d(0.0, 0.0, 50.0), 2.0, 2.0, 2.0));
        bvhEntities.add(box("far", new Vec3d(0.0, 0.0, 100.0), 2.0, 2.0, 2.0));
        addFillers(bvhEntities, GRID_THRESHOLD - 1);

        List<PhysicalCubeEntity> gridEntities = new ArrayList<>(bvhEntities);
        addFillers(gridEntities, GRID_THRESHOLD);

        Vec3d target = new Vec3d(0.0, 0.0, 150.0);
        OcclusionHit bvhHit = DynamicOcclusionIndex.build(bvhEntities)
                .hitSegment(Vec3d.ZERO, target, null, null);
        OcclusionHit gridHit = DynamicOcclusionIndex.build(gridEntities)
                .hitSegment(Vec3d.ZERO, target, null, null);

        assertEquals(bvhHit.occluderType(), gridHit.occluderType());
        assertEquals(bvhHit.occluderId(), gridHit.occluderId());
        assertEquals(bvhHit.hitDistance(), gridHit.hitDistance(), 1.0e-9);
    }

    @Test
    void gridQuerySafelyFallsBackForSameThreadReentry() {
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(forceGrid(List.of(
                box("first", new Vec3d(0.0, 0.0, 10.0), 1.0, 1.0, 1.0),
                box("second", new Vec3d(0.0, 0.0, 20.0), 1.0, 1.0, 1.0)
        )));
        AtomicBoolean reentered = new AtomicBoolean();
        Set<String> ignored = new AbstractSet<>() {
            private final Set<String> delegate = Set.of("first");

            @Override
            public boolean contains(Object candidate) {
                if (reentered.compareAndSet(false, true)) {
                    OcclusionHit nested = index.hitSegment(
                            new Vec3d(10_200.0, 10_000.0, 10_200.0),
                            new Vec3d(10_450.0, 10_000.0, 10_450.0),
                            Set.of()
                    );
                    assertTrue(nested.blocked());
                }
                return delegate.contains(candidate);
            }

            @Override
            public Iterator<String> iterator() {
                return delegate.iterator();
            }

            @Override
            public int size() {
                return delegate.size();
            }
        };

        OcclusionHit hit = index.hitSegment(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 30.0),
                ignored
        );

        assertTrue(reentered.get());
        assertEquals("second", hit.occluderId());
        assertEquals(19.0, hit.hitDistance(), 1.0e-9);
    }

    @Test
    void hashedScratchDeduplicatesAndGrowsForLargeIndex() {
        List<PhysicalCubeEntity> relevant = new ArrayList<>();
        relevant.add(box("wide", new Vec3d(0.0, 0.0, 128.0), 2.0, 2.0, 100.0));
        for (int index = 0; index < 40; index++) {
            relevant.add(box(
                    "along-ray-" + index,
                    new Vec3d(0.0, 0.0, 300.0 + index * 10.0),
                    1.0,
                    1.0,
                    1.0
            ));
        }
        DynamicOcclusionIndex index = DynamicOcclusionIndex.build(forceGrid(
                relevant,
                HASH_SCRATCH_THRESHOLD
        ));

        OcclusionHit hit = index.hitSegment(
                Vec3d.ZERO,
                new Vec3d(0.0, 0.0, 800.0),
                null,
                null
        );

        assertEquals("wide", hit.occluderId());
        assertEquals(28.0, hit.hitDistance(), 1.0e-9);
    }

    private static List<PhysicalCubeEntity> forceGrid(List<PhysicalCubeEntity> relevant) {
        return forceGrid(relevant, GRID_THRESHOLD);
    }

    private static List<PhysicalCubeEntity> forceGrid(
            List<PhysicalCubeEntity> relevant,
            int targetSize
    ) {
        List<PhysicalCubeEntity> entities = new ArrayList<>(relevant);
        addFillers(entities, targetSize);
        return entities;
    }

    private static void addFillers(List<PhysicalCubeEntity> entities, int targetSize) {
        int filler = entities.size();
        while (entities.size() < targetSize) {
            double offset = 10_000.0 + filler * 130.0;
            entities.add(box(
                    "filler-" + filler,
                    new Vec3d(offset, 10_000.0, offset),
                    1.0,
                    1.0,
                    1.0
            ));
            filler++;
        }
    }

    private static PhysicalCubeEntity box(
            String id,
            Vec3d position,
            double halfX,
            double halfY,
            double halfZ
    ) {
        return new PhysicalCubeEntity(
                id,
                PhysicalCubeEntity.Type.PHYSICAL_BODY,
                new BodyBounds(
                        new Vec3d(-halfX, -halfY, -halfZ),
                        new Vec3d(halfX, halfY, halfZ)
                ),
                BodyTransformSnapshot.identity(position),
                SixFaceSignalTexture.blank(1)
        );
    }
}
