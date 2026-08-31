package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.sensor.SignalType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The seeker result cache is indexed per (worldId, seekerId) scope and hard-bounded in
 * both dimensions so long-lived worlds with rotating seeker ids cannot grow it without
 * limit, and a query never sees another seeker's contacts.
 */
class SeekerResultCacheTest {

    @Test
    void perSeekerTargetCountIsBounded() {
        SeekerResultCache cache = new SeekerResultCache();
        List<SeekerContact> contacts = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            contacts.add(contact("target-" + i));
        }
        cache.update("world", query("seeker-a"), result("seeker-a", contacts), 1L);

        assertEquals(256, cache.totalEntryCount(),
                "per-seeker target entries must be capped");
        assertEquals(1, cache.scopeCount());
    }

    @Test
    void seekerScopeCountIsBounded() {
        SeekerResultCache cache = new SeekerResultCache();
        for (int i = 0; i < 260; i++) {
            cache.update("world", query("seeker-" + i),
                    result("seeker-" + i, List.of(contact("target"))), (long) i);
        }

        assertEquals(256, cache.scopeCount(),
                "distinct seeker scopes must be capped");
        assertTrue(cache.totalEntryCount() <= 256);
    }

    @Test
    void contactsAreScopedPerSeekerAndForgetDropsScope() {
        SeekerResultCache cache = new SeekerResultCache();
        cache.update("world", query("seeker-a"),
                result("seeker-a", List.of(contact("target-a"))), 1L);
        cache.update("world", query("seeker-b"),
                result("seeker-b", List.of(contact("target-b"))), 1L);

        List<SeekerContact> a = cache.contacts(
                "world", query("seeker-a"), budget(), 1L, 1L, 2L);
        assertEquals(1, a.size());
        assertEquals("target-a", a.get(0).targetId());

        cache.forget("world", "seeker-a");
        assertTrue(cache.contacts("world", query("seeker-a"), budget(), 1L, 1L, 2L).isEmpty());
        assertEquals(1, cache.scopeCount());
    }

    private static SeekerQuery query(String seekerId) {
        return new SeekerQuery(
                seekerId,
                new Vec3d(0.0, 2.0, 0.0),
                new Vec3d(0.0, 0.0, 1.0),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(25.0), 100.0,
                SeekerMode.SEARCH,
                budget(),
                null, "seeker-body", 0.5
        );
    }

    private static SeekerBudget budget() {
        return new SeekerBudget(8, 1, 8, 4, 4);
    }

    private static SeekerSearchResult result(String seekerId, List<SeekerContact> contacts) {
        return new SeekerSearchResult(seekerId, contacts, contacts.size(), 0, 0, 1L, 1L, 1L);
    }

    private static SeekerContact contact(String targetId) {
        return new SeekerContact(
                targetId, SignalType.PHYSICAL_SURFACE, 50.0, 0.01,
                1.0f, 1.0f, 1.0f, 1.0f, 1.0, 1.0, 0, 0
        );
    }
}
