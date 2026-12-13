package com.verr1.simlib.core.world;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public final class AnvilTerrainLodBaker {
    private static final int REGION_SIZE = 32;
    private static final int SECTOR_BYTES = 4096;
    private static final int LOCATION_TABLE_BYTES = REGION_SIZE * REGION_SIZE * 4;
    private static final int SECTION_SIZE = LodTerrainSnapshot.SECTION_SIZE;

    private AnvilTerrainLodBaker() {
    }

    public static Optional<LodTerrainChunk> bakeChunk(String worldId, Path regionDirectory, int chunkX, int chunkZ) {
        return snapshot(worldId,regionDirectory,chunkX,chunkZ,false).map(LodTerrainSnapshotParser::parseChunk);
    }

    public static Optional<LodTerrainSnapshot.Chunk> snapshot(String worldId, Path regionDirectory,
            int chunkX, int chunkZ, boolean requireFull) {
        return snapshot(worldId,regionDirectory,chunkX,chunkZ,requireFull,Map.of());
    }

    static Optional<LodTerrainSnapshot.Chunk> snapshot(String worldId, Path regionDirectory,
            int chunkX, int chunkZ, boolean requireFull, Map<String,MaterialRule> registry) {
        Path regionFile = regionFile(regionDirectory, chunkX, chunkZ);
        if (!Files.isRegularFile(regionFile)) {
            return Optional.empty();
        }
        try (RandomAccessFile file = new RandomAccessFile(regionFile.toFile(), "r")) {
            Location location = readLocation(file, chunkX, chunkZ);
            if (!location.present() || !location.validFor(file.length())) {
                return Optional.empty();
            }
            byte[] payload = readChunkPayload(file, location);
            Object root = new NbtReader(payload).readRoot();
            if (!(root instanceof Map<?, ?> rootTag)) {
                return Optional.empty();
            }
            if (requireFull && !java.util.Set.of("full","minecraft:full").contains(
                    String.valueOf(rootTag.get("Status")))) return Optional.empty();
            return parseChunk(worldId, chunkX, chunkZ, rootTag,registry);
        } catch (IOException | RuntimeException ignored) {
            return Optional.empty();
        }
    }

    public static List<ChunkPos> listRegionChunks(Path regionDirectory) {
        if (!Files.isDirectory(regionDirectory)) {
            return List.of();
        }
        List<Path> regionFiles;
        try (Stream<Path> files = Files.list(regionDirectory)) {
            regionFiles = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".mca"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException ignored) {
            return List.of();
        }
        List<List<ChunkPos>> perRegion = LodParallelism.mapOrdered(
                regionFiles,
                2,
                (index, path) -> regionChunks(path)
        );
        List<ChunkPos> chunks = new ArrayList<>();
        for (List<ChunkPos> regionChunks : perRegion) {
            chunks.addAll(regionChunks);
        }
        chunks.sort(Comparator
                .comparingInt(ChunkPos::regionX)
                .thenComparingInt(ChunkPos::regionZ)
                .thenComparingInt(ChunkPos::chunkZ)
                .thenComparingInt(ChunkPos::chunkX));
        return chunks;
    }

    private static List<ChunkPos> regionChunks(Path regionFile) {
        Optional<RegionPos> region = parseRegionFileName(regionFile.getFileName().toString());
        if (region.isEmpty()) {
            return List.of();
        }
        List<ChunkPos> chunks = new ArrayList<>();
        try (RandomAccessFile file = new RandomAccessFile(regionFile.toFile(), "r")) {
            if (file.length() < LOCATION_TABLE_BYTES) {
                return List.of();
            }
            for (int localZ = 0; localZ < REGION_SIZE; localZ++) {
                for (int localX = 0; localX < REGION_SIZE; localX++) {
                    file.seek((localX + localZ * REGION_SIZE) * 4L);
                    int location = file.readInt();
                    Location chunkLocation = new Location((location >>> 8) & 0x00ffffff, location & 0xff);
                    if (chunkLocation.present() && chunkLocation.validFor(file.length())) {
                        chunks.add(new ChunkPos(
                                region.get().regionX() * REGION_SIZE + localX,
                                region.get().regionZ() * REGION_SIZE + localZ,
                                region.get().regionX(),
                                region.get().regionZ()
                        ));
                    }
                }
            }
        } catch (IOException ignored) {
            return List.of();
        }
        return chunks;
    }

    private static Optional<RegionPos> parseRegionFileName(String fileName) {
        if (!fileName.startsWith("r.") || !fileName.endsWith(".mca")) {
            return Optional.empty();
        }
        String stem = fileName.substring(2, fileName.length() - 4);
        int split = stem.indexOf('.');
        if (split < 0 || split == stem.length() - 1) {
            return Optional.empty();
        }
        try {
            return Optional.of(new RegionPos(
                    Integer.parseInt(stem.substring(0, split)),
                    Integer.parseInt(stem.substring(split + 1))
            ));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private static Optional<LodTerrainSnapshot.Chunk> parseChunk(
            String worldId,
            int expectedChunkX,
            int expectedChunkZ,
            Map<?, ?> rootTag, Map<String,MaterialRule> registry
    ) {
        Map<?, ?> chunkTag = rootTag;
        Object oldLevel = rootTag.get("Level");
        if (oldLevel instanceof Map<?, ?> oldLevelTag) {
            chunkTag = oldLevelTag;
        }
        int chunkX = intValue(chunkTag.get("xPos"), expectedChunkX);
        int chunkZ = intValue(chunkTag.get("zPos"), expectedChunkZ);
        if (chunkX != expectedChunkX || chunkZ != expectedChunkZ) {
            return Optional.empty();
        }
        Object sectionsValue = chunkTag.containsKey("sections") ? chunkTag.get("sections") : chunkTag.get("Sections");
        if (!(sectionsValue instanceof List<?> rawSections)) {
            return Optional.empty();
        }
        List<LodTerrainSnapshot.Section> sections = new ArrayList<>();
        int minSectionY = Integer.MAX_VALUE;
        int maxSectionY = Integer.MIN_VALUE;
        for (Object rawSection : rawSections) {
            if (!(rawSection instanceof Map<?, ?> sectionTag)) {
                continue;
            }
            int sectionY = intValue(sectionTag.get("Y"), Integer.MIN_VALUE);
            if (sectionY == Integer.MIN_VALUE) {
                continue;
            }
            minSectionY = Math.min(minSectionY, sectionY);
            maxSectionY = Math.max(maxSectionY, sectionY);
            parseSection(sectionY, sectionTag,registry).ifPresent(sections::add);
        }
        if (minSectionY == Integer.MAX_VALUE) {
            return Optional.empty();
        }
        LodTerrainSnapshot.Chunk snapshot = new LodTerrainSnapshot.Chunk(
                worldId,
                chunkX,
                chunkZ,
                minSectionY * SECTION_SIZE,
                (maxSectionY + 1) * SECTION_SIZE,
                sections
        );
        return Optional.of(snapshot);
    }

    private static Optional<LodTerrainSnapshot.Section> parseSection(int sectionY, Map<?, ?> sectionTag, Map<String,MaterialRule> registry) {
        Object blockStatesValue = sectionTag.containsKey("block_states")
                ? sectionTag.get("block_states")
                : sectionTag.get("BlockStates");
        if (blockStatesValue==null) return Optional.empty(); // light-only section
        if (!(blockStatesValue instanceof Map<?, ?> blockStates))
            throw new IllegalArgumentException("unsupported block states");
        Object paletteValue = blockStates.containsKey("palette") ? blockStates.get("palette") : blockStates.get("Palette");
        if (!(paletteValue instanceof List<?> rawPalette) || rawPalette.isEmpty()) {
            throw new IllegalArgumentException("missing palette");
        }
        List<LodTerrainSnapshot.BlockMaterial> palette = new ArrayList<>(rawPalette.size());
        for (Object rawEntry : rawPalette) {
            palette.add(materialFromPaletteEntry(rawEntry,registry));
        }
        long[] data = longArray(blockStates.containsKey("data") ? blockStates.get("data") : blockStates.get("Data"));
        byte[] materials = new byte[LodTerrainSnapshot.SECTION_VOLUME];
        if (palette.size() == 1) {
            byte material = LodTerrainSnapshot.materialCode(palette.get(0));
            for (int i = 0; i < materials.length; i++) {
                materials[i] = material;
            }
            if (palette.get(0) == LodTerrainSnapshot.BlockMaterial.AIR) {
                return Optional.empty();
            }
            return Optional.of(new LodTerrainSnapshot.Section(sectionY, materials));
        }
        int bits = Math.max(4, ceilLog2(palette.size()));
        int valuesPerLong = Math.max(1, Long.SIZE / bits);
        if ((long)data.length*valuesPerLong < LodTerrainSnapshot.SECTION_VOLUME)
            throw new IllegalArgumentException("incomplete palette data");
        long mask = (1L << bits) - 1L;
        boolean onlyAir = true;
        for (int index = 0; index < LodTerrainSnapshot.SECTION_VOLUME; index++) {
            int longIndex = index / valuesPerLong;
            int bitOffset = (index % valuesPerLong) * bits;
            int paletteIndex = longIndex < data.length ? (int) ((data[longIndex] >>> bitOffset) & mask) : 0;
            if (paletteIndex < 0 || paletteIndex >= palette.size()) throw new IllegalArgumentException("palette index");
            LodTerrainSnapshot.BlockMaterial material = palette.get(paletteIndex);
            materials[index] = LodTerrainSnapshot.materialCode(material);
            if (material != LodTerrainSnapshot.BlockMaterial.AIR) {
                onlyAir = false;
            }
        }
        return onlyAir ? Optional.empty() : Optional.of(new LodTerrainSnapshot.Section(sectionY, materials));
    }

    /** Registry snapshot, detached from the game. Uniform blocks need only one value. */
    public record MaterialRule(LodTerrainSnapshot.BlockMaterial fallback,
            Map<Map<String,String>,LodTerrainSnapshot.BlockMaterial> variants) {
        public MaterialRule { variants=Map.copyOf(variants); }
    }

    private static LodTerrainSnapshot.BlockMaterial materialFromPaletteEntry(Object rawEntry,
            Map<String,MaterialRule> registry) {
        if (!(rawEntry instanceof Map<?, ?> entry) || !(entry.get("Name") instanceof String name))
            throw new IllegalArgumentException("bad palette entry");
        MaterialRule rule=registry.get(name);
        Object properties=entry.get("Properties");
        if (rule!=null) return properties==null ? rule.fallback() :
                rule.variants().getOrDefault(properties,rule.fallback());
        if (properties instanceof Map<?,?> map && "true".equals(map.get("waterlogged")))
            return LodTerrainSnapshot.BlockMaterial.FLUID;
        return classifyBlockName(name);
    }

    private static LodTerrainSnapshot.BlockMaterial classifyBlockName(String name) {
        String id = name.toLowerCase(java.util.Locale.ROOT);
        if (id.endsWith(":air") || id.endsWith(":cave_air") || id.endsWith(":void_air")) {
            return LodTerrainSnapshot.BlockMaterial.AIR;
        }
        if (id.endsWith(":water") || id.endsWith(":lava") || id.contains("fluid")) {
            return LodTerrainSnapshot.BlockMaterial.FLUID;
        }
        if (id.contains("leaves")) {
            return LodTerrainSnapshot.BlockMaterial.LEAVES;
        }
        if (isUsuallyNonSolid(id)) {
            return LodTerrainSnapshot.BlockMaterial.OTHER;
        }
        return LodTerrainSnapshot.BlockMaterial.SOLID;
    }

    private static boolean isUsuallyNonSolid(String id) {
        return id.endsWith(":grass") || id.endsWith("_grass")
                || id.contains("fern")
                || id.contains("flower")
                || id.contains("sapling")
                || id.endsWith("_mushroom")
                || id.contains("torch")
                || id.contains("rail")
                || id.contains("button")
                || id.contains("lever")
                || id.contains("pressure_plate")
                || id.contains("carpet")
                || id.endsWith(":snow")
                || id.contains("vine")
                || id.contains("roots")
                || id.contains("kelp")
                || id.contains("seagrass")
                || id.contains("coral")
                || id.contains("candle")
                || id.contains("skull")
                || id.contains("head")
                || id.contains("sign")
                || id.contains("banner")
                || id.contains("tripwire")
                || id.contains("redstone_wire")
                || id.contains("repeater")
                || id.contains("comparator");
    }

    private static Path regionFile(Path regionDirectory, int chunkX, int chunkZ) {
        int regionX = Math.floorDiv(chunkX, REGION_SIZE);
        int regionZ = Math.floorDiv(chunkZ, REGION_SIZE);
        return regionDirectory.resolve("r." + regionX + "." + regionZ + ".mca");
    }

    private static Location readLocation(RandomAccessFile file, int chunkX, int chunkZ) throws IOException {
        int index = Math.floorMod(chunkX, REGION_SIZE) + Math.floorMod(chunkZ, REGION_SIZE) * REGION_SIZE;
        long offset = index * 4L;
        if (file.length() < LOCATION_TABLE_BYTES || offset + 4L > file.length()) {
            return Location.EMPTY;
        }
        file.seek(offset);
        int location = file.readInt();
        int sectorOffset = (location >>> 8) & 0x00ffffff;
        int sectorCount = location & 0xff;
        return new Location(sectorOffset, sectorCount);
    }

    private static byte[] readChunkPayload(RandomAccessFile file, Location location) throws IOException {
        file.seek(location.byteOffset());
        int length = file.readInt();
        if (length <= 1 || length > location.byteLength() - 4) {
            throw new IOException("Invalid Anvil chunk length");
        }
        int compression = file.readUnsignedByte();
        byte[] compressed = new byte[length - 1];
        file.readFully(compressed);
        try (java.io.InputStream in = switch (compression) {
            case 1 -> new GZIPInputStream(new ByteArrayInputStream(compressed));
            case 2 -> new InflaterInputStream(new ByteArrayInputStream(compressed));
            case 3 -> new ByteArrayInputStream(compressed);
            default -> throw new IOException("Unsupported Anvil chunk compression " + compression);
        }) {
            byte[] payload=in.readNBytes(16*1024*1024+1);
            if (payload.length>16*1024*1024) throw new IOException("Oversized MCA payload");
            return payload;
        }
    }

    private static int intValue(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static long[] longArray(Object value) {
        if (value instanceof long[] array) {
            return array;
        }
        if (value instanceof List<?> list) {
            long[] array = new long[list.size()];
            for (int i = 0; i < list.size(); i++) {
                array[i] = list.get(i) instanceof Number number ? number.longValue() : 0L;
            }
            return array;
        }
        return new long[0];
    }

    private static int ceilLog2(int value) {
        int bits = 0;
        int limit = Math.max(1, value - 1);
        while (limit > 0) {
            bits++;
            limit >>= 1;
        }
        return bits;
    }

    private record Location(int sectorOffset, int sectorCount) {
        private static final Location EMPTY = new Location(0, 0);

        boolean present() {
            return sectorOffset > 0 && sectorCount > 0;
        }

        long byteOffset() {
            return sectorOffset * (long) SECTOR_BYTES;
        }

        long byteLength() {
            return sectorCount * (long) SECTOR_BYTES;
        }

        boolean validFor(long fileLength) {
            return present() && byteOffset() + byteLength() <= fileLength;
        }
    }

    public record ChunkPos(int chunkX, int chunkZ, int regionX, int regionZ) {
    }

    private record RegionPos(int regionX, int regionZ) {
    }

    private static final class NbtReader {
        private static final int TAG_END = 0;
        private static final int TAG_BYTE = 1;
        private static final int TAG_SHORT = 2;
        private static final int TAG_INT = 3;
        private static final int TAG_LONG = 4;
        private static final int TAG_FLOAT = 5;
        private static final int TAG_DOUBLE = 6;
        private static final int TAG_BYTE_ARRAY = 7;
        private static final int TAG_STRING = 8;
        private static final int TAG_LIST = 9;
        private static final int TAG_COMPOUND = 10;
        private static final int TAG_INT_ARRAY = 11;
        private static final int TAG_LONG_ARRAY = 12;

        private final DataInputStream input;

        NbtReader(byte[] bytes) {
            this.input = new DataInputStream(new ByteArrayInputStream(bytes));
        }

        Object readRoot() throws IOException {
            int type = input.readUnsignedByte();
            if (type == TAG_END) {
                return Map.of();
            }
            readString();
            return readPayload(type);
        }

        private int depth;

        private Object readPayload(int type) throws IOException {
            if (++depth>128) throw new IOException("Excessive tag depth");
            Object value = switch (type) {
                case TAG_BYTE -> input.readByte();
                case TAG_SHORT -> input.readShort();
                case TAG_INT -> input.readInt();
                case TAG_LONG -> input.readLong();
                case TAG_FLOAT -> input.readFloat();
                case TAG_DOUBLE -> input.readDouble();
                case TAG_BYTE_ARRAY -> readByteArray();
                case TAG_STRING -> readString();
                case TAG_LIST -> readList();
                case TAG_COMPOUND -> readCompound();
                case TAG_INT_ARRAY -> readIntArray();
                case TAG_LONG_ARRAY -> readLongArray();
                default -> throw new IOException("Unknown NBT tag type " + type);
            };
            depth--;
            return value;
        }

        private int length(int elementSize) throws IOException {
            int n = input.readInt();
            if (n<0 || n>input.available()/elementSize) throw new IOException("Invalid NBT length");
            return n;
        }

        private byte[] readByteArray() throws IOException {
            int length = length(1);
            byte[] values = new byte[length];
            input.readFully(values);
            return values;
        }

        private List<Object> readList() throws IOException {
            int elementType = input.readUnsignedByte();
            int length = input.readInt();
            if (length < 0 || length>input.available() || length>1000000) {
                throw new IOException("Invalid NBT list length");
            }
            List<Object> values = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                values.add(readPayload(elementType));
            }
            return values;
        }

        private Map<String, Object> readCompound() throws IOException {
            Map<String, Object> values = new LinkedHashMap<>();
            while (true) {
                int type;
                try {
                    type = input.readUnsignedByte();
                } catch (EOFException error) {
                    throw new IOException("Unexpected end of NBT compound", error);
                }
                if (type == TAG_END) {
                    return values;
                }
                String name = readString();
                values.put(name, readPayload(type));
            }
        }

        private int[] readIntArray() throws IOException {
            int length = length(4);
            int[] values = new int[length];
            for (int i = 0; i < values.length; i++) {
                values[i] = input.readInt();
            }
            return values;
        }

        private long[] readLongArray() throws IOException {
            int length = length(8);
            long[] values = new long[length];
            for (int i = 0; i < values.length; i++) {
                values[i] = input.readLong();
            }
            return values;
        }

        private String readString() throws IOException {
            int length = input.readUnsignedShort();
            byte[] bytes = new byte[length];
            input.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
