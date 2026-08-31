package com.verr1.simlib.core.radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Hold time of the independent ship display elements.
 *
 * <p>A scanning radar only illuminates a target during the dwell in which the beam crosses it,
 * so a per-frame projection makes the ship line flash for one frame per scan period. Operators
 * expect the whole-hull element to appear the instant the hull is detected and then stay put
 * until the next detection updates it, which is what this layer does: the newest
 * {@link RadarTargetSpan} per target replaces the previous one, and a span with no fresh
 * detection is kept unchanged until {@link #holdNanos()} has elapsed, then dropped.</p>
 *
 * <p>This is explicitly <em>not</em> phosphor afterglow: the element is never dimmed, smeared or
 * decayed, it keeps the exact authoritative geometry of its last detection, and it disappears in
 * one step. Targets therefore still never enter {@link RadarPpiField}.</p>
 */
public final class RadarTargetSpanRetention {
    /** Default hold time: one span stays for 3 s unless a newer detection replaces it. */
    public static final long DEFAULT_HOLD_NANOS = 3_000_000_000L;

    private final long holdNanos;
    private final Map<String, Held> held = new LinkedHashMap<>();

    public RadarTargetSpanRetention() {
        this(DEFAULT_HOLD_NANOS);
    }

    public RadarTargetSpanRetention(long holdNanos) {
        if (holdNanos <= 0L) {
            throw new IllegalArgumentException("holdNanos must be positive");
        }
        this.holdNanos = holdNanos;
    }

    public long holdNanos() {
        return holdNanos;
    }

    /**
     * Merges this frame's freshly projected spans into the retained set and returns everything
     * that must be drawn now, newest detection first.
     *
     * @param nowNanos   current timestamp of the frame
     * @param freshSpans spans projected from the current detections; may be empty
     */
    public synchronized List<RadarTargetSpan> update(long nowNanos, List<RadarTargetSpan> freshSpans) {
        Objects.requireNonNull(freshSpans, "freshSpans");
        for (RadarTargetSpan span : freshSpans) {
            held.put(key(span), new Held(span, nowNanos));
        }
        held.entrySet().removeIf(entry -> expired(entry.getValue(), nowNanos));
        List<Held> ordered = new ArrayList<>(held.values());
        ordered.sort(Comparator.comparingLong(Held::detectedNanos).reversed());
        List<RadarTargetSpan> spans = new ArrayList<>(ordered.size());
        for (Held entry : ordered) {
            spans.add(entry.span());
        }
        return List.copyOf(spans);
    }

    /** Retained spans without merging a new frame; used by held/repeat frames. */
    public synchronized List<RadarTargetSpan> snapshot(long nowNanos) {
        return update(nowNanos, List.of());
    }

    /** Drops every retained element, e.g. when the radar or reference frame is reset. */
    public synchronized void clear() {
        held.clear();
    }

    private boolean expired(Held entry, long nowNanos) {
        // Signed subtraction so the logical clocks used by the LOD world (which may start at
        // any value, including negatives) age correctly without overflowing.
        return nowNanos - entry.detectedNanos() >= holdNanos;
    }

    private static String key(RadarTargetSpan span) {
        String sourceId = span.sourceId() == null ? "" : span.sourceId();
        return sourceId + '|' + span.kind();
    }

    private record Held(RadarTargetSpan span, long detectedNanos) {
    }
}
