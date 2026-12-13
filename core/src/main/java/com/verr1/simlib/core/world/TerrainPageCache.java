package com.verr1.simlib.core.world;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** One per save. Only the I/O worker and live publisher mutate the two LRU segments.
 * Readers enqueue sampled access notices without acquiring the eviction lock. */
final class TerrainPageCache {
    final long budget = Math.max(1L, Math.min(65536L, Long.getLong("simlib.terrain.cacheMiB",512L))) << 20;
    final ExecutorService io;
    record Key(TerrainStore store,int x,int z) {}
    private final Map<Key,Long> probation = new LinkedHashMap<>(256,.75f,true);
    private final Map<Key,Long> frequent = new LinkedHashMap<>(256,.75f,true);
    private final Queue<Key> touches = new ConcurrentLinkedQueue<>();
    private final AtomicInteger noticeCount = new AtomicInteger();
    final Semaphore requests = new Semaphore(1024);
    volatile long bytes;
    private long protectedBytes;

    TerrainPageCache(ExecutorService io) { this.io = io; }

    void touch(TerrainStore store,int x,int z) {
        if (ThreadLocalRandom.current().nextInt(32) == 0) protect(store,x,z);
    }

    // Explicit working-set requests must refresh even when the page was already resident.
    void protect(TerrainStore store,int x,int z) {
        if (noticeCount.get() < 4096) {
            noticeCount.incrementAndGet();
            touches.add(new Key(store,x,z));
        }
    }

    void forget(TerrainStore store,int x,int z) {
        Key key = new Key(store,x,z);
        Long prev = probation.remove(key);
        if (prev != null) bytes -= prev;
        prev = frequent.remove(key);
        if (prev != null) { bytes -= prev; protectedBytes -= prev; }
    }

    void admit(TerrainStore store,int x,int z,TerrainChunkData data) {
        forget(store,x,z);
        Key key = new Key(store,x,z);
        probation.put(key,data.bytes);
        bytes += data.bytes;
        trim();
    }

    void trim() {
        Key k;
        while ((k = touches.poll()) != null) {
            noticeCount.decrementAndGet();
            Long size = probation.remove(k);
            if (size != null) {
                frequent.put(k,size);
                protectedBytes += size;
            } else frequent.get(k);
        }
        while (protectedBytes > budget * 3 / 4) {
            Key first = frequent.keySet().iterator().next();
            long n = frequent.remove(first);
            protectedBytes -= n;
            probation.put(first,n);
        }
        evict(probation,null);
        evict(frequent,null);
    }

    int compact(TerrainStore store) { return evict(probation,store) + evict(frequent,store); }

    private int evict(Map<Key,Long> segment,TerrainStore only) {
        int count = 0;
        var iter = segment.entrySet().iterator();
        while (iter.hasNext() && (only != null || bytes > budget)) {
            var entry = iter.next();
            Key key = entry.getKey();
            if (only != null && only != key.store) continue;
            if (key.store.evict(key.x,key.z)) {
                bytes -= entry.getValue();
                if (segment == frequent) protectedBytes -= entry.getValue();
                iter.remove();
                count++;
            }
        }
        return count;
    }
}
