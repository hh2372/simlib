package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared fire-control data link — the "information platform" every missile data
 * terminal listens to. Fire-control radars publish their freshest single-target
 * track; receivers tune in by target id. Messages are keyed by (target, publishing
 * radar), so two fire-control stations tracking the same target both contribute and
 * the receiver simply takes the freshest report. Anything older than
 * {@link #STALE_NANOS} counts as link-down and is dropped by {@link #pruneStale},
 * which mirrors the 3-second emission aging used elsewhere in the radar package.
 */
public final class RadarDataLink {
    /** Reports older than this are treated as link-down (publishing radar lost track). */
    private static final long STALE_NANOS = 3_000_000_000L;

    private final Map<String, DataLinkMessage> messages = new ConcurrentHashMap<>();

    /** Publishes (or replaces) one radar's freshest report for a target. */
    public void publish(DataLinkMessage message) {
        Objects.requireNonNull(message, "message");
        messages.merge(key(message), message, (previous, next) ->
                next.timestampNanos() >= previous.timestampNanos() ? next : previous);
    }

    /** Freshest non-stale report for one target, across all publishing radars. */
    public Optional<DataLinkMessage> latest(String targetId, long nowNanos) {
        if (targetId == null) {
            return Optional.empty();
        }
        DataLinkMessage best = null;
        for (DataLinkMessage message : messages.values()) {
            if (!targetId.equals(message.targetId())) {
                continue;
            }
            if (nowNanos - message.timestampNanos() > STALE_NANOS) {
                continue;
            }
            if (best == null || message.timestampNanos() > best.timestampNanos()) {
                best = message;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Freshest non-stale report across all targets (receiver without a designation). */
    public Optional<DataLinkMessage> latestAny(long nowNanos) {
        return messages(nowNanos).stream()
                .max(Comparator.comparingLong(DataLinkMessage::timestampNanos));
    }

    /** Immutable snapshot of every non-stale report, sorted by target then radar. */
    public List<DataLinkMessage> messages(long nowNanos) {
        List<DataLinkMessage> result = new ArrayList<>(messages.size());
        for (DataLinkMessage message : messages.values()) {
            if (nowNanos - message.timestampNanos() <= STALE_NANOS) {
                result.add(message);
            }
        }
        result.sort(Comparator.comparing(DataLinkMessage::targetId)
                .thenComparing(DataLinkMessage::radarId));
        return List.copyOf(result);
    }

    /** All current messages without staleness filtering (debug/status displays). */
    public List<DataLinkMessage> snapshotAll() {
        List<DataLinkMessage> result = new ArrayList<>(messages.values());
        result.sort(Comparator.comparing(DataLinkMessage::targetId)
                .thenComparing(DataLinkMessage::radarId));
        return List.copyOf(result);
    }

    /** Removes stale reports (link-down entries); returns the removed count. */
    public int pruneStale(long nowNanos) {
        int removed = 0;
        for (Map.Entry<String, DataLinkMessage> entry : messages.entrySet()) {
            if (nowNanos - entry.getValue().timestampNanos() > STALE_NANOS
                    && messages.remove(entry.getKey(), entry.getValue())) {
                removed++;
            }
        }
        return removed;
    }

    public void clear() {
        messages.clear();
    }

    private static String key(DataLinkMessage message) {
        return message.targetId() + "\n" + message.radarId();
    }
}
