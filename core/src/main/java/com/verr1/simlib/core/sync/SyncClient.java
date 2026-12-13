package com.verr1.simlib.core.sync;

import com.verr1.simlib.core.feedback.FeedbackClient;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static com.verr1.simlib.core.sync.SyncWire.*;

/** One cache per logical client connection. All instance methods run on the client thread. */
public final class SyncClient {
    public interface Listener {
        void onFull(long id, SyncFields snapshot);
        void onPatch(long id, SyncFields snapshot, Set<Integer> changed, Set<Integer> removed);
        void onRemove(long id);
        void onReset();
    }

    private record Registration(int schema, Listener listener) {}
    private record State(long version, SyncFields fields) {}
    private static final Map<String, Registration> REGISTRY = new ConcurrentHashMap<>();
    private final Map<Key, State> objects = new HashMap<>();
    private final Map<Integer, Registration> listeners = new HashMap<>();
    private final BitSet supported = new BitSet();
    private Open open;
    private long next = 1;
    private boolean waiting;

    /** Register at client initialization, before the server sends its type table. */
    public static AutoCloseable registerState(String name, int schema, Listener listener) {
        new Type(name, true, schema);
        var registration = new Registration(schema, Objects.requireNonNull(listener));
        if (REGISTRY.putIfAbsent(name, registration) != null)
            throw new IllegalStateException("Duplicate sync listener " + name);
        return () -> REGISTRY.remove(name, registration);
    }

    /** Returns a bounded READY/RESYNC control message, or null when no reply is needed. */
    public byte[] receive(String dimension, byte[] data) {
        if (data.length == 0) return null;
        try {
            if (data[0] == OPEN) {
                var hello = readOpen(data);
                if (!hello.dimension().equals(dimension) || open != null && hello.epoch() < open.epoch()) return null;
                if (open == null || hello.epoch() > open.epoch()) {
                    reset();
                    open = hello;
                    for (int i = 0; i < open.types().size(); i++) {
                        var type = open.types().get(i);
                        if (type.state()) {
                            var reg = REGISTRY.get(type.name());
                            if (reg == null || reg.schema != type.schema()) continue;
                            listeners.put(i, reg);
                        } else if (type.schema() != 1 || !FeedbackClient.supports(type.name())) continue;
                        supported.set(i);
                    }
                }
                return ready(open.epoch(), open.types().size(), supported);
            }
            if (open == null || waiting || !dimension.equals(open.dimension())) return null;
            if (batchEpoch(data) != open.epoch()) return null;
            var batch = readBatch(data, open, supported);
            if (batch.epoch() != open.epoch() || batch.seq() < next) return null;
            require(batch.seq() == next);
            apply(batch);
            next++;
        } catch (IOException | IllegalArgumentException invalid) {
            if (open != null && !waiting) {
                waiting = true;
                return resync(open.epoch(), next);
            }
        }
        return null;
    }

    private void apply(Batch batch) throws IOException {
        // Validate every baseline and the final object size before publishing even the first event.
        var updates = new HashMap<Key, State>();
        int count = objects.size();
        for (var item : batch.items()) {
            if (item.op() == EVENT) continue;
            var previous = objects.get(item.key());
            if (item.op() == REMOVE) {
                if (previous != null) count--;
                continue;
            }
            SyncFields snapshot = item.fields();
            if (item.op() == PATCH) {
                require(previous != null && previous.version == item.base());
                snapshot = previous.fields.apply(snapshot);
            }
            require(snapshot.size <= 8192);
            if (previous == null) count++;
            updates.put(item.key(), new State(item.version(), snapshot));
        }
        require(count <= SyncServer.MAX_VISIBLE);
        for (var item : batch.items()) {
            if (item.op() == EVENT) {
                invoke(() -> FeedbackClient.dispatch(item.event()));
                continue;
            }
            var key = item.key();
            var reg = listeners.get(key.type());
            boolean active = REGISTRY.get(open.types().get(key.type()).name()) == reg;
            if (item.op() == REMOVE) {
                if (objects.remove(key) != null && active) invoke(() -> reg.listener.onRemove(key.id()));
                continue;
            }
            var state = updates.get(key);
            objects.put(key, state);
            if (!active) continue;
            if (item.op() == FULL) invoke(() -> reg.listener.onFull(key.id(), state.fields));
            else {
                Set<Integer> changed = new HashSet<>(), removed = new HashSet<>();
                item.fields().values.forEach((id, value) -> (value == null ? removed : changed).add(id));
                invoke(() -> reg.listener.onPatch(key.id(), state.fields, Set.copyOf(changed), Set.copyOf(removed)));
            }
        }
    }

    private static void invoke(Runnable callback) {
        try { callback.run(); }
        catch (RuntimeException failure) {
            System.getLogger(SyncClient.class.getName()).log(System.Logger.Level.WARNING,
                    "Add-on sync callback failed", failure);
        }
    }

    public void reset() {
        objects.clear();
        listeners.forEach((i, reg) -> {
            if (REGISTRY.get(open.types().get(i).name()) == reg) invoke(reg.listener::onReset);
        });
        listeners.clear();
        supported.clear();
        open = null;
        waiting = false;
        next = 1;
    }
}
