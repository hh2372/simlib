package com.verr1.simlib.core.sync;

import com.verr1.simlib.core.feedback.FeedbackEvent;
import java.util.*;
import java.util.function.*;
import static com.verr1.simlib.core.sync.SyncWire.*;

/** One observer. An outbound frame has no effect on baselines until transport accepts it. */
final class SyncPeer {
    record Snapshot(StateSender.Anchor anchor, long incarnation, long version, SyncFields fields) {}
    static final class Notice {
        final int type, cost;
        final FeedbackEvent event;
        private long encodedAt;
        private byte[] bytes;

        Notice(int type, FeedbackEvent event) {
            this.type = type;
            this.event = event;
            this.cost = 64 + event.payloadLength();
        }

        byte[] encode(long time) {
            if (bytes == null || encodedAt != time) {
                bytes = item(Item.notice(type, event), time);
                encodedAt = time;
            }
            return bytes;
        }
    }
    private record Commit(Key key, Snapshot next) {}

    final long epoch;
    final String dimension;
    final Map<Key, Snapshot> sent = new HashMap<>();
    final Map<Key, Integer> tracked = new HashMap<>();
    private int trackedBytes;
    private boolean saturated;
    final LinkedHashSet<Key> dirty = new LinkedHashSet<>(), removals = new LinkedHashSet<>();
    final Set<Key> replace = new HashSet<>();
    final ArrayDeque<Notice> notices = new ArrayDeque<>();
    BitSet ready;
    int noticeBytes, attempts;
    long sequence = 1, nextHello, dropped;
    boolean refresh = true, stateFirst;
    StateSender.Anchor position;

    SyncPeer(long epoch, StateSender.Anchor position) {
        this.epoch = epoch;
        this.position = position;
        this.dimension = position.dimension();
    }

    void notice(Notice notice) {
        if (ready != null && !ready.get(notice.type)) return;
        if (notices.size() >= 256 || noticeBytes + notice.cost > 65536) { dropped++; return; }
        notices.add(notice);
        noticeBytes += notice.cost;
    }

    boolean full() {
        if (tracked.size() < SyncServer.MAX_VISIBLE) return false;
        saturated = true;
        return true;
    }

    void update(Key key, Snapshot target) {
        var old = sent.get(key);
        int before = tracked.getOrDefault(key, 0);
        if (target == null) {
            dirty.remove(key);
            if (before != 0) {
                tracked.remove(key);
                trackedBytes -= before;
                if (saturated) { refresh = true; saturated = false; }
            }
            if (old != null) removals.add(key);
            return;
        }
        int weight = target.fields.size + 64;
        if ((before == 0 && full()) || trackedBytes - before + weight > 8 << 20) {
            if (before != 0) update(key, null);
            saturated = true;
            return;
        }
        if (weight != before) {
            tracked.put(key, weight);
            trackedBytes += weight - before;
        }
        if (removals.remove(key)) replace.add(key);
        if (target == old && !replace.contains(key)) return;
        dirty.add(key);
    }

    private void pop() { noticeBytes -= notices.remove().cost; }

    private byte[] encode(Key key, Snapshot now) {
        var before = sent.get(key);
        Item full = new Item(FULL, key, 0, now.version, now.fields, null);
        if (before != null && before.incarnation == now.incarnation && !replace.contains(key)) {
            var changes = before.fields.diff(now.fields);
            if (changes.mask == 0) return null;
            // The type, key and target version have identical lengths. PATCH only adds
            // the base version. Compare lengths without serializing the full object.
            int baseBytes = (64 - Long.numberOfLeadingZeros(before.version) + 6) / 7;
            if (changes.size + baseBytes < now.fields.size)
                return item(new Item(PATCH, key, before.version, now.version, changes, null), 0);
        }
        return item(full, 0);
    }

    void expire(long time) {
        while (!notices.isEmpty()) {
            var n = notices.element();
            if ((ready == null || ready.get(n.type)) && time - n.event.createdMillis() <= 2000) break;
            dropped++;
            pop();
        }
    }

    /** Records are indivisible. Reserve the largest header and two bytes per record length. */
    int flush(int limit, long time, Function<Key, Snapshot> visible, Predicate<byte[]> send) {
        if (ready == null || limit < 32) return 0;
        if (notices.isEmpty() && dirty.isEmpty() && removals.isEmpty()) return 0;
        int left = Math.min(MAX_BATCH, limit) - 29;
        var records = new ArrayList<byte[]>();
        var commits = new ArrayList<Commit>();
        int consumed = 0;
        for (var key : removals) {
            var bytes = item(new Item(REMOVE, key, 0, 0, null, null), 0);
            if (left < bytes.length + 2 || records.size() == MAX_ITEMS) break;
            left -= bytes.length + 2;
            records.add(bytes);
            commits.add(new Commit(key, null));
        }
        var events = notices.iterator();
        var states = dirty.iterator();
        boolean moreEvents = events.hasNext(), moreStates = states.hasNext() && commits.size() == removals.size();
        boolean state = stateFirst;
        stateFirst = !stateFirst;
        int examined = 0;
        while ((moreEvents || moreStates) && records.size() < MAX_ITEMS && ++examined <= 256) {
            if (moreStates && (state || !moreEvents)) {
                state = false;
                var key = states.next();
                var target = visible.apply(key);
                if (target == null) {
                    states.remove();
                    update(key, null);
                } else {
                    var bytes = encode(key, target);
                    if (bytes == null) {
                        states.remove();
                    }
                    else {
                        if (left < bytes.length + 2) { moreStates = false; continue; }
                        left -= bytes.length + 2;
                        records.add(bytes);
                        commits.add(new Commit(key, target));
                    }
                }
                moreStates = states.hasNext();
            } else {
                state = true;
                var n = events.next();
                if (ready.get(n.type) && time - n.event.createdMillis() <= 2000) {
                    var bytes = n.encode(time);
                    if (left < bytes.length + 2) { moreEvents = false; continue; }
                    left -= bytes.length + 2;
                    records.add(bytes);
                } else dropped++;
                consumed++;
                moreEvents = events.hasNext();
            }
        }
        if (records.isEmpty()) return 0;
        byte[] frame = batch(epoch, sequence, time, records);
        if (!send.test(frame)) return 0;
        sequence++;
        for (int i = 0; i < consumed; i++) pop();
        for (var commit : commits) {
            var key = commit.key;
            removals.remove(key);
            replace.remove(key);
            dirty.remove(key);
            if (commit.next == null) sent.remove(key);
            else sent.put(key, commit.next);
        }
        return frame.length;
    }
}
