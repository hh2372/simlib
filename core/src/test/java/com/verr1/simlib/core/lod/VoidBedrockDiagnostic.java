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
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public final class VoidBedrockDiagnostic {
    private static final int REGION_SIZE = 32;
    private static final int SECTOR_BYTES = 4096;
    private static final int SECTION_SIZE = 16;

    public static void main(String[] args) throws Exception {
        String regionDir = args.length > 0 ? args[0] : "e:/mod/modsself/run/saves/新的世界/region";
        int chunkX = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int chunkZ = args.length > 2 ? Integer.parseInt(args[2]) : 0;

        Path regionPath = Path.of(regionDir);
        int regionX = Math.floorDiv(chunkX, REGION_SIZE);
        int regionZ = Math.floorDiv(chunkZ, REGION_SIZE);
        Path file = regionPath.resolve("r." + regionX + "." + regionZ + ".mca");

        System.out.println("=== Void-above Bedrock Layer Diagnostic ===");
        System.out.println("Chunk: (" + chunkX + ", " + chunkZ + ")");
        System.out.println("File: " + file.toAbsolutePath());
        System.out.println();

        if (!Files.isRegularFile(file)) {
            System.out.println("ERROR: File not found");
            return;
        }

        byte[] decompressed;
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            int index = Math.floorMod(chunkX, REGION_SIZE) + Math.floorMod(chunkZ, REGION_SIZE) * REGION_SIZE;
            raf.seek(index * 4L);
            int location = raf.readInt();
            int sectorOffset = (location >>> 8) & 0x00ffffff;
            int sectorCount = location & 0xff;
            if (sectorOffset == 0) { System.out.println("Chunk not present"); return; }
            raf.seek(sectorOffset * (long) SECTOR_BYTES);
            int length = raf.readInt();
            int compression = raf.readUnsignedByte();
            byte[] compressed = new byte[length - 1];
            raf.readFully(compressed);
            decompressed = switch (compression) {
                case 1 -> new GZIPInputStream(new ByteArrayInputStream(compressed)).readAllBytes();
                case 2 -> new InflaterInputStream(new ByteArrayInputStream(compressed)).readAllBytes();
                default -> compressed;
            };
        }

        Object root = new NbtReader(decompressed).readRoot();
        if (!(root instanceof Map<?, ?> rootTag)) { System.out.println("NBT parse failed"); return; }
        Map<?, ?> chunkTag = rootTag;
        Object oldLevel = rootTag.get("Level");
        if (oldLevel instanceof Map<?, ?> oldLevelTag) chunkTag = oldLevelTag;

        Object sectionsValue = chunkTag.containsKey("sections") ? chunkTag.get("sections") : chunkTag.get("Sections");
        if (!(sectionsValue instanceof List<?> rawSections)) { System.out.println("No sections"); return; }

        Map<Integer, Map<?, ?>> sectionsByY = new LinkedHashMap<>();
        for (Object raw : rawSections) {
            if (raw instanceof Map<?, ?> s) {
                int sy = intValue(s.get("Y"), Integer.MIN_VALUE);
                if (sy != Integer.MIN_VALUE) sectionsByY.put(sy, s);
            }
        }

        int minSectionY = sectionsByY.keySet().stream().min(Integer::compareTo).orElse(0);

        int bedrockSectionY = minSectionY;
        Map<?, ?> bottomSection = null;
        for (int sy = minSectionY; sy <= minSectionY + 4; sy++) {
            Map<?, ?> s = sectionsByY.get(sy);
            if (s != null) {
                Object bsCheck = s.containsKey("block_states") ? s.get("block_states") : s.get("BlockStates");
                if (bsCheck instanceof Map<?, ?>) {
                    bedrockSectionY = sy;
                    bottomSection = s;
                    break;
                }
            }
        }
        if (bottomSection == null) { System.out.println("No section with block data found above void!"); return; }

        Object bs = bottomSection.containsKey("block_states") ? bottomSection.get("block_states") : bottomSection.get("BlockStates");
        if (!(bs instanceof Map<?, ?> blockStates)) { System.out.println("No block_states"); return; }

        System.out.println("Lowest sectionY with data: " + bedrockSectionY + " (blocks Y=" + (bedrockSectionY * 16) + " to " + (bedrockSectionY * 16 + 15) + ")");
        System.out.println("Lowest empty sectionY: " + minSectionY + " (blocks Y=" + (minSectionY * 16) + " to " + (minSectionY * 16 + 15) + ") = VOID boundary");
        System.out.println("Void is below Y=" + (bedrockSectionY * 16) + " (sectionY " + bedrockSectionY + " lowest populated section)");
        System.out.println();

        Object rawPalette = blockStates.containsKey("palette") ? blockStates.get("palette") : blockStates.get("Palette");
        if (!(rawPalette instanceof List<?> paletteList)) { System.out.println("No palette"); return; }

        List<String> palette = new ArrayList<>();
        for (Object entry : paletteList) {
            if (entry instanceof Map<?, ?> e && e.get("Name") instanceof String name) palette.add(name);
            else palette.add("?");
        }

        long[] data = longArray(blockStates.containsKey("data") ? blockStates.get("data") : blockStates.get("Data"));
        System.out.println("Palette (" + palette.size() + " entries): " + palette);
        System.out.println();

        int bits = Math.max(4, ceilLog2(palette.size()));
        int valuesPerLong = Math.max(1, 64 / bits);
        long mask = (1L << bits) - 1L;

        System.out.println("Scanning bottom 4 layers (Y=" + (bedrockSectionY*16) + " to " + (bedrockSectionY*16+3) + ") of the void-above bedrock:");
        System.out.println("X/Z grid: each cell shows bedrock block count at that (x,z) column in the bottom 4 layers.");
        System.out.println("Legend: . = 0 bedrock blocks, 1-4 = count, B=bedrock in per-layer map.");
        System.out.println();

        for (int yOffset = 0; yOffset < 4; yOffset++) {
            System.out.println("-- Y=" + (bedrockSectionY * 16 + yOffset) + " -- bedrock map (B=bedrock, .=other) --");
            System.out.print("   ");
            for (int x = 0; x < 16; x++) System.out.printf("%x", x);
            System.out.println();
            for (int z = 0; z < 16; z++) {
                System.out.printf("%2x ", z);
                for (int x = 0; x < 16; x++) {
                    int blockIndex = x + z * 16 + yOffset * 256;
                    int li = blockIndex / valuesPerLong;
                    int bo = (blockIndex % valuesPerLong) * bits;
                    int pi = li < data.length ? (int) ((data[li] >>> bo) & mask) : 0;
                    String name = pi < palette.size() ? palette.get(pi) : "?";
                    System.out.print(name.contains("bedrock") ? "B" : ".");
                }
                System.out.println();
            }
            System.out.println();
        }

        System.out.println("-- Per-column bedrock count in bottom 4 layers (void boundary) --");
        System.out.print("   ");
        for (int x = 0; x < 16; x++) System.out.printf("%x", x);
        System.out.println();
        int totalBedrock = 0;
        int columnsWithBedrock = 0;
        for (int z = 0; z < 16; z++) {
            System.out.printf("%2x ", z);
            for (int x = 0; x < 16; x++) {
                int count = 0;
                for (int y = 0; y < 4; y++) {
                    int blockIndex = x + z * 16 + y * 256;
                    int li = blockIndex / valuesPerLong;
                    int bo = (blockIndex % valuesPerLong) * bits;
                    int pi = li < data.length ? (int) ((data[li] >>> bo) & mask) : 0;
                    String name = pi < palette.size() ? palette.get(pi) : "?";
                    if (name.contains("bedrock")) count++;
                }
                if (count > 0) {
                    columnsWithBedrock++;
                    totalBedrock += count;
                }
                char c = count == 0 ? '.' : (char) ('0' + count);
                System.out.print(c);
            }
            System.out.println();
        }
        System.out.println();
        System.out.println("Columns with >=1 bedrock block: " + columnsWithBedrock + "/256");
        System.out.println("Total bedrock blocks in bottom 4 layers: " + totalBedrock + "/1024");
        System.out.println("Bedrock coverage ratio: " + String.format("%.1f%%", 100.0 * columnsWithBedrock / 256.0));
        System.out.println("Bottom layer (Y=" + (minSectionY*16) + ") bedrock count: " + (totalBedrock / 4.0 >= 0 ? "see above" : ""));
    }

    private static int intValue(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static long[] longArray(Object value) {
        if (value instanceof long[] arr) return arr;
        if (value instanceof List<?> list) {
            long[] arr = new long[list.size()];
            for (int i = 0; i < list.size(); i++) arr[i] = list.get(i) instanceof Number n ? n.longValue() : 0L;
            return arr;
        }
        return new long[0];
    }

    private static int ceilLog2(int v) { int b = 0; int l = Math.max(1, v - 1); while (l > 0) { b++; l >>= 1; } return b; }

    static final class NbtReader {
        private static final int TAG_END = 0, TAG_BYTE = 1, TAG_SHORT = 2, TAG_INT = 3,
                TAG_LONG = 4, TAG_FLOAT = 5, TAG_DOUBLE = 6, TAG_BYTE_ARRAY = 7,
                TAG_STRING = 8, TAG_LIST = 9, TAG_COMPOUND = 10, TAG_INT_ARRAY = 11, TAG_LONG_ARRAY = 12;
        private final DataInputStream in;
        NbtReader(byte[] b) { in = new DataInputStream(new ByteArrayInputStream(b)); }
        Object readRoot() throws IOException {
            int t = in.readUnsignedByte(); if (t == TAG_END) return Map.of(); readString(); return readPayload(t);
        }
        Object readPayload(int t) throws IOException {
            return switch (t) {
                case TAG_BYTE -> in.readByte();
                case TAG_SHORT -> in.readShort();
                case TAG_INT -> in.readInt();
                case TAG_LONG -> in.readLong();
                case TAG_FLOAT -> in.readFloat();
                case TAG_DOUBLE -> in.readDouble();
                case TAG_BYTE_ARRAY -> { int l = in.readInt(); byte[] v = new byte[Math.max(0,l)]; in.readFully(v); yield v; }
                case TAG_STRING -> { short l = in.readShort(); byte[] v = new byte[l]; in.readFully(v); yield new String(v, StandardCharsets.UTF_8); }
                case TAG_LIST -> { int et=in.readUnsignedByte(), l=in.readInt(); List<Object> v=new ArrayList<>(l); for(int i=0;i<l;i++) v.add(readPayload(et)); yield v; }
                case TAG_COMPOUND -> { Map<String,Object> v=new LinkedHashMap<>(); int tt; while((tt=in.readUnsignedByte())!=TAG_END){ String n=readString(); v.put(n,readPayload(tt)); } yield v; }
                case TAG_INT_ARRAY -> { int l=in.readInt(); int[] v=new int[Math.max(0,l)]; for(int i=0;i<l;i++) v[i]=in.readInt(); yield v; }
                case TAG_LONG_ARRAY -> { int l=in.readInt(); long[] v=new long[Math.max(0,l)]; for(int i=0;i<l;i++) v[i]=in.readLong(); yield v; }
                default -> throw new IOException("Unknown tag "+t);
            };
        }
        String readString() throws IOException { short l=in.readShort(); byte[] v=new byte[l]; in.readFully(v); return new String(v, StandardCharsets.UTF_8); }
    }
}
