package com.verr1.simlib.core.world;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.function.ToIntFunction;

/** Main-thread distance bands for live chunk capture. FIFO within each band. */
public final class TerrainCaptureQueue<T> {
    private static final int BANDS = 34;
    private final LinkedHashMap<T, Integer> rotation = new LinkedHashMap<>();
    private final java.util.List<LinkedHashSet<T>> bands = new java.util.ArrayList<>(BANDS);
    private final ToIntFunction<T> distance;

    /** Distances are in chunks. Nonnegative distances beyond the last band share a queue. */
    public TerrainCaptureQueue(ToIntFunction<T> distance) {
        this.distance = distance;
        for (int i = 0; i < BANDS; i++) bands.add(new LinkedHashSet<>());
    }

    private int band(T value) {
        return Math.max(0, Math.min(BANDS - 1, distance.applyAsInt(value)));
    }

    public void add(T value) {
        int b = band(value);
        if (rotation.putIfAbsent(value, b) == null) bands.get(b).add(value);
    }

    /** Refresh a bounded slice after player movement without sorting the backlog. */
    public void refresh(int count) {
        for (int i = Math.min(count, rotation.size()); i > 0; i--) {
            T value = rotation.keySet().iterator().next();
            int old = rotation.remove(value);
            int current = band(value);
            rotation.put(value, current);
            if (old != current) {
                bands.get(old).remove(value);
                bands.get(current).add(value);
            }
        }
    }

    public T poll() {
        for (var band : bands) {
            if (band.isEmpty()) continue;
            T value = band.iterator().next();
            remove(value);
            return value;
        }
        return null;
    }

    public void remove(T value) {
        Integer index = rotation.remove(value);
        if (index != null) bands.get(index).remove(value);
    }

    public boolean contains(T value) { return rotation.containsKey(value); }
    public int size() { return rotation.size(); }

    public void clear() {
        rotation.clear();
        bands.forEach(LinkedHashSet::clear);
    }
}
