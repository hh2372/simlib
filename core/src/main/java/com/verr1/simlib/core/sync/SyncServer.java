package com.verr1.simlib.core.sync;

import com.verr1.simlib.core.feedback.FeedbackEvent;
import com.verr1.simlib.core.sync.StateSender.*;
import com.verr1.simlib.core.sync.SyncPeer.Snapshot;
import java.io.IOException;
import java.util.*;
import java.util.function.*;
import static com.verr1.simlib.core.sync.SyncWire.*;

/** One server session. Except for StateSender, all operations belong to the logical server thread. */
public final class SyncServer<P> {
    public static final int MAX_VISIBLE = 4096;
    public record Rule<P>(String name, int schema, double radius, BiPredicate<P, Long> allowed) {
        public Rule {
            new Type(name, true, schema);
            Objects.requireNonNull(allowed);
            if (!Double.isFinite(radius) || radius <= 0) throw new IllegalArgumentException("Invalid radius");
        }
    }
    private record Cell(String dimension, int type, int x, int z) {}
    public record Stats(int observers, int objects, long frames, long bytes, long dropped,
                        long invalidControls, long resets, long lastMicros) {}

    private final List<Type> types = new ArrayList<>();
    private final Map<String, Integer> indices = new HashMap<>();
    private final Map<Integer, Rule<P>> rules = new HashMap<>();
    private final Map<Key, Snapshot> objects = new HashMap<>();
    private final Map<Cell, Set<Key>> cells = new HashMap<>();
    private final Map<P, SyncPeer> peers = new LinkedHashMap<>();
    private final Map<P, Long> cooldown = new HashMap<>();
    private final Inbox inbox = new Inbox();
    private final long nanos;
    private long tick, epoch, version, frames, bytes, invalid, resets, lastMicros, dropped;
    private int rotation, stateBytes;
    private boolean closed;

    public SyncServer(Collection<String> events, Collection<Rule<P>> states) {
        this(events, states, Long.getLong("simlib.sync.nanos", 1_000_000L));
    }

    SyncServer(Collection<String> events, Collection<Rule<P>> states, long nanos) {
        this.nanos = Math.max(100_000L, nanos);
        for (String event : events) types.add(new Type(event, false, 1));
        for (Rule<P> rule : states) {
            rules.put(types.size(), rule);
            types.add(new Type(rule.name, true, rule.schema));
        }
        for (int i = 0; i < types.size(); i++)
            if (indices.put(types.get(i).name(), i) != null)
                throw new IllegalArgumentException("Duplicate sync name " + types.get(i).name());
        open(Long.MAX_VALUE, "s:" + "a".repeat(126), types);
    }

    public boolean hasTypes() { return !types.isEmpty(); }

    public StateSender sender(String name) {
        Integer index = indices.get(name);
        if (index == null || !rules.containsKey(index)) throw new IllegalArgumentException("Unknown state " + name);
        return new StateSender(inbox, index);
    }

    public void observe(P player, Anchor position) {
        if (closed) return;
        var peer = peers.get(player);
        if (peer == null || !peer.dimension.equals(position.dimension())) {
            peers.put(player, new SyncPeer(++epoch, position));
        } else if (!peer.position.equals(position)) {
            peer.position = position;
            peer.refresh = true;
        }
    }

    public void refresh(P player) {
        var peer = peers.get(player);
        if (peer != null) peer.refresh = true;
    }

    public void forget(P player) {
        var old = peers.remove(player);
        if (old != null) dropped += old.dropped;
        cooldown.remove(player);
    }

    /** A single notice and encoded item can be shared by every eligible observer this tick. */
    public void broadcast(FeedbackEvent event, double radius) {
        Integer index = indices.get(event.type());
        if (index == null || rules.containsKey(index) || !(radius > 0)) return;
        var notice = new SyncPeer.Notice(index, event);
        for (var peer : peers.values()) {
            if (!peer.dimension.equals(event.dimension())) continue;
            var p = peer.position;
            double x = p.x() - event.x(), y = p.y() - event.y(), z = p.z() - event.z();
            if (x*x + y*y + z*z <= radius * radius) peer.notice(notice);
        }
    }

    public void receive(P player, byte[] bytes) {
        var peer = peers.get(player);
        if (peer == null) return;
        try {
            var control = control(bytes, types.size());
            if (control.epoch() != peer.epoch) return;
            if (control.ready() != null) {
                if (peer.ready == null && peer.attempts > 0) {
                    peer.ready = control.ready();
                    peer.refresh = true;
                }
            } else if (peer.ready != null) {
                // Coalesce excess requests, but never leave a waiting client stranded.
                var replacement = new SyncPeer(++epoch, peer.position);
                replacement.nextHello = Math.max(tick, cooldown.getOrDefault(player, 0L));
                cooldown.put(player, replacement.nextHello + 100);
                peers.put(player, replacement);
                dropped += peer.dropped;
                resets++;
            }
        } catch (IOException bad) { invalid++; }
    }

    private Cell cell(int type, Anchor a) {
        double width = Math.max(16, rules.get(type).radius);
        return new Cell(a.dimension(), type, (int) Math.floor(a.x() / width), (int) Math.floor(a.z() / width));
    }

    private Snapshot visible(P player, SyncPeer peer, Key key) {
        var target = objects.get(key);
        if (target == null || !peer.dimension.equals(target.anchor().dimension())) return null;
        var a = target.anchor();
        var rule = rules.get(key.type());
        double x = peer.position.x() - a.x(), y = peer.position.y() - a.y(), z = peer.position.z() - a.z();
        if (x*x + y*y + z*z > rule.radius * rule.radius) return null;
        try { return rule.allowed.test(player, key.id()) ? target : null; }
        catch (RuntimeException denied) { return null; }
    }

    private void refresh(P player, SyncPeer peer) {
        peer.refresh = false;
        // Include old keys outside the new neighborhood, so movement also generates removals.
        for (var key : List.copyOf(peer.tracked.keySet()))
            peer.update(key, visible(player, peer, key));
        for (int type : rules.keySet()) {
            if (!peer.ready.get(type)) continue;
            var center = cell(type, peer.position);
            for (int x = center.x - 1; x <= center.x + 1; x++) {
                for (int z = center.z - 1; z <= center.z + 1; z++) {
                    var nearby = cells.get(new Cell(peer.dimension, type, x, z));
                    if (nearby == null) continue;
                    for (var key : nearby) {
                        if (peer.full()) return;
                        if (!peer.tracked.containsKey(key)) peer.update(key, visible(player, peer, key));
                    }
                }
            }
        }
    }

    private Result apply(Command command, Set<Key> changed) {
        var key = command.key();
        var old = objects.get(key);
        Snapshot next = null;
        if (command.delete()) {
            if (old == null) return Result.UNCHANGED;
        } else {
            if (old == null && command.anchor() == null) return Result.NEEDS_ANCHOR;
            if (old == null && objects.size() >= 65536) return Result.FULL;
            var anchor = command.anchor() != null ? command.anchor() : old.anchor();
            var fields = (old == null ? SyncFields.EMPTY : old.fields()).apply(command.fields());
            if (fields.size > 8192) return Result.TOO_LARGE;
            if (old != null && old.fields() == fields && old.anchor().equals(anchor)) return Result.UNCHANGED;
            version++;
            next = new Snapshot(anchor, old == null ? version : old.incarnation(), version, fields);
        }
        int size = stateBytes + (next == null ? 0 : next.fields().size) - (old == null ? 0 : old.fields().size);
        if (size > 64 << 20) return Result.FULL;
        stateBytes = size;
        var from = old == null ? null : cell(key.type(), old.anchor());
        var to = next == null ? null : cell(key.type(), next.anchor());
        if (!Objects.equals(from, to)) {
            if (from != null) {
                var bucket = cells.get(from);
                bucket.remove(key);
                if (bucket.isEmpty()) cells.remove(from);
            }
            if (to != null) cells.computeIfAbsent(to, ignored -> new LinkedHashSet<>()).add(key);
        }
        if (next == null) objects.remove(key);
        else objects.put(key, next);
        changed.add(key);
        return Result.APPLIED;
    }

    private int deliver(P player, SyncPeer peer, int budget, long millis, BiPredicate<P, byte[]> send) {
        peer.expire(millis);
        if (peer.ready == null) {
            if (peer.attempts >= 3 || tick < peer.nextHello) return 0;
            var data = open(peer.epoch, peer.dimension, types);
            if (data.length > budget) return 0;
            peer.nextHello = tick + 40;
            peer.attempts++;
            return send.test(player, data) ? data.length : 0;
        }
        if (peer.refresh) refresh(player, peer);
        return peer.flush(budget, millis, key -> visible(player, peer, key), frame -> send.test(player, frame));
    }

    /** Call once at tick end. A false transport result leaves that observer's frame unsent. */
    public void tick(BiPredicate<P, byte[]> send) {
        if (closed) return;
        tick++;
        long start = System.nanoTime(), millis = System.currentTimeMillis();
        var changed = new LinkedHashSet<Key>();
        for (int i = 0; i < 2048 && (i == 0 || System.nanoTime() - start < nanos / 3); i++) {
            var command = inbox.poll();
            if (command == null) break;
            command.result().complete(apply(command, changed));
        }
        var order = new ArrayList<>(peers.keySet());
        for (P player : order) {
            var peer = peers.get(player);
            if (peer.ready == null || peer.refresh) continue;
            for (var key : changed)
                if (peer.ready.get(key.type())) peer.update(key, visible(player, peer, key));
        }
        int remaining = 512 << 10;
        for (int i = 0; i < order.size() && remaining >= 32; i++) {
            if (i > 0 && System.nanoTime() - start >= nanos) break;
            if (rotation >= order.size()) rotation = 0;
            var player = order.get(rotation++);
            var peer = peers.get(player);
            int written = deliver(player, peer, remaining, millis, send);
            if (written > 0) {
                frames++;
                bytes += written;
                remaining -= written;
            }
        }
        lastMicros = (System.nanoTime() - start) / 1000;
    }

    public Stats stats() {
        return new Stats(peers.size(), objects.size(), frames, bytes,
                dropped + peers.values().stream().mapToLong(p -> p.dropped).sum(), invalid, resets, lastMicros);
    }

    public void close() {
        closed = true;
        inbox.close();
        peers.clear();
        cooldown.clear();
        cells.clear();
        objects.clear();
    }
}
