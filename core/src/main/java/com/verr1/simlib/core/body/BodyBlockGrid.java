package com.verr1.simlib.core.body;

import com.verr1.simlib.core.body.PhysicalEntityBlockPatchInput.Block;
import com.verr1.simlib.core.signal.SensorFace;
import com.verr1.simlib.core.surface.ExposedGridFace;
import com.verr1.simlib.core.surface.ExposedGridFaceKey;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable 1 m body geometry. Only edited 16-cube sections are copied. */
public final class BodyBlockGrid {
    private record Section(int x, int y, int z) {
        static Section at(int x, int y, int z) { return new Section(x >> 4, y >> 4, z >> 4); }
    }

    private record Side(int dx, int dy, int dz, SensorFace face, SensorFace opposite) {}
    private static final Side[] SIDES = {
            new Side(1, 0, 0, SensorFace.EAST, SensorFace.WEST),
            new Side(-1, 0, 0, SensorFace.WEST, SensorFace.EAST),
            new Side(0, 1, 0, SensorFace.UP, SensorFace.DOWN),
            new Side(0, -1, 0, SensorFace.DOWN, SensorFace.UP),
            new Side(0, 0, 1, SensorFace.SOUTH, SensorFace.NORTH),
            new Side(0, 0, -1, SensorFace.NORTH, SensorFace.SOUTH)
    };

    private final Map<Section, Block[]> sections;
    private final int size;

    private BodyBlockGrid(Map<Section, Block[]> sections, int size) {
        this.sections = sections;
        this.size = size;
    }

    public static final BodyBlockGrid EMPTY = new BodyBlockGrid(Map.of(), 0);
    public int size() { return size; }
    public int sectionCount() { return sections.size(); }

    private static int index(int x, int y, int z) {
        return (x & 15) | ((z & 15) << 4) | ((y & 15) << 8);
    }

    /** Null means no block has been supplied at this position or it was removed. */
    public Block block(int x, int y, int z) {
        Block[] section = sections.get(Section.at(x, y, z));
        return section == null ? null : section[index(x, y, z)];
    }

    public record Update(BodyBlockGrid grid, PhysicalEntitySurfacePatchInput surface) {}

    public Update apply(PhysicalEntityBlockPatchInput input) {
        Map<Section, Block[]> next = new HashMap<>(sections);
        Map<Section, BitSet> touched = new LinkedHashMap<>();
        Map<Block, Block> palette = new HashMap<>();
        int count = size;
        for (var edit : input.edits()) {
            Section key = Section.at(edit.x(), edit.y(), edit.z());
            Block[] data = next.get(key);
            int i = index(edit.x(), edit.y(), edit.z());
            Block old = data == null ? null : data[i];
            if (Objects.equals(old, edit.block())) continue;
            BitSet changed = touched.get(key);
            if (changed == null) {
                changed = new BitSet();
                touched.put(key, changed);
                data = data == null ? new Block[4096] : data.clone();
                next.put(key, data);
            }
            changed.set(i);
            if (old == null) count++;
            if (edit.block() == null) count--;
            data[i] = edit.block() == null ? null : palette.computeIfAbsent(edit.block(), b -> b);
        }
        for (Section key : touched.keySet()) {
            Block[] data = next.get(key);
            int i = 0;
            while (i < data.length && data[i] == null) i++;
            if (i == data.length) next.remove(key);
        }

        // Compare the two final grids, never the transient cut faces between edits in one batch.
        BodyBlockGrid result = touched.isEmpty() ? this : new BodyBlockGrid(next, count);
        List<ExposedGridFace> upserts = new ArrayList<>();
        List<ExposedGridFaceKey> removes = new ArrayList<>();
        touched.forEach((section, changed) -> {
            for (int i = changed.nextSetBit(0); i >= 0; i = changed.nextSetBit(i + 1)) {
                int x = section.x * 16 + (i & 15);
                int y = section.y * 16 + (i >> 8);
                int z = section.z * 16 + ((i >> 4) & 15);
                Block before = block(x, y, z), after = result.block(x, y, z);
                if (Objects.equals(before, after)) continue;
                for (Side side : SIDES) {
                    int nx = x + side.dx, ny = y + side.dy, nz = z + side.dz;
                    Block oldNeighbor = block(nx, ny, nz), newNeighbor = result.block(nx, ny, nz);
                    emit(x, y, z, side.face, solid(oldNeighbor) ? null : before,
                            solid(newNeighbor) ? null : after, upserts, removes);
                    // An edited neighbour emits its own faces when visited.
                    if (solid(before) != solid(after) && Objects.equals(oldNeighbor, newNeighbor)) {
                        emit(nx, ny, nz, side.opposite, solid(before) ? null : oldNeighbor,
                                solid(after) ? null : newNeighbor, upserts, removes);
                    }
                }
            }
        });
        return new Update(result, new PhysicalEntitySurfacePatchInput(input.entityId(),
                input.localBounds(), upserts, removes, input.textureResolution()));
    }

    private static boolean solid(Block block) { return block != null && block.solid(); }

    private static void emit(int x, int y, int z, SensorFace face, Block before, Block after,
                             List<ExposedGridFace> upserts, List<ExposedGridFaceKey> removes) {
        if (solid(after)) {
            upserts.add(new ExposedGridFace(x, y, z, face, after.temperatureKelvin(), 0, true, after.materialId()));
        } else if (solid(before)) {
            removes.add(new ExposedGridFaceKey(x, y, z, face));
        }
    }
}
