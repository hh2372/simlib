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
    public static final int[] LOD_STEPS = {1, 2, 4, 8, 16, 32};
    private static final int[] LEGACY_STEPS = {1, 2, 4, 8, 16};
    private static final long DEFAULT_CACHE_BYTES = 256L * 1024L * 1024L;

    private final LodWorldServer lodServer;
    private final long maxCacheBytes;
    private final int maxSourceChunks;
    private final Map<String, WorldIndex> worldIndexes = new ConcurrentHashMap<>();
    private record LegacyWindow(int x, int z, WorldIndex index) {}
    private final Map<String, LegacyWindow> startupWindows = new ConcurrentHashMap<>();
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
        TerrainStore pages = lodServer.engine().terrainPages(worldId);
        return manifestJson(worldId, pages, index(worldId), false);
    }

    /** A bounded first view. No global traversal, file reads or ray-cache promotions on v3. */
    public String nearbyManifestJson(String worldId, int centerX, int centerZ) {
        TerrainStore pages = lodServer.engine().terrainPages(worldId);
        if (pages == null) {
            WorldIndex window = legacyWindow(worldId, centerX, centerZ);
            startupWindows.put(worldId, new LegacyWindow(centerX, centerZ, window));
            return manifestJson(worldId, null, window, true);
        }
        long version = pages.contentVersion;
        TerrainSpatialIndex tree = pages.capture().tree;
        List<TileInfo> tiles = new ArrayList<>(9);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int tx = centerX + dx, tz = centerZ + dz;
                TileAccumulator tile = new TileAccumulator(tx, tz);
                // Match the full tree visit order (4x4 subtrees, then their pages).
                for (int z = 0; z < TILE_CHUNKS; z += 4) {
                    for (int x = 0; x < TILE_CHUNKS; x += 4) {
                        int cx = tx * TILE_CHUNKS + x, cz = tz * TILE_CHUNKS + z;
                        for (int i = 0; i < 16; i++) {
                            int px = cx + (i & 3), pz = cz + (i >> 2);
                            var page = tree.page(px, pz);
                            if (page != null && page.min() <= page.max()) tile.add(px, pz, page.version());
                        }
                    }
                }
                if (tile.count > 0) tiles.add(tile.finish());
            }
        }
        return manifestJson(worldId, pages, new WorldIndex(version, Map.of(), tiles), true);
    }

    private WorldIndex legacyWindow(String worldId, int centerX, int centerZ) {
        long version = lodServer.terrainVersion(worldId);
        // Include a halo for the widest legacy LOD, but enumerate only the inner tiles.
        int halo = (LEGACY_STEPS[LEGACY_STEPS.length - 1] + 7) / 8;
        int minX = (centerX - 1) * TILE_CHUNKS - halo, minZ = (centerZ - 1) * TILE_CHUNKS - halo;
        int maxX = (centerX + 2) * TILE_CHUNKS + halo - 1, maxZ = (centerZ + 2) * TILE_CHUNKS + halo - 1;
        var engine = lodServer.engine();
        var chunks = engine.terrainStore().windowInfos(worldId, minX, minZ, maxX, maxZ);
        Map<Long, TileAccumulator> tiles = new LinkedHashMap<>();
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            long key = pair(x,z);
            var memory = engine.terrainChunk(worldId, x, z).orElse(null);
            if (memory != null) chunks.put(key, new LodTerrainSnapshot.ChunkInfo(x,z,memory.version(),0,0));
            var info = chunks.get(key);
            if (info == null) continue;
            int tx = Math.floorDiv(x, TILE_CHUNKS), tz = Math.floorDiv(z, TILE_CHUNKS);
            if (Math.abs(tx - centerX) <= 1 && Math.abs(tz - centerZ) <= 1) {
                tiles.computeIfAbsent(pair(tx,tz), k -> new TileAccumulator(tx,tz)).add(x,z,info.version());
            }
        }
        return new WorldIndex(version, chunks, tiles.values().stream().map(TileAccumulator::finish).toList());
    }

    private WorldIndex legacyTileIndex(String worldId, int x, int z) {
        LegacyWindow window = startupWindows.get(worldId);
        if (window != null && Math.abs((long)x - window.x) <= 1 && Math.abs((long)z - window.z) <= 1
                && window.index.terrainVersion == lodServer.terrainVersion(worldId)) return window.index;
        return index(worldId);
    }

    private String manifestJson(String worldId, TerrainStore pages, WorldIndex index, boolean partial) {
        int[] steps = pages == null ? LEGACY_STEPS : LOD_STEPS;
        float scale = pages == null ? TerrainTileMesh.POSITION_SCALE : 1f;
        StringBuilder json = new StringBuilder(512 + index.tiles.size() * 88);
        json.append('{');
        json.append("\"formatVersion\":1,");
        if (partial) json.append("\"partial\":true,");
        json.append("\"worldId\":\"").append(escape(worldId)).append("\",");
        json.append("\"terrainVersion\":").append(index.terrainVersion).append(',');
        json.append("\"tileChunks\":").append(TILE_CHUNKS).append(',');
        json.append("\"positionScale\":").append(scale).append(',');
        json.append("\"lods\":[");
        for (int level = 0; level < steps.length; level++) {
            if (level > 0) {
                json.append(',');
            }
            json.append("{\"level\":").append(level)
                    .append(",\"step\":").append(steps[level])
                    .append(",\"voxelSize\":").append(steps[level] * scale)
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

    /** Cache promotion and eviction must not request new meshes. */
    public long contentVersion(String worldId) {
        var pages=lodServer.engine().terrainPages(worldId);
        return pages==null ? lodServer.terrainVersion(worldId) : pages.contentVersion;
    }

    public String diagnostics(String worldId) {
        TerrainStore pages=lodServer.engine().terrainPages(worldId);
        if (pages==null) return "{}";
        var d=pages.diagnostics();
        return "{\"bytes\":"+d.bytes()+",\"budget\":"+d.budget()+",\"disk\":"+d.diskBytes()
                +",\"hits\":"+d.hits()+",\"misses\":"+d.misses()+",\"loads\":"+d.loads()
                +",\"loadNanos\":"+d.loadNanos()+",\"queued\":"+d.queued()+",\"dirty\":"+d.dirty()
                +",\"errors\":"+d.errors()+",\"scanned\":"+d.scanned()+",\"total\":"+d.total()
                +",\"baked\":"+d.baked()+"}";
    }

    public byte[] tile(String worldId, int tileX, int tileZ, int lodLevel) {
        TerrainStore pages = lodServer.engine().terrainPages(worldId);
        int level = Math.max(0, Math.min((pages==null ? LEGACY_STEPS : LOD_STEPS).length - 1, lodLevel));
        int lodStep = LOD_STEPS[level];
        WorldIndex index = pages==null ? legacyTileIndex(worldId, tileX, tileZ) : new WorldIndex(pages.contentVersion,Map.of(),List.of());
        List<LodTerrainSnapshot.ChunkInfo> relevant = relevantChunks(index, tileX, tileZ,
                pages == null ? lodStep : Math.max(1,lodStep/2), pages==null ? null : pages.capture().tree);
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
            if (pages != null) {
                byte[] encoded = SlmtEncoder.encode(TerrainTileMeshBuilder.buildPages(pages,relevant,
                        tileX,tileZ,TILE_CHUNKS,lodStep,index.terrainVersion,contentVersion));
                cachePut(key,encoded);
                return encoded;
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
        startupWindows.clear();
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
        TerrainStore pages = lodServer.engine().terrainPages(worldId);
        long terrainVersion = pages == null ? lodServer.terrainVersion(worldId) : pages.contentVersion;
        WorldIndex current = worldIndexes.get(worldId);
        if (current != null && current.terrainVersion == terrainVersion) {
            return current;
        }
        return worldIndexes.compute(worldId, (ignored, existing) -> {
            if (existing != null && existing.terrainVersion == terrainVersion) {
                return existing;
            }
            if (pages != null) {
                Map<Long, TileAccumulator> tiles=new HashMap<>();
                pages.capture().tree.visit((x,z,p) -> {
                    if (p.min()>p.max()) return;
                    int tx=Math.floorDiv(x,TILE_CHUNKS),tz=Math.floorDiv(z,TILE_CHUNKS);
                    tiles.computeIfAbsent(pair(tx,tz), k -> new TileAccumulator(tx,tz))
                            .add(x, z, p.version());
                });
                return new WorldIndex(terrainVersion,Map.of(),tiles.values().stream().map(TileAccumulator::finish)
                        .sorted(Comparator.comparingInt(TileInfo::tileX).thenComparingInt(TileInfo::tileZ)).toList());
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
                        .add(info.chunkX(), info.chunkZ(), info.version());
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
            int lodStep, TerrainSpatialIndex tree
    ) {
        int haloChunks = Math.max(1, (lodStep + 7) / 8);
        int minChunkX = tileX * TILE_CHUNKS - haloChunks;
        int minChunkZ = tileZ * TILE_CHUNKS - haloChunks;
        int maxChunkX = (tileX + 1) * TILE_CHUNKS + haloChunks;
        int maxChunkZ = (tileZ + 1) * TILE_CHUNKS + haloChunks;
        List<LodTerrainSnapshot.ChunkInfo> relevant = new ArrayList<>();
        for (int chunkX = minChunkX; chunkX < maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ < maxChunkZ; chunkZ++) {
                if (tree!=null) {
                    var p=tree.page(chunkX,chunkZ);
                    if (p!=null && p.min()<=p.max())
                        relevant.add(new LodTerrainSnapshot.ChunkInfo(chunkX,chunkZ,p.version(),p.version(),1));
                    continue;
                }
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
        return TerrainSpatialIndex.key(x,z);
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

        void add(int x, int z, long chunkVersion) {
            version = mix(version, x);
            version = mix(version, z);
            version = mix(version, chunkVersion);
            count++;
        }

        TileInfo finish() {
            return new TileInfo(tileX, tileZ, version == 0L ? 1L : version, count);
        }
    }
}
