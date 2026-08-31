package com.verr1.simlib.core.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Backend for the viewer's full-world, multi-LOD terrain stream. */
public final class TerrainTileService {
    public static final int TILE_CHUNKS = 8;
    public static final int[] LOD_STEPS = {1, 2, 4, 8, 16};
    private static final long DEFAULT_CACHE_BYTES = 256L * 1024L * 1024L;

    private final LodWorldServer lodServer;
    private final long maxCacheBytes;
    private final int maxSourceChunks;
    private final Map<String, WorldIndex> worldIndexes = new ConcurrentHashMap<>();
    private final LinkedHashMap<CacheKey, byte[]> encodedCache = new LinkedHashMap<>(64, 0.75f, true);
    private final LinkedHashMap<SourceKey, LodTerrainChunk> sourceChunkCache = new LinkedHashMap<>(256, 0.75f, true);
    private final Object[] buildLocks = new Object[64];
    private long cacheBytes;
    private long cacheHits;
    private long cacheMisses;

    public TerrainTileService(LodWorldServer lodServer) {
        this(lodServer, Long.getLong("simlib.viewer.terrainCacheBytes", DEFAULT_CACHE_BYTES));
    }

    public TerrainTileService(LodWorldServer lodServer, long maxCacheBytes) {
        this.lodServer = Objects.requireNonNull(lodServer, "lodServer");
        this.maxCacheBytes = Math.max(16L * 1024L * 1024L, maxCacheBytes);
        this.maxSourceChunks = Math.max(256, Integer.getInteger("simlib.viewer.sourceChunkCache", 8192));
        for (int i = 0; i < buildLocks.length; i++) {
            buildLocks[i] = new Object();
        }
    }

    public String manifestJson(String worldId) {
        WorldIndex index = index(worldId);
        StringBuilder json = new StringBuilder(512 + index.tiles.size() * 88);
        json.append('{');
        json.append("\"formatVersion\":1,");
        json.append("\"worldId\":\"").append(escape(worldId)).append("\",");
        json.append("\"terrainVersion\":").append(index.terrainVersion).append(',');
        json.append("\"tileChunks\":").append(TILE_CHUNKS).append(',');
        json.append("\"positionScale\":").append(TerrainTileMesh.POSITION_SCALE).append(',');
        json.append("\"lods\":[");
        for (int level = 0; level < LOD_STEPS.length; level++) {
            if (level > 0) {
                json.append(',');
            }
            json.append("{\"level\":").append(level)
                    .append(",\"step\":").append(LOD_STEPS[level])
                    .append(",\"voxelSize\":").append(LOD_STEPS[level] * TerrainTileMesh.POSITION_SCALE)
                    .append('}');
        }
        json.append("],\"tiles\":[");
        for (int i = 0; i < index.tiles.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            TileInfo tile = index.tiles.get(i);
            json.append("{\"x\":").append(tile.tileX)
                    .append(",\"z\":").append(tile.tileZ)
                    .append(",\"version\":\"").append(Long.toUnsignedString(tile.version)).append('\"')
                    .append(",\"chunks\":").append(tile.chunkCount)
                    .append('}');
        }
        json.append("],\"cache\":{")
                .append("\"entries\":").append(cacheEntries()).append(',')
                .append("\"bytes\":").append(cacheSizeBytes()).append(',')
                .append("\"hits\":").append(cacheHits()).append(',')
                .append("\"misses\":").append(cacheMisses())
                .append("}} ");
        return json.toString();
    }

    public byte[] tile(String worldId, int tileX, int tileZ, int lodLevel) {
        int level = Math.max(0, Math.min(LOD_STEPS.length - 1, lodLevel));
        int lodStep = LOD_STEPS[level];
        WorldIndex index = index(worldId);
        List<LodTerrainSnapshot.ChunkInfo> relevant = relevantChunks(index, tileX, tileZ, lodStep);
        long contentVersion = contentVersion(tileX, tileZ, lodStep, relevant);
        CacheKey key = new CacheKey(worldId, tileX, tileZ, level, contentVersion);
        byte[] cached = cacheGet(key);
        if (cached != null) {
            return cached;
        }

        Object buildLock = buildLocks[Math.floorMod(key.hashCode(), buildLocks.length)];
        synchronized (buildLock) {
            cached = cacheGetWithoutStats(key);
            if (cached != null) {
                return cached;
            }
            List<LodTerrainChunk> chunks = loadSourceChunks(worldId, relevant);
            TerrainTileMesh mesh = TerrainTileMeshBuilder.build(
                    chunks,
                    tileX,
                    tileZ,
                    TILE_CHUNKS,
                    lodStep,
                    index.terrainVersion,
                    contentVersion
            );
            byte[] encoded = SlmtEncoder.encode(mesh);
            cachePut(key, encoded);
            return encoded;
        }
    }

    public void clear() {
        worldIndexes.clear();
        synchronized (encodedCache) {
            encodedCache.clear();
            cacheBytes = 0L;
        }
        synchronized (sourceChunkCache) {
            sourceChunkCache.clear();
        }
    }

    public int cacheEntries() {
        synchronized (encodedCache) {
            return encodedCache.size();
        }
    }

    public long cacheSizeBytes() {
        synchronized (encodedCache) {
            return cacheBytes;
        }
    }

    public long cacheHits() {
        synchronized (encodedCache) {
            return cacheHits;
        }
    }

    public long cacheMisses() {
        synchronized (encodedCache) {
            return cacheMisses;
        }
    }

    private WorldIndex index(String worldId) {
        long terrainVersion = lodServer.terrainVersion(worldId);
        WorldIndex current = worldIndexes.get(worldId);
        if (current != null && current.terrainVersion == terrainVersion) {
            return current;
        }
        return worldIndexes.compute(worldId, (ignored, existing) -> {
            if (existing != null && existing.terrainVersion == terrainVersion) {
                return existing;
            }
            LodTerrainSnapshot.ChunkInfoPage page = lodServer.terrainChunkInfoPageIncludingStored(
                    worldId, 0.0, 0.0, Double.MAX_VALUE, Integer.MAX_VALUE);
            List<LodTerrainSnapshot.ChunkInfo> chunks = new ArrayList<>(page.chunks());
            chunks.sort(Comparator
                    .comparingInt(LodTerrainSnapshot.ChunkInfo::chunkX)
                    .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkZ));
            Map<Long, LodTerrainSnapshot.ChunkInfo> byPosition = new HashMap<>(chunks.size() * 2);
            Map<Long, TileAccumulator> tileAccumulators = new HashMap<>();
            for (LodTerrainSnapshot.ChunkInfo info : chunks) {
                byPosition.put(pair(info.chunkX(), info.chunkZ()), info);
                int tileX = Math.floorDiv(info.chunkX(), TILE_CHUNKS);
                int tileZ = Math.floorDiv(info.chunkZ(), TILE_CHUNKS);
                tileAccumulators.computeIfAbsent(pair(tileX, tileZ), ignoredKey -> new TileAccumulator(tileX, tileZ))
                        .add(info);
            }
            List<TileInfo> tiles = tileAccumulators.values().stream()
                    .map(TileAccumulator::finish)
                    .sorted(Comparator.comparingInt(TileInfo::tileX).thenComparingInt(TileInfo::tileZ))
                    .toList();
            // Map.copyOf builds an ImmutableCollections MapN whose salted probe table is
            // quadratic-pathological at this scale (262k chunks = effectively forever);
            // wrap instead (O(1)) — the map is already private and fully built here.
            return new WorldIndex(terrainVersion,
                    java.util.Collections.unmodifiableMap(byPosition), tiles);
        });
    }

    private List<LodTerrainChunk> loadSourceChunks(
            String worldId,
            List<LodTerrainSnapshot.ChunkInfo> requested
    ) {
        List<LodTerrainChunk> result = new ArrayList<>(requested.size());
        List<LodTerrainSnapshot.ChunkInfo> missing = new ArrayList<>();
        synchronized (sourceChunkCache) {
            for (LodTerrainSnapshot.ChunkInfo info : requested) {
                SourceKey key = new SourceKey(worldId, info.chunkX(), info.chunkZ(), info.version());
                LodTerrainChunk cached = sourceChunkCache.get(key);
                if (cached == null) {
                    missing.add(info);
                } else {
                    result.add(cached);
                }
            }
        }
        List<LodTerrainChunk> loaded = lodServer.terrainChunks(worldId, missing);
        if (!loaded.isEmpty()) {
            Map<Long, Long> versions = new HashMap<>();
            for (LodTerrainSnapshot.ChunkInfo info : missing) {
                versions.put(pair(info.chunkX(), info.chunkZ()), info.version());
            }
            synchronized (sourceChunkCache) {
                for (LodTerrainChunk chunk : loaded) {
                    long version = versions.getOrDefault(pair(chunk.chunkX(), chunk.chunkZ()), chunk.version());
                    sourceChunkCache.entrySet().removeIf(entry -> {
                        SourceKey key = entry.getKey();
                        return key.worldId.equals(worldId)
                                && key.chunkX == chunk.chunkX()
                                && key.chunkZ == chunk.chunkZ()
                                && key.version != version;
                    });
                    sourceChunkCache.put(new SourceKey(
                            worldId, chunk.chunkX(), chunk.chunkZ(), version), chunk);
                    result.add(chunk);
                }
                var iterator = sourceChunkCache.entrySet().iterator();
                while (sourceChunkCache.size() > maxSourceChunks && iterator.hasNext()) {
                    iterator.next();
                    iterator.remove();
                }
            }
        }
        return result;
    }

    private static List<LodTerrainSnapshot.ChunkInfo> relevantChunks(
            WorldIndex index,
            int tileX,
            int tileZ,
            int lodStep
    ) {
        int haloChunks = Math.max(1, (lodStep + 7) / 8);
        int minChunkX = tileX * TILE_CHUNKS - haloChunks;
        int minChunkZ = tileZ * TILE_CHUNKS - haloChunks;
        int maxChunkX = (tileX + 1) * TILE_CHUNKS + haloChunks;
        int maxChunkZ = (tileZ + 1) * TILE_CHUNKS + haloChunks;
        List<LodTerrainSnapshot.ChunkInfo> relevant = new ArrayList<>();
        for (int chunkX = minChunkX; chunkX < maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ < maxChunkZ; chunkZ++) {
                LodTerrainSnapshot.ChunkInfo info = index.byPosition.get(pair(chunkX, chunkZ));
                if (info != null) {
                    relevant.add(info);
                }
            }
        }
        relevant.sort(Comparator
                .comparingInt(LodTerrainSnapshot.ChunkInfo::chunkX)
                .thenComparingInt(LodTerrainSnapshot.ChunkInfo::chunkZ));
        return relevant;
    }

    private static long contentVersion(
            int tileX,
            int tileZ,
            int lodStep,
            List<LodTerrainSnapshot.ChunkInfo> chunks
    ) {
        long hash = 0xcbf29ce484222325L;
        hash = mix(hash, tileX);
        hash = mix(hash, tileZ);
        hash = mix(hash, lodStep);
        for (LodTerrainSnapshot.ChunkInfo chunk : chunks) {
            hash = mix(hash, chunk.chunkX());
            hash = mix(hash, chunk.chunkZ());
            hash = mix(hash, chunk.version());
        }
        return hash == 0L ? 1L : hash;
    }

    private byte[] cacheGet(CacheKey key) {
        synchronized (encodedCache) {
            byte[] value = encodedCache.get(key);
            if (value == null) {
                cacheMisses++;
            } else {
                cacheHits++;
            }
            return value;
        }
    }

    private byte[] cacheGetWithoutStats(CacheKey key) {
        synchronized (encodedCache) {
            return encodedCache.get(key);
        }
    }

    private void cachePut(CacheKey key, byte[] value) {
        synchronized (encodedCache) {
            encodedCache.entrySet().removeIf(entry -> {
                CacheKey existing = entry.getKey();
                boolean staleVariant = existing.worldId.equals(key.worldId)
                        && existing.tileX == key.tileX
                        && existing.tileZ == key.tileZ
                        && existing.lodLevel == key.lodLevel
                        && existing.contentVersion != key.contentVersion;
                if (staleVariant) {
                    cacheBytes -= entry.getValue().length;
                }
                return staleVariant;
            });
            byte[] old = encodedCache.put(key, value);
            if (old != null) {
                cacheBytes -= old.length;
            }
            cacheBytes += value.length;
            var iterator = encodedCache.entrySet().iterator();
            while (cacheBytes > maxCacheBytes && iterator.hasNext()) {
                Map.Entry<CacheKey, byte[]> eldest = iterator.next();
                cacheBytes -= eldest.getValue().length;
                iterator.remove();
            }
        }
    }

    private static long mix(long hash, long value) {
        hash ^= value;
        return hash * 0x100000001b3L;
    }

    private static long pair(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private record WorldIndex(
            long terrainVersion,
            Map<Long, LodTerrainSnapshot.ChunkInfo> byPosition,
            List<TileInfo> tiles
    ) { }

    private record TileInfo(int tileX, int tileZ, long version, int chunkCount) { }

    private record CacheKey(
            String worldId,
            int tileX,
            int tileZ,
            int lodLevel,
            long contentVersion
    ) { }

    private record SourceKey(String worldId, int chunkX, int chunkZ, long version) { }

    private static final class TileAccumulator {
        private final int tileX;
        private final int tileZ;
        private long version = 0xcbf29ce484222325L;
        private int count;

        private TileAccumulator(int tileX, int tileZ) {
            this.tileX = tileX;
            this.tileZ = tileZ;
        }

        void add(LodTerrainSnapshot.ChunkInfo info) {
            version = mix(version, info.chunkX());
            version = mix(version, info.chunkZ());
            version = mix(version, info.version());
            count++;
        }

        TileInfo finish() {
            return new TileInfo(tileX, tileZ, version == 0L ? 1L : version, count);
        }
    }
}
