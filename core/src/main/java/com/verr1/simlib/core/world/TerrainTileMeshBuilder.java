package com.verr1.simlib.core.world;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Builds correctly downsampled, greedy-meshed terrain tiles. */
public final class TerrainTileMeshBuilder {
    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};
    private static final FaceDir[] DIRECTIONS = {
            FaceDir.EAST, FaceDir.WEST, FaceDir.UP,
            FaceDir.DOWN, FaceDir.SOUTH, FaceDir.NORTH
    };
    private static final int[] QUAD_INDICES = {0, 1, 2, 0, 2, 3};

    private TerrainTileMeshBuilder() {
    }

    /**
     * Builds only the requested tile. Chunks outside the tile may be supplied
     * as a halo and are used solely for boundary face culling.
     */
    public static TerrainTileMesh build(
            List<LodTerrainChunk> chunks,
            int tileX,
            int tileZ,
            int tileChunks,
            int lodStep,
            long terrainVersion,
            long contentVersion
    ) {
        Objects.requireNonNull(chunks, "chunks");
        if (tileChunks <= 0 || lodStep <= 0) {
            throw new IllegalArgumentException("tileChunks and lodStep must be positive");
        }

        int tileSubcells = Math.multiplyExact(tileChunks, 8);
        if (tileSubcells % lodStep != 0) {
            throw new IllegalArgumentException("lodStep must divide the tile width");
        }
        int minSubcellX = Math.multiplyExact(tileX, tileSubcells);
        int minSubcellZ = Math.multiplyExact(tileZ, tileSubcells);
        int maxSubcellX = Math.addExact(minSubcellX, tileSubcells);
        int maxSubcellZ = Math.addExact(minSubcellZ, tileSubcells);

        VoxelMap occupied = downsample(chunks, lodStep);
        if (occupied.isEmpty()) {
            return TerrainTileMesh.empty(
                    tileX, tileZ, tileChunks, lodStep, terrainVersion, contentVersion);
        }

        int minVoxelX = Math.floorDiv(minSubcellX, lodStep);
        int minVoxelZ = Math.floorDiv(minSubcellZ, lodStep);
        int maxVoxelX = Math.floorDiv(maxSubcellX, lodStep);
        int maxVoxelZ = Math.floorDiv(maxSubcellZ, lodStep);
        Map<FaceGroupKey, List<UnitFace>> groups = visibleFaces(
                occupied, minVoxelX, maxVoxelX, minVoxelZ, maxVoxelZ);

        return emit(groups,tileX,tileZ,tileChunks,lodStep,terrainVersion,contentVersion,
                minSubcellX,minSubcellZ,TerrainTileMesh.POSITION_SCALE);
    }

    private static TerrainTileMesh emit(Map<FaceGroupKey,List<UnitFace>> groups, int tileX, int tileZ,
            int tileChunks, int lodStep, long terrainVersion, long contentVersion,
            int minSubcellX, int minSubcellZ, float scale) {
        ShortWriter positions = new ShortWriter();
        ByteArrayOutputStream colors = new ByteArrayOutputStream();
        IntWriter indices = new IntWriter();
        int originSubcellX = minSubcellX;
        int originSubcellZ = minSubcellZ;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;

        List<Map.Entry<FaceGroupKey, List<UnitFace>>> orderedGroups = new ArrayList<>(groups.entrySet());
        orderedGroups.sort(Comparator
                .comparingInt((Map.Entry<FaceGroupKey, List<UnitFace>> entry) -> entry.getKey().dir.ordinal())
                .thenComparingInt(entry -> entry.getKey().plane)
                .thenComparingInt(entry -> entry.getKey().type.ordinal()));

        for (Map.Entry<FaceGroupKey, List<UnitFace>> entry : orderedGroups) {
            for (Rect rect : merge(entry.getValue())) {
                int[][] corners = corners(entry.getKey(), rect, lodStep);
                int firstVertex = positions.size() / 3;
                byte[] rgba = color(entry.getKey().type, entry.getKey().dir, lodStep);
                for (int[] corner : corners) {
                    int localX = corner[0] - originSubcellX;
                    int localY = corner[1];
                    int localZ = corner[2] - originSubcellZ;
                    positions.add(checkedShort(localX));
                    positions.add(checkedShort(localY));
                    positions.add(checkedShort(localZ));
                    colors.writeBytes(rgba);
                    minY = Math.min(minY, localY);
                    maxY = Math.max(maxY, localY);
                }
                for (int index : QUAD_INDICES) {
                    indices.add(firstVertex + index);
                }
            }
        }

        float meshMinY = minY == Integer.MAX_VALUE ? 0.0f : minY * scale;
        float meshMaxY = maxY == Integer.MIN_VALUE ? 0.0f : maxY * scale;
        return new TerrainTileMesh(
                tileX,
                tileZ,
                tileChunks,
                lodStep,
                terrainVersion,
                contentVersion,
                positions.toArray(),
                colors.toByteArray(),
                indices.toArray(),
                meshMinY,
                meshMaxY, scale
        );
    }

    private static VoxelMap downsample(
            List<LodTerrainChunk> chunks,
            int lodStep
    ) {
        int estimatedVoxels = 0;
        for (LodTerrainChunk chunk : chunks) {
            estimatedVoxels += Math.min(16_384, chunk.cells().size() * (lodStep == 1 ? 4 : 1));
        }
        VoxelMap result = new VoxelMap(Math.max(256, estimatedVoxels));
        for (LodTerrainChunk chunk : chunks) {
            for (LodTerrainCell cell : chunk.cells()) {
                if (!cell.isRenderable() || cell.subcellMask() == 0) {
                    continue;
                }
                int baseX = (chunk.chunkX() * 4 + cell.localCellX()) * 2;
                int baseY = cell.cellY() * 2;
                int baseZ = (chunk.chunkZ() * 4 + cell.localCellZ()) * 2;
                int mask = cell.subcellMask();
                for (int sx = 0; sx < 2; sx++) {
                    for (int sy = 0; sy < 2; sy++) {
                        for (int sz = 0; sz < 2; sz++) {
                            int bit = sx | (sy << 1) | (sz << 2);
                            if ((mask & (1 << bit)) == 0) {
                                continue;
                            }
                            result.add(
                                    Math.floorDiv(baseX + sx, lodStep),
                                    Math.floorDiv(baseY + sy, lodStep),
                                    Math.floorDiv(baseZ + sz, lodStep),
                                    cell.type());
                        }
                    }
                }
            }
        }
        return result;
    }

    private static Map<FaceGroupKey, List<UnitFace>> visibleFaces(
            VoxelMap occupied,
            int minX,
            int maxX,
            int minZ,
            int maxZ
    ) {
        Map<FaceGroupKey, List<UnitFace>> groups = new LinkedHashMap<>();
        for (int slot = 0; slot < occupied.capacity(); slot++) {
            if (!occupied.used(slot)) {
                continue;
            }
            int voxelX = occupied.x(slot);
            int voxelY = occupied.y(slot);
            int voxelZ = occupied.z(slot);
            if (voxelX < minX || voxelX >= maxX || voxelZ < minZ || voxelZ >= maxZ) {
                continue;
            }
            LodTerrainCell.Type type = occupied.dominantType(slot);
            for (int i = 0; i < DIRECTIONS.length; i++) {
                if (occupied.contains(
                        voxelX + DX[i], voxelY + DY[i], voxelZ + DZ[i])) {
                    continue;
                }
                addFace(groups,voxelX,voxelY,voxelZ,type,i);
            }
        }
        return groups;
    }

    private static void addFace(Map<FaceGroupKey,List<UnitFace>> groups,int voxelX,int voxelY,int voxelZ,
            LodTerrainCell.Type type,int i) {
        FaceDir dir = DIRECTIONS[i];
        int plane = switch (dir) {
            case EAST -> voxelX + 1;
            case WEST -> voxelX;
            case UP -> voxelY + 1;
            case DOWN -> voxelY;
            case SOUTH -> voxelZ + 1;
            case NORTH -> voxelZ;
        };
        UnitFace face = switch (dir) {
            case UP, DOWN -> new UnitFace(voxelX, voxelZ);
            case EAST, WEST -> new UnitFace(voxelZ, voxelY);
            case SOUTH, NORTH -> new UnitFace(voxelX, voxelY);
        };
        groups.computeIfAbsent(new FaceGroupKey(dir, plane, type), ignored -> new ArrayList<>())
                .add(face);
    }

    // Store only occupied Y slices with a one-voxel halo. Memory depends on tile size,
    // not the number of buried blocks. Face grouping and greedy merging are shared.
    static TerrainTileMesh buildPages(TerrainStore store,List<LodTerrainSnapshot.ChunkInfo> sources,
            int tileX,int tileZ,int tileChunks,int step,long version,long content) {
        int width=tileChunks*16/step, side=width+2;
        int ox=tileX*width, oz=tileZ*width;
        Map<Integer,byte[]> slices=new java.util.TreeMap<>();
        java.util.function.IntFunction<TerrainChunkData> chunks;
        try { chunks = store.tileSources(sources); }
        catch (java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
        for (int source = 0; source < sources.size(); source++) {
            var info = sources.get(source);
            TerrainChunkData chunk = chunks.apply(source);
            if (chunk==null) continue;
            for (int sy=0;sy<chunk.sections.length;sy++) {
                TerrainSection section=chunk.sections[sy];
                if (section.empty()) continue;
                int stride=section.full() && section.uniform()>0 ? Math.min(step,16) : Math.min(step,4);
                for (int y=0;y<16;y+=stride) {
                    int vy=Math.floorDiv((chunk.base+sy)*16+y,step);
                    byte[] slice=slices.computeIfAbsent(vy, k -> new byte[side*side]);
                    if (step == 1) {
                        int left = info.chunkX() * 16 - ox + 1, top = info.chunkZ() * 16 - oz + 1;
                        int x0 = Math.max(0, -left), x1 = Math.min(16, side - left);
                        for (int z = Math.max(0, -top); z < Math.min(16, side - top); z++) {
                            int row = (top + z) * side + left;
                            if (section.uniform() > 0) {
                                java.util.Arrays.fill(slice, row + x0, row + x1, (byte) section.uniform());
                            } else {
                                int bits = section.row(y, z, true) & ((1 << x1) - (1 << x0));
                                for (; bits != 0; bits &= bits - 1) {
                                    int x = Integer.numberOfTrailingZeros(bits);
                                    slice[row + x] = (byte) section.material(x, y, z);
                                }
                            }
                        }
                        continue;
                    }
                    for (int z=0;z<16;z+=stride) {
                        int vz=Math.floorDiv(info.chunkZ()*16+z,step)-oz+1;
                        if (vz<0 || vz>=side) continue;
                        for (int x=0;x<16;x+=stride) {
                            int vx=Math.floorDiv(info.chunkX()*16+x,step)-ox+1;
                            if (vx<0 || vx>=side) continue;
                            long mask=section.mask(TerrainSection.brick(x,y,z));
                            if (stride == 2) mask &= 0x00330033L << TerrainSection.bit(x,y,z);
                            if (mask==0) continue;
                            int bit=63-Long.numberOfLeadingZeros(mask);
                            int material=section.material((x&12)+(bit&3),(y&12)+(bit>>4),(z&12)+((bit>>2)&3));
                            slice[vz*side+vx]=(byte)material;
                        }
                    }
                }
            }
        }
        Map<FaceGroupKey,List<UnitFace>> groups=new LinkedHashMap<>();
        byte[] empty=new byte[side*side];
        for (var entry:slices.entrySet()) {
            int y=entry.getKey();
            byte[] layer=entry.getValue(), up=slices.getOrDefault(y+1,empty), down=slices.getOrDefault(y-1,empty);
            for (int z=1;z<=width;z++) for (int x=1;x<=width;x++) {
                int j=z*side+x;
                if (layer[j] == 0 || layer[j-1] != 0 && layer[j+1] != 0
                        && layer[j-side] != 0 && layer[j+side] != 0 && up[j] != 0 && down[j] != 0) continue;
                var type=switch(layer[j]) {
                    case 2 -> LodTerrainCell.Type.CANOPY;
                    case 3 -> LodTerrainCell.Type.FLUID;
                    default -> up[j]==0 ? LodTerrainCell.Type.SURFACE : LodTerrainCell.Type.SOLID;
                };
                for (int i=0;i<6;i++) {
                    byte[] neighbor=i==2 ? up : i==3 ? down : layer;
                    if (neighbor[j+DX[i]+DZ[i]*side]==0)
                        addFace(groups,ox+x-1,y,oz+z-1,type,i);
                }
            }
        }
        return emit(groups,tileX,tileZ,tileChunks,step,version,content,ox*step,oz*step,1f);
    }

    private static List<Rect> merge(List<UnitFace> units) {
        // A clear sentinel bit ends every row. nextSetBit preserves the previous
        // (v,u) greedy order without sorting or boxing each face in a hash table.
        int minU = Integer.MAX_VALUE, minV = Integer.MAX_VALUE;
        int maxU = Integer.MIN_VALUE, maxV = Integer.MIN_VALUE;
        for (UnitFace unit : units) {
            minU = Math.min(minU, unit.u);
            minV = Math.min(minV, unit.v);
            maxU = Math.max(maxU, unit.u);
            maxV = Math.max(maxV, unit.v);
        }
        long stride = (long) maxU - minU + 2, rows = (long) maxV - minV + 1;
        if (stride > 0 && rows > 0 && stride <= 65536 && stride * rows <= 4194304) {
            int pitch = (int) stride;
            BitSet remaining = new BitSet((int) (stride * rows));
            for (UnitFace unit : units) remaining.set((unit.v - minV) * pitch + unit.u - minU);
            List<Rect> rectangles = new ArrayList<>();
            for (int start = remaining.nextSetBit(0); start >= 0; start = remaining.nextSetBit(start)) {
                int width = remaining.nextClearBit(start) - start;
                int height = 0;
                for (int row = start; remaining.nextClearBit(row) >= row + width; row += pitch) {
                    remaining.clear(row, row + width);
                    height++;
                }
                rectangles.add(new Rect(minU + start % pitch, minV + start / pitch, width, height));
            }
            return rectangles;
        }
        // Extremely sparse, unbounded legacy inputs.
        units.sort(Comparator.comparingInt(UnitFace::v).thenComparingInt(UnitFace::u));
        Set<Long> remaining = new LinkedHashSet<>(units.size() * 2);
        for (UnitFace face : units) {
            remaining.add(pair(face.u, face.v));
        }
        List<Rect> rectangles = new ArrayList<>();
        for (UnitFace start : units) {
            if (!remaining.contains(pair(start.u, start.v))) {
                continue;
            }
            int width = 1;
            while (remaining.contains(pair(start.u + width, start.v))) {
                width++;
            }
            int height = 1;
            grow:
            while (true) {
                for (int x = 0; x < width; x++) {
                    if (!remaining.contains(pair(start.u + x, start.v + height))) {
                        break grow;
                    }
                }
                height++;
            }
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    remaining.remove(pair(start.u + x, start.v + y));
                }
            }
            rectangles.add(new Rect(start.u, start.v, width, height));
        }
        return rectangles;
    }

    private static int[][] corners(FaceGroupKey group, Rect rect, int step) {
        int u0 = rect.u * step;
        int u1 = (rect.u + rect.width) * step;
        int v0 = rect.v * step;
        int v1 = (rect.v + rect.height) * step;
        int p = group.plane * step;
        return switch (group.dir) {
            case UP -> new int[][]{{u0, p, v0}, {u1, p, v0}, {u1, p, v1}, {u0, p, v1}};
            case DOWN -> new int[][]{{u0, p, v1}, {u1, p, v1}, {u1, p, v0}, {u0, p, v0}};
            case EAST -> new int[][]{{p, v0, u0}, {p, v1, u0}, {p, v1, u1}, {p, v0, u1}};
            case WEST -> new int[][]{{p, v0, u1}, {p, v1, u1}, {p, v1, u0}, {p, v0, u0}};
            case SOUTH -> new int[][]{{u0, v0, p}, {u1, v0, p}, {u1, v1, p}, {u0, v1, p}};
            case NORTH -> new int[][]{{u1, v0, p}, {u0, v0, p}, {u0, v1, p}, {u1, v1, p}};
        };
    }

    private static byte[] color(LodTerrainCell.Type type, FaceDir dir, int lodStep) {
        int[] base = switch (type) {
            case SOLID -> new int[]{126, 132, 138};
            case SURFACE -> new int[]{118, 134, 119};
            case PARTIAL -> new int[]{104, 116, 124};
            case CANOPY -> new int[]{82, 119, 88};
            case FLUID -> new int[]{52, 105, 178};
            case EMPTY -> new int[]{0, 0, 0};
        };
        double light = switch (dir) {
            case UP -> 0.98;
            case DOWN -> 0.52;
            case EAST, WEST -> 0.78;
            case NORTH, SOUTH -> 0.73;
        };
        if (lodStep >= 8) {
            light *= 0.97;
        }
        return new byte[]{
                (byte) Math.min(255, Math.round(base[0] * light)),
                (byte) Math.min(255, Math.round(base[1] * light)),
                (byte) Math.min(255, Math.round(base[2] * light)),
                (byte) 255
        };
    }

    private static short checkedShort(int value) {
        if (value < Short.MIN_VALUE || value > Short.MAX_VALUE) {
            throw new IllegalArgumentException("terrain vertex exceeds compact coordinate range: " + value);
        }
        return (short) value;
    }

    private static long pair(int a, int b) {
        return ((long) a << 32) | (b & 0xffffffffL);
    }

    private enum FaceDir { EAST, WEST, UP, DOWN, SOUTH, NORTH }

    private record UnitFace(int u, int v) { }

    private record Rect(int u, int v, int width, int height) { }

    private record FaceGroupKey(FaceDir dir, int plane, LodTerrainCell.Type type) { }

    /** Primitive open-addressed XYZ map; avoids one object per occupied voxel. */
    private static final class VoxelMap {
        private static final int TYPE_COUNT = LodTerrainCell.Type.values().length - 1;
        private int[] xs;
        private int[] ys;
        private int[] zs;
        private char[] counts;
        private byte[] states;
        private int mask;
        private int resizeAt;
        private int size;

        VoxelMap(int expectedSize) {
            int capacity = 16;
            int required = Math.max(16, (int) Math.ceil(expectedSize / 0.64));
            while (capacity < required && capacity < (1 << 29)) {
                capacity <<= 1;
            }
            allocate(capacity);
        }

        void add(int x, int y, int z, LodTerrainCell.Type type) {
            if (type == LodTerrainCell.Type.EMPTY) {
                return;
            }
            if (size >= resizeAt) {
                rehash(xs.length << 1);
            }
            int slot = findSlot(x, y, z);
            if (states[slot] == 0) {
                states[slot] = 1;
                xs[slot] = x;
                ys[slot] = y;
                zs[slot] = z;
                size++;
            }
            int countIndex = slot * TYPE_COUNT + type.ordinal() - 1;
            if (counts[countIndex] != Character.MAX_VALUE) {
                counts[countIndex]++;
            }
        }

        boolean contains(int x, int y, int z) {
            int slot = hash(x, y, z) & mask;
            while (states[slot] != 0) {
                if (xs[slot] == x && ys[slot] == y && zs[slot] == z) {
                    return true;
                }
                slot = (slot + 1) & mask;
            }
            return false;
        }

        boolean isEmpty() {
            return size == 0;
        }

        int capacity() {
            return states.length;
        }

        boolean used(int slot) {
            return states[slot] != 0;
        }

        int x(int slot) {
            return xs[slot];
        }

        int y(int slot) {
            return ys[slot];
        }

        int z(int slot) {
            return zs[slot];
        }

        LodTerrainCell.Type dominantType(int slot) {
            int offset = slot * TYPE_COUNT;
            int bestType = 1;
            int bestCount = -1;
            for (int type = 1; type <= TYPE_COUNT; type++) {
                int count = counts[offset + type - 1];
                if (count > bestCount) {
                    bestType = type;
                    bestCount = count;
                }
            }
            return LodTerrainCell.Type.values()[bestType];
        }

        private int findSlot(int x, int y, int z) {
            int slot = hash(x, y, z) & mask;
            while (states[slot] != 0
                    && (xs[slot] != x || ys[slot] != y || zs[slot] != z)) {
                slot = (slot + 1) & mask;
            }
            return slot;
        }

        private void allocate(int capacity) {
            xs = new int[capacity];
            ys = new int[capacity];
            zs = new int[capacity];
            counts = new char[Math.multiplyExact(capacity, TYPE_COUNT)];
            states = new byte[capacity];
            mask = capacity - 1;
            resizeAt = (int) (capacity * 0.64);
        }

        private void rehash(int nextCapacity) {
            int[] oldXs = xs;
            int[] oldYs = ys;
            int[] oldZs = zs;
            char[] oldCounts = counts;
            byte[] oldStates = states;
            allocate(nextCapacity);
            int oldSize = size;
            size = 0;
            for (int oldSlot = 0; oldSlot < oldStates.length; oldSlot++) {
                if (oldStates[oldSlot] == 0) {
                    continue;
                }
                int slot = findSlot(oldXs[oldSlot], oldYs[oldSlot], oldZs[oldSlot]);
                states[slot] = 1;
                xs[slot] = oldXs[oldSlot];
                ys[slot] = oldYs[oldSlot];
                zs[slot] = oldZs[oldSlot];
                System.arraycopy(
                        oldCounts, oldSlot * TYPE_COUNT,
                        counts, slot * TYPE_COUNT,
                        TYPE_COUNT);
                size++;
            }
            if (size != oldSize) {
                throw new IllegalStateException("voxel map rehash lost entries");
            }
        }

        private static int hash(int x, int y, int z) {
            int value = x * 0x9e3779b9;
            value = Integer.rotateLeft(value, 11) ^ y * 0x85ebca6b;
            value = Integer.rotateLeft(value, 13) ^ z * 0xc2b2ae35;
            value ^= value >>> 16;
            value *= 0x7feb352d;
            value ^= value >>> 15;
            return value;
        }
    }

    private static final class ShortWriter {
        private short[] values = new short[256];
        private int size;

        void add(short value) {
            if (size == values.length) {
                values = java.util.Arrays.copyOf(values, values.length * 2);
            }
            values[size++] = value;
        }

        int size() {
            return size;
        }

        short[] toArray() {
            return java.util.Arrays.copyOf(values, size);
        }
    }

    private static final class IntWriter {
        private int[] values = new int[384];
        private int size;

        void add(int value) {
            if (size == values.length) {
                values = java.util.Arrays.copyOf(values, values.length * 2);
            }
            values[size++] = value;
        }

        int[] toArray() {
            return java.util.Arrays.copyOf(values, size);
        }
    }
}
