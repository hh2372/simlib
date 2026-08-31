package com.verr1.simlib.core.lod;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public final class SectionDiagnostic {
    private static final int REGION_SIZE = 32;
    private static final int SECTOR_BYTES = 4096;

    public static void main(String[] args) throws Exception {
        String regionDir = args.length > 0 ? args[0] : "e:/mod/modsself/run/saves/新的世界/region";
        int chunkX = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int chunkZ = args.length > 2 ? Integer.parseInt(args[2]) : 0;

        Path regionPath = Path.of(regionDir);
        int regionX = Math.floorDiv(chunkX, REGION_SIZE);
        int regionZ = Math.floorDiv(chunkZ, REGION_SIZE);
        Path file = regionPath.resolve("r." + regionX + "." + regionZ + ".mca");

        System.out.println("=== Raw Section Diagnostic ===");
        System.out.println("Region: " + file.toAbsolutePath());
        System.out.println("Chunk: (" + chunkX + ", " + chunkZ + ")");
        System.out.println();

        if (!Files.isRegularFile(file)) {
            System.out.println("ERROR: File not found: " + file);
            return;
        }

        byte[] bytes = Files.readAllBytes(file);
        System.out.println("File size: " + bytes.length + " bytes");
        System.out.println();

        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            int index = Math.floorMod(chunkX, REGION_SIZE) + Math.floorMod(chunkZ, REGION_SIZE) * REGION_SIZE;
            raf.seek(index * 4L);
            int location = raf.readInt();
            int sectorOffset = (location >>> 8) & 0x00ffffff;
            int sectorCount = location & 0xff;

            if (sectorOffset == 0 || sectorCount == 0) {
                System.out.println("ERROR: Chunk not present in region file");
                return;
            }

            long byteOffset = sectorOffset * (long) SECTOR_BYTES;
            long byteLength = sectorCount * (long) SECTOR_BYTES;
            System.out.println("Chunk location: offset=" + byteOffset + ", length=" + byteLength);

            raf.seek(byteOffset);
            int length = raf.readInt();
            int compression = raf.readUnsignedByte();
            byte[] compressed = new byte[length - 1];
            raf.readFully(compressed);

            byte[] decompressed = switch (compression) {
                case 1 -> new GZIPInputStream(new ByteArrayInputStream(compressed)).readAllBytes();
                case 2 -> new InflaterInputStream(new ByteArrayInputStream(compressed)).readAllBytes();
                case 3 -> compressed;
                default -> throw new IOException("Unsupported compression " + compression);
            };

            System.out.println("Decompressed size: " + decompressed.length + " bytes");
            System.out.println();

            Object root = new NbtReader(decompressed).readRoot();
            if (!(root instanceof Map<?, ?> rootTag)) {
                System.out.println("ERROR: Not an NBT compound");
                return;
            }

            Map<?, ?> chunkTag = rootTag;
            Object oldLevel = rootTag.get("Level");
            if (oldLevel instanceof Map<?, ?> oldLevelTag) {
                chunkTag = oldLevelTag;
            }

            System.out.println("NBT status: " + chunkTag.get("Status"));
            System.out.println();

            Object sectionsValue = chunkTag.containsKey("sections")
                    ? chunkTag.get("sections")
                    : chunkTag.get("Sections");
            if (!(sectionsValue instanceof List<?> rawSections)) {
                System.out.println("ERROR: No sections found in chunk NBT");
                return;
            }

            System.out.println("Raw sections count: " + rawSections.size());
            System.out.println();

            System.out.printf("%-4s %-12s %-8s %-8s %-8s %-8s %-15s%n",
                    "Y", "blocks", "total", "air", "solid", "fluid", "top names");
            System.out.println("-".repeat(90));

            int totalBlockCount = 0;
            int totalAirCount = 0;
            int processed = 0;
            for (Object rawSection : rawSections) {
                if (!(rawSection instanceof Map<?, ?> sectionTag)) continue;

                int sectionY = intValue(sectionTag.get("Y"), Integer.MIN_VALUE);
                if (sectionY == Integer.MIN_VALUE) continue;
                processed++;

                int blockCount = 0;
                int airCount = 0;
                int solidCount = 0;
                int fluidCount = 0;
                int leavesCount = 0;
                int otherCount = 0;
                Map<String, Integer> topNames = new LinkedHashMap<>();

                Object bs = sectionTag.containsKey("block_states")
                        ? sectionTag.get("block_states")
                        : sectionTag.get("BlockStates");
                if (bs instanceof Map<?, ?> blockStates) {
                    Object paletteRaw = blockStates.containsKey("palette")
                            ? blockStates.get("palette")
                            : blockStates.get("Palette");
                    List<String> paletteNames = new ArrayList<>();
                    if (paletteRaw instanceof List<?> paletteList) {
                        for (Object entry : paletteList) {
                            if (entry instanceof Map<?, ?> e) {
                                Object nameObj = e.get("Name");
                                paletteNames.add(nameObj instanceof String s ? s : "?");
                            } else {
                                paletteNames.add("?");
                            }
                        }
                    }

                    long[] data = longArray(blockStates.containsKey("data")
                            ? blockStates.get("data")
                            : blockStates.get("Data"));

                    if (paletteNames.size() == 1 || data.length == 0) {
                        blockCount = 4096;
                        String name = paletteNames.get(0);
                        if (isAir(name)) airCount = 4096;
                        else solidCount = 4096;
                        topNames.put(name, 4096);
                    } else {
                        int bits = Math.max(4, ceilLog2(paletteNames.size()));
                        int valuesPerLong = Math.max(1, 64 / bits);
                        long mask = (1L << bits) - 1L;
                        for (int i = 0; i < 4096; i++) {
                            int li = i / valuesPerLong;
                            int bo = (i % valuesPerLong) * bits;
                            int pi = li < data.length ? (int) ((data[li] >>> bo) & mask) : 0;
                            String name = pi >= 0 && pi < paletteNames.size() ? paletteNames.get(pi) : "?";
                            blockCount++;
                            if (isAir(name)) airCount++;
                            else if (isFluid(name)) fluidCount++;
                            else if (isLeaves(name)) leavesCount++;
                            else solidCount++;
                            topNames.merge(name, 1, Integer::sum);
                        }
                    }
                } else {
                    blockCount = -1;
                }

                String topStr = topNames.entrySet().stream()
                        .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                        .limit(3)
                        .map(e -> shorten(e.getKey()) + "=" + e.getValue())
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("(empty)");

                System.out.printf("%-4d %-12s %-8d %-8d %-8d %-8d %-15s%n",
                        sectionY,
                        blockCount >= 0 ? String.valueOf(blockCount) : "no-data",
                        blockCount, airCount, solidCount, fluidCount,
                        topStr.length() > 40 ? topStr.substring(0, 37) + "..." : topStr);

                totalBlockCount += Math.max(0, blockCount);
                totalAirCount += airCount;
            }

            System.out.println();
            System.out.println("Processed sections: " + processed);
            System.out.println("Total blocks across all sections: " + totalBlockCount);
            System.out.println("Total non-air blocks: " + (totalBlockCount - totalAirCount));
        }
    }

    private static boolean isAir(String name) {
        String id = name.toLowerCase();
        return id.endsWith(":air") || id.endsWith(":cave_air") || id.endsWith(":void_air");
    }

    private static boolean isFluid(String name) {
        String id = name.toLowerCase();
        return id.endsWith(":water") || id.endsWith(":lava") || id.contains("fluid");
    }

    private static boolean isLeaves(String name) {
        return name.toLowerCase().contains("leaves");
    }

    private static String shorten(String name) {
        if (name.startsWith("minecraft:")) {
            return name.substring(10);
        }
        return name;
    }

    private static int intValue(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static long[] longArray(Object value) {
        if (value instanceof long[] array) return array;
        if (value instanceof List<?> list) {
            long[] array = new long[list.size()];
            for (int i = 0; i < list.size(); i++) {
                array[i] = list.get(i) instanceof Number n ? n.longValue() : 0L;
            }
            return array;
        }
        return new long[0];
    }

    private static int ceilLog2(int value) {
        int bits = 0;
        int limit = Math.max(1, value - 1);
        while (limit > 0) { bits++; limit >>= 1; }
        return bits;
    }

    static final class NbtReader {
        private static final int TAG_END = 0, TAG_BYTE = 1, TAG_SHORT = 2, TAG_INT = 3,
                TAG_LONG = 4, TAG_FLOAT = 5, TAG_DOUBLE = 6, TAG_BYTE_ARRAY = 7,
                TAG_STRING = 8, TAG_LIST = 9, TAG_COMPOUND = 10, TAG_INT_ARRAY = 11,
                TAG_LONG_ARRAY = 12;
        private final DataInputStream input;

        NbtReader(byte[] bytes) { this.input = new DataInputStream(new ByteArrayInputStream(bytes)); }

        Object readRoot() throws IOException {
            int type = input.readUnsignedByte();
            if (type == TAG_END) return Map.of();
            readString();
            return readPayload(type);
        }

        Object readPayload(int type) throws IOException {
            return switch (type) {
                case TAG_BYTE -> input.readByte();
                case TAG_SHORT -> input.readShort();
                case TAG_INT -> input.readInt();
                case TAG_LONG -> input.readLong();
                case TAG_FLOAT -> input.readFloat();
                case TAG_DOUBLE -> input.readDouble();
                case TAG_BYTE_ARRAY -> { int len = input.readInt(); byte[] v = new byte[Math.max(0, len)]; input.readFully(v); yield v; }
                case TAG_STRING -> { short len = input.readShort(); byte[] v = new byte[len]; input.readFully(v); yield new String(v, StandardCharsets.UTF_8); }
                case TAG_LIST -> {
                    int et = input.readUnsignedByte();
                    int len = input.readInt();
                    List<Object> v = new ArrayList<>(Math.max(0, len));
                    for (int i = 0; i < len; i++) v.add(readPayload(et));
                    yield v;
                }
                case TAG_COMPOUND -> {
                    Map<String, Object> v = new LinkedHashMap<>();
                    int t;
                    while ((t = input.readUnsignedByte()) != TAG_END) { String n = readString(); v.put(n, readPayload(t)); }
                    yield v;
                }
                case TAG_INT_ARRAY -> { int len = input.readInt(); int[] v = new int[Math.max(0, len)]; for (int i = 0; i < len; i++) v[i] = input.readInt(); yield v; }
                case TAG_LONG_ARRAY -> { int len = input.readInt(); long[] v = new long[Math.max(0, len)]; for (int i = 0; i < len; i++) v[i] = input.readLong(); yield v; }
                default -> throw new IOException("Unknown tag " + type);
            };
        }

        String readString() throws IOException { short len = input.readShort(); byte[] v = new byte[len]; input.readFully(v); return new String(v, StandardCharsets.UTF_8); }
    }
}
