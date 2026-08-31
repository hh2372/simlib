package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.math.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuidedEntityTrailStoreTest {

    @Test
    void activeTrailKeepsPositionAndSeekerState() {
        AtomicLong clock = new AtomicLong(1L);
        GuidedEntityTrailStore store = new GuidedEntityTrailStore(clock::get);

        store.update("world", "missile", "IR", new Vec3d(1.0, 2.0, 3.0), false);
        clock.incrementAndGet();
        store.update("world", "missile", "IR", new Vec3d(4.0, 5.0, 6.0), true);

        GuidedEntityTrailStore.Snapshot snapshot = store.snapshot("world");
        assertEquals(1, snapshot.active().size());
        assertTrue(snapshot.finished().isEmpty());
        GuidedEntityTrailStore.Trail trail = snapshot.active().get(0);
        assertEquals("IR", trail.seekerKind());
        assertEquals(2, trail.points().size());
        assertFalse(trail.points().get(0).seekerLocked());
        assertTrue(trail.points().get(1).seekerLocked());
    }

    @Test
    void finishedAndStaleTrailsFadeThenExpire() {
        AtomicLong clock = new AtomicLong(10L);
        GuidedEntityTrailStore store = new GuidedEntityTrailStore(clock::get);
        Vec3d point = new Vec3d(1.0, 2.0, 3.0);

        store.update("world", "hit", "RADAR", point, true);
        store.finish("world", "hit", "RADAR", point, true, true, "impact:target");
        assertTrue(store.snapshot("world").finished().get(0).hit());

        store.update("world", "stale", "IR", point, false);
        clock.addAndGet(GuidedEntityTrailStore.ACTIVE_STALE_NANOS + 1L);
        GuidedEntityTrailStore.Snapshot stale = store.snapshot("world");
        assertTrue(stale.active().isEmpty());
        assertTrue(stale.finished().stream().anyMatch(
                trail -> trail.entityId().equals("stale") && trail.reason().equals("STALE")));

        clock.addAndGet(GuidedEntityTrailStore.FINISHED_TTL_NANOS + 1L);
        assertTrue(store.snapshot("world").finished().isEmpty());
    }

    @Test
    void storageIsBoundedAndWorldScoped() {
        AtomicLong clock = new AtomicLong(1L);
        GuidedEntityTrailStore store = new GuidedEntityTrailStore(clock::get);
        for (int point = 0; point < GuidedEntityTrailStore.MAX_POINTS_PER_TRAIL + 5; point++) {
            clock.incrementAndGet();
            store.update("world", "long", "IR", new Vec3d(point, 0.0, 0.0), true);
        }
        store.update("other", "foreign", "RADAR", Vec3d.ZERO, true);

        GuidedEntityTrailStore.Snapshot snapshot = store.snapshot("world");
        assertEquals(1, snapshot.active().size());
        assertEquals(GuidedEntityTrailStore.MAX_POINTS_PER_TRAIL,
                snapshot.active().get(0).points().size());
        assertEquals(5.0, snapshot.active().get(0).points().get(0).position().x());
    }
}
