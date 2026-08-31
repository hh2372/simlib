package com.verr1.simlib.core.infrared;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Per-seeker contact memo for {@link SeekerSearch}. Entries are indexed by
 * (worldId, seekerId) scope so a query only scans its own seeker's targets instead of the
 * whole table, and both the scope count and the per-scope target count are hard-bounded
 * (oldest-tick eviction) so long-lived worlds with rotating seeker ids (e.g. HUD players)
 * cannot grow this cache without limit.
 */
public final class SeekerResultCache {
    private static final double POSITION_EPSILON_SQ = 1.0e-4;
    /** Maximum distinct (worldId, seekerId) scopes retained; least-recently-updated evicted. */
    private static final int MAX_SEEKER_SCOPES = 256;
    /** Maximum distinct target ids retained per seeker scope; oldest-tick evicted. */
    private static final int MAX_TARGETS_PER_SEEKER = 256;

    private final ConcurrentMap<String, SeekerScope> scopes = new ConcurrentHashMap<>();

    public List<SeekerContact> contacts(
            String worldId,
            SeekerQuery query,
            SeekerBudget budget,
            long terrainVersion,
            long dynamicVersion,
            long tick
    ) {
        if (budget.cacheTtlTicks() <= 0) {
            return List.of();
        }
        SeekerScope scope = scopes.get(scopeKey(worldId, query.seekerId()));
        if (scope == null) {
            return List.of();
        }
        List<SeekerContact> contacts = new ArrayList<>();
        for (Entry entry : scope.entries.values()) {
            int age = (int) Math.max(0L, tick - entry.tick);
            if (age > budget.cacheTtlTicks()
                    || entry.terrainVersion != terrainVersion
                    || entry.dynamicVersion != dynamicVersion
                    || !near(entry.origin, query.origin())
                    || dot(normalize(entry.forward), normalize(query.forward())) < 0.9999
                    // Query-sensitivity match (2026-08-21): contacts cached under a
                    // different SNR gate / cone / range must not leak into this query —
                    // an ungated snapshot would otherwise surface sub-noise targets to a
                    // sensitivity-limited seeker (and vice versa).
                    || entry.noiseFloorSignal != query.noiseFloorSignal()
                    || entry.minimumSnr != query.minimumSnr()
                    || entry.halfAngleRadians != query.halfAngleRadians()
                    || entry.maxRange != query.maxRange()) {
                continue;
            }
            contacts.add(entry.contact.aged(age));
        }
        return contacts.stream()
                .sorted(Comparator.comparing(SeekerContact::score).reversed()
                        .thenComparing(SeekerContact::targetId))
                .limit(budget.maxCandidates())
                .toList();
    }

    public void update(String worldId, SeekerQuery query, SeekerSearchResult result, long tick) {
        SeekerScope scope = scopes.computeIfAbsent(
                scopeKey(worldId, query.seekerId()), ignored -> new SeekerScope());
        scope.lastUpdateTick = tick;
        for (SeekerContact contact : result.contacts()) {
            scope.entries.put(
                    contact.targetId(),
                    new Entry(
                            contact,
                            query.origin(),
                            query.forward(),
                            result.terrainVersion(),
                            result.dynamicVersion(),
                            query.noiseFloorSignal(),
                            query.minimumSnr(),
                            query.halfAngleRadians(),
                            query.maxRange(),
                            tick
                    )
            );
        }
        while (scope.entries.size() > MAX_TARGETS_PER_SEEKER) {
            if (!scope.evictOldest()) {
                break;
            }
        }
        evictScopesIfOverCapacity();
    }

    /** Drops every cached contact of one seeker (controller removed / player logout). */
    public void forget(String worldId, String seekerId) {
        scopes.remove(scopeKey(worldId, seekerId));
    }

    public void clear() {
        scopes.clear();
    }

    /** Test/diagnostic visibility: number of distinct seeker scopes currently retained. */
    public int scopeCount() {
        return scopes.size();
    }

    /** Test/diagnostic visibility: total cached contacts across all scopes. */
    public int totalEntryCount() {
        int total = 0;
        for (SeekerScope scope : scopes.values()) {
            total += scope.entries.size();
        }
        return total;
    }

    private void evictScopesIfOverCapacity() {
        while (scopes.size() > MAX_SEEKER_SCOPES) {
            String oldestKey = null;
            long oldestTick = Long.MAX_VALUE;
            for (Map.Entry<String, SeekerScope> entry : scopes.entrySet()) {
                if (entry.getValue().lastUpdateTick < oldestTick) {
                    oldestTick = entry.getValue().lastUpdateTick;
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey == null || scopes.remove(oldestKey) == null) {
                break;
            }
        }
    }

    private static String scopeKey(String worldId, String seekerId) {
        return worldId + "\n" + seekerId;
    }

    private static boolean near(Vec3d left, Vec3d right) {
        Vec3d delta = new Vec3d(left.x() - right.x(), left.y() - right.y(), left.z() - right.z());
        return dot(delta, delta) <= POSITION_EPSILON_SQ;
    }

    private static Vec3d normalize(Vec3d vector) {
        double length = Math.sqrt(dot(vector, vector));
        if (length <= 1.0e-9) {
            return new Vec3d(0.0, 0.0, 0.0);
        }
        return new Vec3d(vector.x() / length, vector.y() / length, vector.z() / length);
    }

    private static double dot(Vec3d a, Vec3d b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static final class SeekerScope {
        private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();
        private volatile long lastUpdateTick;

        private boolean evictOldest() {
            String oldestKey = null;
            long oldestTick = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> entry : entries.entrySet()) {
                if (entry.getValue().tick < oldestTick) {
                    oldestTick = entry.getValue().tick;
                    oldestKey = entry.getKey();
                }
            }
            return oldestKey != null && entries.remove(oldestKey) != null;
        }
    }

    private record Entry(
            SeekerContact contact,
            Vec3d origin,
            Vec3d forward,
            long terrainVersion,
            long dynamicVersion,
            double noiseFloorSignal,
            double minimumSnr,
            double halfAngleRadians,
            double maxRange,
            long tick
    ) {
    }
}
