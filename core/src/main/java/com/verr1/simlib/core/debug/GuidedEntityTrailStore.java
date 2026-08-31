package com.verr1.simlib.core.debug;

import com.verr1.simlib.core.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Thread-safe, bounded trajectory store for real seeker-equipped entities.
 *
 * <p>The guidance test driver owns its simulated trails. This store is the platform-neutral
 * bridge for game entities and third-party weapons: callers append one position/lock sample per
 * tick, while the web viewer consumes immutable snapshots in the same green/yellow polyline
 * format. Samples deliberately do not change a LOD world's version, so visualization cannot
 * trigger world-snapshot or terrain refresh storms.</p>
 */
public final class GuidedEntityTrailStore {
    public static final int MAX_TRAILS = 256;
    public static final int MAX_POINTS_PER_TRAIL = 600;
    public static final long ACTIVE_STALE_NANOS = 1_000_000_000L;
    public static final long FINISHED_TTL_NANOS = 10_000_000_000L;

    private final LongSupplier clock;
    private final Map<Key, MutableTrail> trails = new LinkedHashMap<>();

    public GuidedEntityTrailStore() {
        this(System::nanoTime);
    }

    GuidedEntityTrailStore(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public synchronized void update(
            String worldId,
            String entityId,
            String seekerKind,
            Vec3d position,
            boolean seekerLocked
    ) {
        validate(worldId, entityId, position);
        long now = clock.getAsLong();
        Key key = new Key(worldId, entityId);
        MutableTrail trail = trails.get(key);
        if (trail == null || trail.finished) {
            trail = new MutableTrail(entityId, normalizeKind(seekerKind));
            trails.put(key, trail);
        }
        trail.seekerKind = normalizeKind(seekerKind);
        appendPoint(trail, position, seekerLocked);
        trail.updatedNanos = now;
        trimTrailCount();
    }

    public synchronized void finish(
            String worldId,
            String entityId,
            String seekerKind,
            Vec3d position,
            boolean seekerLocked,
            boolean hit,
            String reason
    ) {
        validate(worldId, entityId, position);
        long now = clock.getAsLong();
        Key key = new Key(worldId, entityId);
        MutableTrail trail = trails.computeIfAbsent(
                key, ignored -> new MutableTrail(entityId, normalizeKind(seekerKind)));
        trail.seekerKind = normalizeKind(seekerKind);
        appendPoint(trail, position, seekerLocked);
        trail.updatedNanos = now;
        trail.finished = true;
        trail.finishedNanos = now;
        trail.hit = hit;
        trail.reason = reason == null ? "" : reason;
        trimTrailCount();
    }

    public synchronized Snapshot snapshot(String worldId) {
        Objects.requireNonNull(worldId, "worldId");
        long now = clock.getAsLong();
        expire(now);
        List<Trail> active = new ArrayList<>();
        List<Trail> finished = new ArrayList<>();
        for (Map.Entry<Key, MutableTrail> entry : trails.entrySet()) {
            if (!entry.getKey().worldId.equals(worldId)) {
                continue;
            }
            Trail snapshot = entry.getValue().snapshot();
            (snapshot.finished ? finished : active).add(snapshot);
        }
        Comparator<Trail> order = Comparator.comparing(Trail::entityId);
        active.sort(order);
        finished.sort(order);
        return new Snapshot(now, List.copyOf(active), List.copyOf(finished));
    }

    public synchronized void clearWorld(String worldId) {
        trails.keySet().removeIf(key -> key.worldId.equals(worldId));
    }

    public synchronized void clear() {
        trails.clear();
    }

    private void expire(long now) {
        var iterator = trails.entrySet().iterator();
        while (iterator.hasNext()) {
            MutableTrail trail = iterator.next().getValue();
            if (!trail.finished && now - trail.updatedNanos > ACTIVE_STALE_NANOS) {
                trail.finished = true;
                trail.finishedNanos = trail.updatedNanos;
                trail.hit = false;
                trail.reason = "STALE";
            }
            if (trail.finished && now - trail.finishedNanos > FINISHED_TTL_NANOS) {
                iterator.remove();
            }
        }
    }

    private void trimTrailCount() {
        while (trails.size() > MAX_TRAILS) {
            Key oldestKey = null;
            long oldestNanos = Long.MAX_VALUE;
            for (Map.Entry<Key, MutableTrail> entry : trails.entrySet()) {
                if (entry.getValue().updatedNanos < oldestNanos) {
                    oldestNanos = entry.getValue().updatedNanos;
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey == null) {
                return;
            }
            trails.remove(oldestKey);
        }
    }

    private static void appendPoint(MutableTrail trail, Vec3d position, boolean seekerLocked) {
        Point next = new Point(position, seekerLocked);
        Point previous = trail.points.peekLast();
        if (previous != null && previous.position.equals(position)
                && previous.seekerLocked == seekerLocked) {
            return;
        }
        trail.points.addLast(next);
        while (trail.points.size() > MAX_POINTS_PER_TRAIL) {
            trail.points.removeFirst();
        }
    }

    private static String normalizeKind(String seekerKind) {
        return seekerKind == null || seekerKind.isBlank() ? "SEEKER" : seekerKind;
    }

    private static void validate(String worldId, String entityId, Vec3d position) {
        if (worldId == null || worldId.isBlank()) {
            throw new IllegalArgumentException("worldId must not be blank");
        }
        if (entityId == null || entityId.isBlank()) {
            throw new IllegalArgumentException("entityId must not be blank");
        }
        Objects.requireNonNull(position, "position");
        if (!Double.isFinite(position.x()) || !Double.isFinite(position.y())
                || !Double.isFinite(position.z())) {
            throw new IllegalArgumentException("position must be finite");
        }
    }

    public record Point(Vec3d position, boolean seekerLocked) {
        public Point {
            Objects.requireNonNull(position, "position");
        }
    }

    public record Trail(
            String entityId,
            String seekerKind,
            List<Point> points,
            boolean finished,
            boolean hit,
            String reason
    ) {
        public Trail {
            points = List.copyOf(points);
        }
    }

    public record Snapshot(long timestampNanos, List<Trail> active, List<Trail> finished) {
        public Snapshot {
            active = List.copyOf(active);
            finished = List.copyOf(finished);
        }
    }

    private record Key(String worldId, String entityId) {
    }

    private static final class MutableTrail {
        private final String entityId;
        private final ArrayDeque<Point> points = new ArrayDeque<>();
        private String seekerKind;
        private long updatedNanos;
        private boolean finished;
        private long finishedNanos;
        private boolean hit;
        private String reason = "";

        private MutableTrail(String entityId, String seekerKind) {
            this.entityId = entityId;
            this.seekerKind = seekerKind;
        }

        private Trail snapshot() {
            return new Trail(
                    entityId, seekerKind, List.copyOf(points), finished, hit, reason);
        }
    }
}
