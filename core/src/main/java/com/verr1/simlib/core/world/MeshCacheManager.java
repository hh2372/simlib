package com.verr1.simlib.core.world;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-chunk mesh cache driven by terrain version.
 *
 * <p>Each chunk is keyed by (worldId, chunkX, chunkZ). The cache stores the
 * {@code float[]} vertex array together with the terrain version it was built
 * from. When the terrain version changes the cached entry is invalidated.</p>
 */
public final class MeshCacheManager {

    private final Map<String, CachedMesh> cache = new ConcurrentHashMap<>();
    private final int maxEntries;
    private volatile long hits;
    private volatile long misses;
    private volatile long builds;
    private volatile long evictions;

    /**
     * Create a cache with the given maximum capacity.
     *
     * @param maxEntries maximum number of cached chunk meshes;
     *                   when exceeded the least-recently-built entries are evicted
     */
    public MeshCacheManager(int maxEntries) {
        this.maxEntries = Math.max(64, maxEntries);
    }

    /**
     * Create a cache with default capacity (4096 entries).
     */
    public MeshCacheManager() {
        this(4096);
    }

    /**
     * Get or build the mesh for a chunk.
     *
     * @param worldId      world identifier
     * @param chunkX       chunk X coordinate
     * @param chunkZ       chunk Z coordinate
     * @param terrainVersion current terrain version
     * @param center       the center chunk
     * @param chunkMap     all available chunks (for neighborhood lookup)
     * @param lodStep      LOD merge step
     * @return float[] vertex array
     */
    public float[] getOrBuild(
            String worldId,
            int chunkX,
            int chunkZ,
            long terrainVersion,
            LodTerrainChunk center,
            Map<String, LodTerrainChunk> chunkMap,
            int lodStep
    ) {
        String key = cacheKey(worldId, chunkX, chunkZ, lodStep);
        CachedMesh cached = cache.get(key);

        if (cached != null && cached.terrainVersion == terrainVersion) {
            hits++;
            return cached.vertices;
        }

        misses++;
        builds++;
        float[] mesh = TerrainMeshBuilder.buildChunkMesh(center, chunkMap, lodStep);
        putInternal(key, new CachedMesh(mesh, terrainVersion, System.nanoTime()));
        return mesh;
    }

    /**
     * Get the mesh from cache if present and version matches, or null.
     */
    public float[] getIfCurrent(String worldId, int chunkX, int chunkZ,
            int lodStep, long terrainVersion) {
        String key = cacheKey(worldId, chunkX, chunkZ, lodStep);
        CachedMesh cached = cache.get(key);
        if (cached != null && cached.terrainVersion == terrainVersion) {
            hits++;
            return cached.vertices;
        }
        misses++;
        return null;
    }

    /**
     * Put a mesh into the cache directly.
     */
    public void put(String worldId, int chunkX, int chunkZ,
            int lodStep, float[] vertices, long terrainVersion) {
        String key = cacheKey(worldId, chunkX, chunkZ, lodStep);
        putInternal(key, new CachedMesh(vertices, terrainVersion, System.nanoTime()));
    }

    /**
     * Clear all entries.
     */
    public void clear() {
        cache.clear();
    }

    public int size() {
        return cache.size();
    }

    public long hits() {
        return hits;
    }

    public long misses() {
        return misses;
    }

    public long builds() {
        return builds;
    }

    public long evictions() {
        return evictions;
    }

    // ---- internal ----

    private String cacheKey(String worldId, int chunkX, int chunkZ, int lodStep) {
        return worldId + ":" + chunkX + ":" + chunkZ + ":lod" + lodStep;
    }

    private void putInternal(String key, CachedMesh mesh) {
        CachedMesh old = cache.put(key, mesh);
        if (old == null && cache.size() > maxEntries) {
            evictOldest();
        }
    }

    private void evictOldest() {
        // Evict approximately 10% of entries, preferring the oldest
        int toEvict = Math.max(1, maxEntries / 10);
        Iterator<Map.Entry<String, CachedMesh>> iter = cache.entrySet().iterator();
        // Find the entry with the oldest build time
        long oldestTime = Long.MAX_VALUE;
        String oldestKey = null;
        int evicted = 0;
        while (iter.hasNext() && evicted < toEvict) {
            Map.Entry<String, CachedMesh> entry = iter.next();
            if (entry.getValue().buildTimeNanos < oldestTime) {
                oldestTime = entry.getValue().buildTimeNanos;
                oldestKey = entry.getKey();
                iter.remove();
                evicted++;
                evictions++;
            }
            // Fallback: just remove first if we already found oldest
            if (oldestKey == null) {
                iter.remove();
                evicted++;
                evictions++;
            }
        }
    }

    private record CachedMesh(float[] vertices, long terrainVersion, long buildTimeNanos) {
    }
}
