package com.verr1.simlib.core.sync;

import java.util.*;

/** Immutable object snapshot. A null value in a delta deletes the field, empty bytes are a value. */
public final class SyncFields {
    static final SyncFields EMPTY = new SyncFields(Map.of());
    final NavigableMap<Integer, byte[]> values;
    final int size;
    final long mask;

    // All values crossing the public API are copied. Internal snapshots share frozen arrays.
    SyncFields(Map<Integer, byte[]> fields) {
        values = Collections.unmodifiableNavigableMap(new TreeMap<>(fields));
        int bytes = 1;
        long bits = 0;
        for (var entry : values.entrySet()) {
            int id = entry.getKey();
            byte[] data = entry.getValue();
            check(id, data);
            bits |= 1L << id;
            int length = data == null ? 0 : data.length;
            bytes += 2 + length + (length >= 127 ? 1 : 0);
        }
        mask = bits;
        size = bytes;
    }

    static void check(int id, byte[] value) {
        if (id < 0 || id >= 64 || value != null && value.length > 4096)
            throw new IllegalArgumentException("Invalid sync field ID or size");
    }

    public byte[] get(int field) {
        var value = values.get(field);
        return value == null ? null : value.clone();
    }

    public Set<Integer> ids() { return values.navigableKeySet(); }

    SyncFields apply(SyncFields changes) {
        TreeMap<Integer, byte[]> next = null;
        for (var e : changes.values.entrySet()) {
            if (Arrays.equals(values.get(e.getKey()), e.getValue())) continue;
            if (next == null) next = new TreeMap<>(values);
            if (e.getValue() == null) next.remove(e.getKey());
            else next.put(e.getKey(), e.getValue());
        }
        return next == null ? this : new SyncFields(next);
    }

    SyncFields diff(SyncFields newer) {
        if (this == newer) return EMPTY;
        var changed = new TreeMap<Integer, byte[]>();
        for (long bits = mask | newer.mask; bits != 0; bits &= bits - 1) {
            int index = Long.numberOfTrailingZeros(bits);
            byte[] after = newer.values.get(index);
            if (!Arrays.equals(values.get(index), after)) changed.put(index, after);
        }
        return changed.isEmpty() ? EMPTY : new SyncFields(changed);
    }
}
