package com.verr1.simlib.core.world;


import com.verr1.simlib.core.sensor.SensorMaterialCode;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class LodTerrainFileStore implements AutoCloseable {
    private static final String TEXT_HEADER = "simlib-terrain-v1";
    private static final int BINARY_MAGIC = 0x534C4F42; // SLOB
    private static final int BINARY_VERSION = 5;
    private static final int REGION_MAGIC = 0x534C4F52; // SLOR
    private static final int REGION_VERSION = 2;
    private static final int REGION_SIZE = 32;
    private static final int REGION_ENTRY_COUNT = REGION_SIZE * REGION_SIZE;
    private static final int REGION_HEADER_SIZE = 4 + 2 + 2 + 4 + 4 + 4;
    private static final int REGION_ENTRY_SIZE = 8 + 4 + 8 + 4 + 4;

    private final Path root;
    private final ConcurrentMap<String, LodTerrainChunk> pendingSaves = new ConcurrentHashMap<>();
    private final AtomicBoolean saveDrainScheduled = new AtomicBoolean();
    private final ExecutorService saveExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "simlib-lod-terrain-save");
        thread.setDaemon(true);
        return thread;
    });

    public LodTerrainFileStore(Path root) {
        this.root = Objects.requireNonNull(root, "root");
    }

    public static LodTerrainFileStore createDefault() {
        return new LodTerrainFileStore(Path.of("simlib-lod", "terrain"));
    }

    final TerrainPageCache pages = new TerrainPageCache(saveExecutor);

    public Path root() {
        return root;
    }

    public boolean exists(String worldId, int chunkX, int chunkZ) {
        return pendingSaves.containsKey(saveKey(worldId, chunkX, chunkZ))
                || regionEntryExists(worldId, chunkX, chunkZ)
                || Files.isRegularFile(binaryPath(worldId, chunkX, chunkZ))
                || Files.isRegularFile(textPath(worldId, chunkX, chunkZ));
    }

    public Optional<LodTerrainChunk> load(String worldId, int chunkX, int chunkZ) {
        LodTerrainChunk pending = pendingSaves.get(saveKey(worldId, chunkX, chunkZ));
        if (pending != null) {
            return Optional.of(pending);
        }
        Optional<LodTerrainChunk> regionChunk = loadRegionChunk(worldId, chunkX, chunkZ);
        if (regionChunk.isPresent()) {
            return regionChunk;
        }
        Path binaryFile = binaryPath(worldId, chunkX, chunkZ);
        if (Files.isRegularFile(binaryFile)) {
            try (InputStream inputStream = Files.newInputStream(binaryFile)) {
                return Optional.of(parseBinary(worldId, chunkX, chunkZ, inputStream));
            } catch (IOException | RuntimeException ignored) {
                return Optional.empty();
            }
        }
        Path textFile = textPath(worldId, chunkX, chunkZ);
        if (!Files.isRegularFile(textFile)) {
            return Optional.empty();
        }
        try {
            List<String> lines = Files.readAllLines(textFile, StandardCharsets.UTF_8);
            return Optional.of(parseText(worldId, chunkX, chunkZ, lines));
        } catch (IOException | RuntimeException ignored) {
            return Optional.empty();
        }
    }

    /**
     * Loads many chunks while reading every region file at most once. This is
     * the path used by viewer mesh tiles; calling {@link #load} once per chunk
     * would repeatedly reopen and rescan the same SLOR file.
     */
    public List<LodTerrainChunk> loadMany(
            String worldId,
            Collection<LodTerrainSnapshot.ChunkInfo> requested
    ) {
        if (requested.isEmpty()) {
            return List.of();
        }
        Map<Path, List<LodTerrainSnapshot.ChunkInfo>> byRegion = new LinkedHashMap<>();
        List<LodTerrainSnapshot.ChunkInfo> standalone = new ArrayList<>();
        for (LodTerrainSnapshot.ChunkInfo info : requested) {
            Path region = regionPath(worldId, regionCoord(info.chunkX()), regionCoord(info.chunkZ()));
            if (Files.isRegularFile(region)) {
                byRegion.computeIfAbsent(region, ignored -> new ArrayList<>()).add(info);
            } else {
                standalone.add(info);
            }
        }

        Map<String, LodTerrainChunk> loaded = new LinkedHashMap<>();
        for (Map.Entry<Path, List<LodTerrainSnapshot.ChunkInfo>> group : byRegion.entrySet()) {
            try {
                byte[] regionBytes = Files.readAllBytes(group.getKey());
                Map<Integer, RegionEntry> entries = readRegionEntries(regionBytes);
                for (LodTerrainSnapshot.ChunkInfo info : group.getValue()) {
                    RegionEntry entry = entries.get(regionEntryIndex(info.chunkX(), info.chunkZ()));
                    if (entry == null || !entry.validFor(regionBytes.length)) {
                        standalone.add(info);
                        continue;
                    }
                    try {
                        LodTerrainChunk chunk = parseBinary(
                                worldId,
                                info.chunkX(),
                                info.chunkZ(),
                                new ByteArrayInputStream(regionBytes, (int) entry.offset(), entry.length()));
                        loaded.put(saveKey(worldId, info.chunkX(), info.chunkZ()), chunk);
                    } catch (IOException | RuntimeException ignored) {
                        standalone.add(info);
                    }
                }
            } catch (IOException | RuntimeException error) {
                standalone.addAll(group.getValue());
            }
        }
        for (LodTerrainSnapshot.ChunkInfo info : standalone) {
            load(worldId, info.chunkX(), info.chunkZ()).ifPresent(chunk ->
                    loaded.putIfAbsent(saveKey(worldId, info.chunkX(), info.chunkZ()), chunk));
        }
        for (LodTerrainSnapshot.ChunkInfo info : requested) {
            String key = saveKey(worldId, info.chunkX(), info.chunkZ());
            LodTerrainChunk pending = pendingSaves.get(key);
            if (pending != null) {
                loaded.put(key, pending);
            }
        }
        return new ArrayList<>(loaded.values());
    }

    public List<LodTerrainChunk> loadWorld(String worldId) {
        Path worldDir = root.resolve(sanitize(worldId));
        if (!Files.isDirectory(worldDir)) {
            return List.of();
        }
        List<LodTerrainChunk> chunks = new ArrayList<>();
        Map<String, LodTerrainChunk> byKey = new LinkedHashMap<>();
        List<Path> regionFiles = listFiles(worldDir, path -> path.getFileName().toString().endsWith(".slor"));
        List<List<LodTerrainChunk>> regionChunks = LodParallelism.mapOrdered(
                regionFiles,
                2,
                (index, path) -> loadRegionFile(worldId, path)
        );
        for (List<LodTerrainChunk> loadedChunks : regionChunks) {
            for (LodTerrainChunk chunk : loadedChunks) {
                byKey.put(saveKey(chunk.worldId(), chunk.chunkX(), chunk.chunkZ()), chunk);
            }
        }

        List<Path> chunkFiles = listFiles(worldDir, path -> {
            String name = path.getFileName().toString();
            return name.endsWith(".slob") || name.endsWith(".slod");
        });
        List<Optional<LodTerrainChunk>> fileChunks = LodParallelism.mapOrdered(
                chunkFiles,
                4,
                (index, path) -> parseChunkFileName(path.getFileName().toString())
                        .flatMap(pos -> load(worldId, pos.chunkX(), pos.chunkZ()))
        );
        for (Optional<LodTerrainChunk> loadedChunk : fileChunks) {
            loadedChunk.ifPresent(chunk ->
                    byKey.putIfAbsent(saveKey(chunk.worldId(), chunk.chunkX(), chunk.chunkZ()), chunk));
        }
        chunks.addAll(byKey.values());
        return chunks;
    }

    private static List<Path> listFiles(Path directory, java.util.function.Predicate<Path> predicate) {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(predicate)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    /** Bounded legacy viewer lookup, including standalone files not covered by SLOR headers. */
    Map<Long, LodTerrainSnapshot.ChunkInfo> windowInfos(String worldId, int minX, int minZ, int maxX, int maxZ) {
        Map<Long, LodTerrainSnapshot.ChunkInfo> result = new HashMap<>();
        if (!Files.isDirectory(root.resolve(sanitize(worldId)))) return result;
        for (int rx = regionCoord(minX); rx <= regionCoord(maxX); rx++) {
            for (int rz = regionCoord(minZ); rz <= regionCoord(maxZ); rz++) {
                Path file = regionPath(worldId, rx, rz);
                if (!Files.isRegularFile(file)) continue;
                try {
                    for (RegionEntry entry : readRegionEntriesHeader(file).values()) {
                        int x = entry.chunkX(), z = entry.chunkZ();
                        if (x < minX || x > maxX || z < minZ || z > maxZ) continue;
                        result.put(TerrainSpatialIndex.key(x,z),
                                new LodTerrainSnapshot.ChunkInfo(x,z,entry.chunkVersion(),0,0));
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Same best-effort fallback as listChunkInfos for incomplete legacy files.
                }
            }
        }
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            long key = TerrainSpatialIndex.key(x,z);
            if (!result.containsKey(key) && (Files.isRegularFile(binaryPath(worldId,x,z))
                    || Files.isRegularFile(textPath(worldId,x,z)))) {
                result.put(key, new LodTerrainSnapshot.ChunkInfo(x,z,0,0,0));
            }
        }
        return result;
    }

    public List<LodTerrainSnapshot.ChunkInfo> listChunkInfos(String worldId) {
        Path worldDir = root.resolve(sanitize(worldId));
        if (!Files.isDirectory(worldDir)) {
            return List.of();
        }
        Map<String, LodTerrainSnapshot.ChunkInfo> byKey = new LinkedHashMap<>();
        List<Path> regionFiles = listFiles(
                worldDir, path -> path.getFileName().toString().endsWith(".slor"));
        List<List<LodTerrainSnapshot.ChunkInfo>> regionInfos = LodParallelism.mapOrdered(
                regionFiles,
                4,
                (index, path) -> {
                    try {
                        return readRegionEntriesHeader(path).values().stream()
                                .map(entry -> new LodTerrainSnapshot.ChunkInfo(
                                        entry.chunkX(),
                                        entry.chunkZ(),
                                        entry.chunkVersion(),
                                        0L,
                                        0))
                                .toList();
                    } catch (IOException | RuntimeException ignored) {
                        return List.of();
                    }
                });
        for (List<LodTerrainSnapshot.ChunkInfo> infos : regionInfos) {
            for (LodTerrainSnapshot.ChunkInfo info : infos) {
                byKey.put(saveKey(worldId, info.chunkX(), info.chunkZ()), info);
            }
        }

        List<Path> chunkFiles = listFiles(worldDir, path -> {
            String name = path.getFileName().toString();
            return name.endsWith(".slob") || name.endsWith(".slod");
        });
        for (Path path : chunkFiles) {
            parseChunkFileName(path.getFileName().toString()).ifPresent(pos -> {
                String key = saveKey(worldId, pos.chunkX(), pos.chunkZ());
                byKey.putIfAbsent(key, new LodTerrainSnapshot.ChunkInfo(
                        pos.chunkX(),
                        pos.chunkZ(),
                        0L,
                        0L,
                        0
                ));
            });
        }
        return new ArrayList<>(byKey.values());
    }

    public void save(LodTerrainChunk chunk) {
        try {
            saveRegionChunk(chunk);
            tryDelete(binaryPath(chunk.worldId(), chunk.chunkX(), chunk.chunkZ()));
            tryDelete(textPath(chunk.worldId(), chunk.chunkX(), chunk.chunkZ()));
        } catch (IOException ignored) {
        }
    }

    /**
     * Saves many chunks of one world in a single pass, grouping by region file (one write
     * per region instead of one read-modify-write per chunk). Used by the guidance world
     * baker; behavior identical to {@link #save} for the resulting file.
     */
    public void saveAll(String worldId, java.util.Collection<LodTerrainChunk> chunks) {
        java.util.Map<Long, List<LodTerrainChunk>> byRegion = new java.util.LinkedHashMap<>();
        for (LodTerrainChunk chunk : chunks) {
            long key = (((long) regionCoord(chunk.chunkX())) << 32)
                    ^ (regionCoord(chunk.chunkZ()) & 0xFFFFFFFFL);
            byRegion.computeIfAbsent(key, k -> new ArrayList<>()).add(chunk);
        }
        byRegion.forEach((key, regionChunks) -> {
            int regionX = (int) (key >> 32);
            int regionZ = (int) (long) key;
            java.util.Map<Integer, LodTerrainChunk> entries = new java.util.LinkedHashMap<>();
            Path file = regionPath(worldId, regionX, regionZ);
            try {
                if (Files.isRegularFile(file)) {
                    for (LodTerrainChunk existing : loadRegionFile(worldId, file)) {
                        entries.put(regionEntryIndex(existing.chunkX(), existing.chunkZ()), existing);
                    }
                }
                for (LodTerrainChunk chunk : regionChunks) {
                    entries.put(regionEntryIndex(chunk.chunkX(), chunk.chunkZ()), chunk);
                }
                writeRegionFile(file, regionX, regionZ, entries);
            } catch (IOException ignored) {
            }
        });
    }

    public void saveAsync(LodTerrainChunk chunk) {
        pendingSaves.put(saveKey(chunk.worldId(), chunk.chunkX(), chunk.chunkZ()), chunk);
        scheduleSaveDrain();
    }

    private void scheduleSaveDrain() {
        if (!saveDrainScheduled.compareAndSet(false, true)) {
            return;
        }
        saveExecutor.execute(this::drainPendingSaves);
    }

    private void drainPendingSaves() {
        try {
            while (!pendingSaves.isEmpty()) {
                for (String key : List.copyOf(pendingSaves.keySet())) {
                    LodTerrainChunk chunk = pendingSaves.get(key);
                    if (chunk != null) {
                        save(chunk);
                        pendingSaves.remove(key, chunk);
                    }
                }
            }
        } finally {
            saveDrainScheduled.set(false);
            if (!pendingSaves.isEmpty()) {
                scheduleSaveDrain();
            }
        }
    }

    @Override
    public void close() {
        saveExecutor.shutdown();
        try {
            if (!saveExecutor.awaitTermination(30, TimeUnit.SECONDS)) {
                saveExecutor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            saveExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static void writeBinary(LodTerrainChunk chunk, OutputStream outputStream) throws IOException {
        DataOutputStream output = new DataOutputStream(outputStream);
        output.writeInt(BINARY_MAGIC);
        output.writeShort(BINARY_VERSION);
        output.writeShort(chunk.cellSize());
        output.writeInt(chunk.chunkX());
        output.writeInt(chunk.chunkZ());
        output.writeLong(chunk.version());
        output.writeInt(chunk.cells().size());
        for (LodTerrainCell cell : chunk.cells()) {
            int localPacked = (cell.localCellX() & 0x3) | ((cell.localCellZ() & 0x3) << 2);
            output.writeByte(localPacked);
            output.writeShort(clampShort(cell.cellY()));
            output.writeByte(cell.type().ordinal());
            output.writeByte(quantizeRatio(cell.solidRatio()));
            output.writeByte(quantizeRatio(cell.opaqueRatio()));
            output.writeByte(quantizeRatio(cell.surfaceCoverage()));
            output.writeShort(clampShort(cell.surfaceYMin()));
            output.writeShort(clampShort(cell.surfaceYMax()));
            output.writeByte(quantizeRatio(cell.skyVisibleRatio()));
            output.writeByte(cell.subcellMask());
            output.writeByte(SensorMaterialCode.encode(cell.materialId()));
        }
        output.flush();
    }

    private static LodTerrainChunk parseBinary(String worldId, int expectedChunkX, int expectedChunkZ, InputStream inputStream) throws IOException {
        DataInputStream input = new DataInputStream(inputStream);
        if (input.readInt() != BINARY_MAGIC) {
            throw new IllegalArgumentException("Invalid terrain LOD binary header");
        }
        int parseVersion = input.readUnsignedShort();
        if (parseVersion < 2 || parseVersion > BINARY_VERSION) {
            throw new IllegalArgumentException("Unsupported terrain LOD binary version");
        }
        int cellSize = input.readUnsignedShort();
        int chunkX = input.readInt();
        int chunkZ = input.readInt();
        long chunkVersion = input.readLong();
        int cellCount = input.readInt();
        if (chunkX != expectedChunkX || chunkZ != expectedChunkZ || cellCount < 0) {
            throw new IllegalArgumentException("Invalid terrain LOD binary chunk");
        }
        List<LodTerrainCell> cells = new ArrayList<>(cellCount);
        for (int i = 0; i < cellCount; i++) {
            int localPacked = input.readUnsignedByte();
            int cellY = input.readShort();
            int typeOrdinal = input.readUnsignedByte();
            float solidRatio = dequantizeRatio(input.readUnsignedByte());
            float opaqueRatio = dequantizeRatio(input.readUnsignedByte());
            float surfaceCoverage = dequantizeRatio(input.readUnsignedByte());
            int surfaceYMin = input.readShort();
            int surfaceYMax = input.readShort();
            float skyVisibleRatio = dequantizeRatio(input.readUnsignedByte());
            int subcellMask = parseVersion >= 3 ? input.readUnsignedByte() : 0xff;
            String materialId = parseVersion >= 4
                    ? SensorMaterialCode.decode(input.readUnsignedByte())
                    : defaultMaterial(typeOrdinal);
            LodTerrainCell.Type[] types = LodTerrainCell.Type.values();
            LodTerrainCell.Type type = typeOrdinal >= 0 && typeOrdinal < types.length
                    ? types[typeOrdinal]
                    : LodTerrainCell.Type.SOLID;
            // SLOB v4 stored fluid cells as SURFACE with the water material id.
            // Load them back as explicit FLUID cells so existing caches turn blue
            // without re-baking, while v5 writes FLUID directly.
            if (parseVersion < 5
                    && type == LodTerrainCell.Type.SURFACE
                    && SensorMaterialProfile.WATER_ID.equals(materialId)) {
                type = LodTerrainCell.Type.FLUID;
            }
            cells.add(new LodTerrainCell(
                    chunkX,
                    chunkZ,
                    localPacked & 0x3,
                    cellY,
                    (localPacked >> 2) & 0x3,
                    type,
                    solidRatio,
                    opaqueRatio,
                    surfaceCoverage,
                    surfaceYMin,
                    surfaceYMax,
                    skyVisibleRatio,
                    subcellMask,
                    materialId
            ));
        }
        return new LodTerrainChunk(worldId, chunkX, chunkZ, cellSize, chunkVersion, cells);
    }

    private LodTerrainChunk parseText(String expectedWorldId, int expectedChunkX, int expectedChunkZ, List<String> lines) {
        if (lines.isEmpty() || !TEXT_HEADER.equals(lines.get(0))) {
            throw new IllegalArgumentException("Invalid terrain LOD header");
        }
        String worldId = expectedWorldId;
        int chunkX = expectedChunkX;
        int chunkZ = expectedChunkZ;
        int cellSize = LodTerrainChunk.DEFAULT_CELL_SIZE;
        long version = 0L;
        List<LodTerrainCell> cells = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split(" ");
            switch (parts[0]) {
                case "world" -> worldId = parts.length > 1 ? parts[1] : worldId;
                case "chunk" -> {
                    if (parts.length >= 3) {
                        chunkX = Integer.parseInt(parts[1]);
                        chunkZ = Integer.parseInt(parts[2]);
                    }
                }
                case "cellSize" -> cellSize = parts.length > 1 ? Integer.parseInt(parts[1]) : cellSize;
                case "version" -> version = parts.length > 1 ? Long.parseLong(parts[1]) : version;
                case "cell" -> cells.add(parseTextCell(chunkX, chunkZ, parts));
                default -> {
                }
            }
        }
        return new LodTerrainChunk(worldId, chunkX, chunkZ, cellSize, version, cells);
    }

    private LodTerrainCell parseTextCell(int chunkX, int chunkZ, String[] parts) {
        if (parts.length < 10) {
            throw new IllegalArgumentException("Invalid terrain cell");
        }
        return new LodTerrainCell(
                chunkX,
                chunkZ,
                Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]),
                Integer.parseInt(parts[3]),
                LodTerrainCell.Type.valueOf(parts[4]),
                Float.parseFloat(parts[5]),
                Float.parseFloat(parts[6]),
                Float.parseFloat(parts[7]),
                Integer.parseInt(parts[8]),
                Integer.parseInt(parts[9]),
                parts.length > 10 ? Float.parseFloat(parts[10]) : 0.0f,
                parts.length > 11 ? Integer.parseInt(parts[11]) : 0xff,
                parts.length > 12 ? parts[12] : SensorMaterialProfile.ROCK_ID
        );
    }

    private static String defaultMaterial(int typeOrdinal) {
        if (typeOrdinal == LodTerrainCell.Type.CANOPY.ordinal()) {
            return SensorMaterialProfile.VEGETATION_ID;
        }
        if (typeOrdinal == LodTerrainCell.Type.FLUID.ordinal()) {
            return SensorMaterialProfile.WATER_ID;
        }
        return SensorMaterialProfile.ROCK_ID;
    }

    private boolean regionEntryExists(String worldId, int chunkX, int chunkZ) {
        Path file = regionPath(worldId, regionCoord(chunkX), regionCoord(chunkZ));
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            return readRegionEntries(file).containsKey(regionEntryIndex(chunkX, chunkZ));
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    private Optional<LodTerrainChunk> loadRegionChunk(String worldId, int chunkX, int chunkZ) {
        Path file = regionPath(worldId, regionCoord(chunkX), regionCoord(chunkZ));
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            Map<Integer, RegionEntry> entries = readRegionEntriesHeader(file);
            RegionEntry entry = entries.get(regionEntryIndex(chunkX, chunkZ));
            if (entry == null) {
                return Optional.empty();
            }
            try (InputStream inputStream = new java.io.BufferedInputStream(Files.newInputStream(file))) {
                long skipped = 0;
                while (skipped < entry.offset()) {
                    long s = inputStream.skip(entry.offset() - skipped);
                    if (s <= 0) break;
                    skipped += s;
                }
                byte[] chunkBytes = inputStream.readNBytes(entry.length());
                if (chunkBytes.length < entry.length()) {
                    return Optional.empty();
                }
                return Optional.of(parseBinary(
                        worldId,
                        chunkX,
                        chunkZ,
                        new ByteArrayInputStream(chunkBytes)
                ));
            }
        } catch (IOException | RuntimeException ignored) {
            return Optional.empty();
        }
    }

    /**
     * Chunk coordinates present in one region file's index (packed
     * {@code (chunkX << 32) | chunkZ}), without reading any chunk bodies. Empty when the
     * region file does not exist.
     */
    public java.util.Set<Long> regionChunkCoords(String worldId, int regionX, int regionZ) {
        Path file = regionPath(worldId, regionX, regionZ);
        if (!Files.isRegularFile(file)) {
            return java.util.Set.of();
        }
        try {
            java.util.Set<Long> coords = new java.util.HashSet<>();
            for (RegionEntry entry : readRegionEntriesHeader(file).values()) {
                coords.add(((long) entry.chunkX() << 32) | (entry.chunkZ() & 0xFFFFFFFFL));
            }
            return coords;
        } catch (IOException | RuntimeException ignored) {
            return java.util.Set.of();
        }
    }

    /**
     * Loads every chunk stored in one region file (single full read + parse of all present
     * entries). Standalone legacy per-chunk files are not included; use {@link #load} or
     * {@link #loadChunksSparse} for those. Empty when the region file does not exist.
     */
    public List<LodTerrainChunk> loadRegionChunks(String worldId, int regionX, int regionZ) {
        Path file = regionPath(worldId, regionX, regionZ);
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        return loadRegionFile(worldId, file);
    }

    /**
     * Loads the requested chunks with bounded IO: each touched region file is opened once,
     * its index read, and only the requested entry bodies are read (unlike {@link #loadMany},
     * which reads whole region files). Chunks not present in a region file fall back to
     * {@link #load}, so standalone legacy files and pending saves are still honored.
     */
    public List<LodTerrainChunk> loadChunksSparse(
            String worldId,
            Collection<LodTerrainSnapshot.ChunkInfo> requested
    ) {
        if (requested.isEmpty()) {
            return List.of();
        }
        Map<Path, List<LodTerrainSnapshot.ChunkInfo>> byRegion = new LinkedHashMap<>();
        for (LodTerrainSnapshot.ChunkInfo info : requested) {
            byRegion.computeIfAbsent(
                    regionPath(worldId, regionCoord(info.chunkX()), regionCoord(info.chunkZ())),
                    ignored -> new ArrayList<>()).add(info);
        }
        Map<String, LodTerrainChunk> loaded = new LinkedHashMap<>();
        for (Map.Entry<Path, List<LodTerrainSnapshot.ChunkInfo>> group : byRegion.entrySet()) {
            Path file = group.getKey();
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try {
                Map<Integer, RegionEntry> entries = readRegionEntriesHeader(file);
                List<RegionEntry> hits = new ArrayList<>();
                for (LodTerrainSnapshot.ChunkInfo info : group.getValue()) {
                    RegionEntry entry = entries.get(regionEntryIndex(info.chunkX(), info.chunkZ()));
                    if (entry != null) {
                        hits.add(entry);
                    }
                }
                hits.sort(Comparator.comparingLong(RegionEntry::offset));
                try (var channel = java.nio.channels.FileChannel.open(file);
                        InputStream inputStream = java.nio.channels.Channels.newInputStream(channel)) {
                    for (RegionEntry entry : hits) {
                        channel.position(entry.offset());
                        byte[] chunkBytes = inputStream.readNBytes(entry.length());
                        if (chunkBytes.length < entry.length()) {
                            continue;
                        }
                        try {
                            loaded.put(saveKey(worldId, entry.chunkX(), entry.chunkZ()), parseBinary(
                                    worldId,
                                    entry.chunkX(),
                                    entry.chunkZ(),
                                    new ByteArrayInputStream(chunkBytes)));
                        } catch (IOException | RuntimeException ignored) {
                        }
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // fall through to the per-chunk fallback below
            }
        }
        for (LodTerrainSnapshot.ChunkInfo info : requested) {
            String key = saveKey(worldId, info.chunkX(), info.chunkZ());
            if (loaded.containsKey(key)) {
                continue;
            }
            load(worldId, info.chunkX(), info.chunkZ()).ifPresent(chunk ->
                    loaded.putIfAbsent(key, chunk));
        }
        return new ArrayList<>(loaded.values());
    }

    private List<LodTerrainChunk> loadRegionFile(String worldId, Path file) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            Map<Integer, RegionEntry> entries = readRegionEntries(bytes);
            List<LodTerrainChunk> chunks = new ArrayList<>(entries.size());
            for (RegionEntry entry : entries.values()) {
                if (!entry.validFor(bytes.length)) {
                    continue;
                }
                try {
                    chunks.add(parseBinary(
                            worldId,
                            entry.chunkX(),
                            entry.chunkZ(),
                            new ByteArrayInputStream(bytes, (int) entry.offset(), entry.length())
                    ));
                } catch (IOException | RuntimeException ignored) {
                }
            }
            return chunks;
        } catch (IOException | RuntimeException ignored) {
            return List.of();
        }
    }

    private void saveRegionChunk(LodTerrainChunk chunk) throws IOException {
        int regionX = regionCoord(chunk.chunkX());
        int regionZ = regionCoord(chunk.chunkZ());
        Path file = regionPath(chunk.worldId(), regionX, regionZ);
        Map<Integer, LodTerrainChunk> chunks = new LinkedHashMap<>();
        if (Files.isRegularFile(file)) {
            for (LodTerrainChunk existing : loadRegionFile(chunk.worldId(), file)) {
                chunks.put(regionEntryIndex(existing.chunkX(), existing.chunkZ()), existing);
            }
        }
        chunks.put(regionEntryIndex(chunk.chunkX(), chunk.chunkZ()), chunk);
        writeRegionFile(file, regionX, regionZ, chunks);
    }

    private void writeRegionFile(
            Path file,
            int regionX,
            int regionZ,
            Map<Integer, LodTerrainChunk> chunks
    ) throws IOException {
        Files.createDirectories(file.getParent());
        Map<Integer, byte[]> blobs = new LinkedHashMap<>();
        for (Map.Entry<Integer, LodTerrainChunk> entry : chunks.entrySet()) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            writeBinary(entry.getValue(), bytes);
            blobs.put(entry.getKey(), bytes.toByteArray());
        }

        Path temp = file.resolveSibling(file.getFileName().toString() + ".tmp");
        try (OutputStream outputStream = Files.newOutputStream(temp)) {
            DataOutputStream output = new DataOutputStream(outputStream);
            output.writeInt(REGION_MAGIC);
            output.writeShort(REGION_VERSION);
            output.writeShort(REGION_SIZE);
            output.writeInt(regionX);
            output.writeInt(regionZ);
            output.writeInt(REGION_ENTRY_COUNT);
            long offset = REGION_HEADER_SIZE + (long) REGION_ENTRY_COUNT * REGION_ENTRY_SIZE;
            for (int index = 0; index < REGION_ENTRY_COUNT; index++) {
                LodTerrainChunk chunk = chunks.get(index);
                byte[] blob = blobs.get(index);
                if (chunk == null || blob == null) {
                    output.writeLong(0L);
                    output.writeInt(0);
                    output.writeLong(0L);
                    output.writeInt(0);
                    output.writeInt(0);
                    continue;
                }
                output.writeLong(offset);
                output.writeInt(blob.length);
                output.writeLong(chunk.version());
                output.writeInt(chunk.chunkX());
                output.writeInt(chunk.chunkZ());
                offset += blob.length;
            }
            for (int index = 0; index < REGION_ENTRY_COUNT; index++) {
                byte[] blob = blobs.get(index);
                if (blob != null) {
                    output.write(blob);
                }
            }
            output.flush();
        }
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicMoveError) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private Map<Integer, RegionEntry> readRegionEntries(Path file) throws IOException {
        return readRegionEntries(Files.readAllBytes(file));
    }

    private Map<Integer, RegionEntry> readRegionEntriesHeader(Path file) throws IOException {
        try (InputStream inputStream = new java.io.BufferedInputStream(Files.newInputStream(file))) {
            DataInputStream input = new DataInputStream(inputStream);
            if (input.readInt() != REGION_MAGIC) {
                throw new IOException("Invalid terrain region header");
            }
            int version = input.readUnsignedShort();
            int regionSize = input.readUnsignedShort();
            input.readInt();
            input.readInt();
            int entryCount = input.readInt();
            if (version != REGION_VERSION || regionSize != REGION_SIZE || entryCount != REGION_ENTRY_COUNT) {
                throw new IOException("Unsupported terrain region file");
            }
            Map<Integer, RegionEntry> entries = new LinkedHashMap<>();
            for (int index = 0; index < REGION_ENTRY_COUNT; index++) {
                long offset = input.readLong();
                int length = input.readInt();
                long chunkVersion = input.readLong();
                int chunkX = input.readInt();
                int chunkZ = input.readInt();
                if (offset > 0L && length > 0) {
                    entries.put(index, new RegionEntry(offset, length, chunkVersion, chunkX, chunkZ));
                }
            }
            return entries;
        }
    }

    private Map<Integer, RegionEntry> readRegionEntries(byte[] bytes) throws IOException {
        if (bytes.length < REGION_HEADER_SIZE + REGION_ENTRY_COUNT * REGION_ENTRY_SIZE) {
            throw new IOException("Terrain region file is too short");
        }
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes));
        if (input.readInt() != REGION_MAGIC) {
            throw new IOException("Invalid terrain region header");
        }
        int version = input.readUnsignedShort();
        int regionSize = input.readUnsignedShort();
        input.readInt();
        input.readInt();
        int entryCount = input.readInt();
        if (version != REGION_VERSION || regionSize != REGION_SIZE || entryCount != REGION_ENTRY_COUNT) {
            throw new IOException("Unsupported terrain region file");
        }
        Map<Integer, RegionEntry> entries = new LinkedHashMap<>();
        for (int index = 0; index < REGION_ENTRY_COUNT; index++) {
            long offset = input.readLong();
            int length = input.readInt();
            long chunkVersion = input.readLong();
            int chunkX = input.readInt();
            int chunkZ = input.readInt();
            if (offset > 0L && length > 0) {
                entries.put(index, new RegionEntry(offset, length, chunkVersion, chunkX, chunkZ));
            }
        }
        return entries;
    }

    private Path binaryPath(String worldId, int chunkX, int chunkZ) {
        return root.resolve(sanitize(worldId)).resolve(chunkX + "_" + chunkZ + ".slob");
    }

    private Path textPath(String worldId, int chunkX, int chunkZ) {
        return root.resolve(sanitize(worldId)).resolve(chunkX + "_" + chunkZ + ".slod");
    }

    private Path regionPath(String worldId, int regionX, int regionZ) {
        return root.resolve(sanitize(worldId)).resolve("r." + regionX + "." + regionZ + ".slor");
    }

    private static Optional<ChunkPos> parseChunkFileName(String fileName) {
        if (!fileName.endsWith(".slob") && !fileName.endsWith(".slod")) {
            return Optional.empty();
        }
        String stem = fileName.substring(0, fileName.length() - 5);
        int split = stem.indexOf('_');
        if (split <= 0 || split >= stem.length() - 1) {
            return Optional.empty();
        }
        try {
            return Optional.of(new ChunkPos(
                    Integer.parseInt(stem.substring(0, split)),
                    Integer.parseInt(stem.substring(split + 1))
            ));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private static void tryDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static String sanitize(String value) {
        return value.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private static String saveKey(String worldId, int chunkX, int chunkZ) {
        return worldId + ":" + chunkX + ":" + chunkZ;
    }

    private static int regionCoord(int chunkCoord) {
        return Math.floorDiv(chunkCoord, REGION_SIZE);
    }

    private static int regionEntryIndex(int chunkX, int chunkZ) {
        int localX = Math.floorMod(chunkX, REGION_SIZE);
        int localZ = Math.floorMod(chunkZ, REGION_SIZE);
        return localZ * REGION_SIZE + localX;
    }

    private static int clampShort(int value) {
        return Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }

    private static int quantizeRatio(float value) {
        return Math.max(0, Math.min(255, Math.round(value * 255.0f)));
    }

    private static float dequantizeRatio(int value) {
        return value / 255.0f;
    }

    private record ChunkPos(int chunkX, int chunkZ) {
    }

    private record RegionEntry(
            long offset,
            int length,
            long chunkVersion,
            int chunkX,
            int chunkZ
    ) {
        boolean validFor(int fileLength) {
            return offset >= 0L
                    && length > 0
                    && offset <= Integer.MAX_VALUE
                    && offset + length <= fileLength;
        }
    }
}
